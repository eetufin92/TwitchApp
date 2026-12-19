package com.eetu.twitchapp.utils

import android.content.Context
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Tracks HTTP response validators (ETag / Last-Modified / Content-Length) for cached stream
 * thumbnails and selectively refreshes only those whose remote image has changed on pull-to-refresh.
 */
object ThumbnailRefreshHelper {

    private val knownValidators = ConcurrentHashMap<String, String>()

    private val headClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Records the HTTP validator for [url] from a successful network response.
     */
    fun recordResponseHeaders(url: String, headers: Headers) {
        if (url.isBlank()) return
        extractValidator(headers)?.let { validator ->
            knownValidators[url] = validator
        }
    }

    internal fun getRecordedValidator(url: String): String? = knownValidators[url]

    internal fun clearRecordedValidators() {
        knownValidators.clear()
    }

    /**
     * Extracts a stable validator token from HTTP response headers, preferring ETag.
     */
    internal fun extractValidator(headers: Headers): String? {
        val etag = headers["ETag"]?.trim()
        if (!etag.isNullOrEmpty()) return "etag:$etag"

        val lastModified = headers["Last-Modified"]?.trim()
        val contentLength = headers["Content-Length"]?.trim()
        if (!lastModified.isNullOrEmpty()) {
            return "lm:$lastModified|len:${contentLength.orEmpty()}"
        }
        if (!contentLength.isNullOrEmpty()) {
            return "len:$contentLength"
        }
        return null
    }

    /**
     * Determines whether a cached thumbnail should be refreshed given its previous and remote
     * HTTP validators.
     */
    internal fun hasThumbnailChanged(
        previousValidator: String?,
        remoteValidator: String?,
        wasCached: Boolean
    ): Boolean {
        if (!wasCached) return false
        if (remoteValidator == null) return false
        if (previousValidator == null) return true
        return previousValidator != remoteValidator
    }

    /**
     * Probes unique cached [urls] via HTTP HEAD and returns the subset whose remote image
     * changed, updating Coil's memory and disk cache for those URLs.
     */
    suspend fun refreshChangedThumbnails(
        context: Context,
        urls: Collection<String>,
        imageLoader: ImageLoader = context.imageLoader
    ): Set<String> = withContext(Dispatchers.IO) {
        withTimeoutOrNull(10_000L) {
            findChangedUrls(
                urls = urls,
                cacheStateProvider = { getCacheState(imageLoader, it) },
                headerProber = { probeHeaders(it) },
                onChangedRefresh = { targetUrl, _ ->
                    val refreshRequest = ImageRequest.Builder(context)
                        .data(targetUrl)
                        .memoryCachePolicy(CachePolicy.WRITE_ONLY)
                        .diskCachePolicy(CachePolicy.WRITE_ONLY)
                        .setHeader("Cache-Control", "no-cache")
                        .build()
                    imageLoader.execute(refreshRequest) is SuccessResult
                }
            )
        } ?: emptySet()
    }

    /**
     * Pure/testable helper for checking a batch of URLs using custom cache state and probe functions.
     */
    internal suspend fun findChangedUrls(
        urls: Collection<String>,
        cacheStateProvider: (String) -> Pair<Boolean, String?>,
        headerProber: suspend (String) -> Headers?,
        onChangedRefresh: suspend (String, String?) -> Boolean
    ): Set<String> = supervisorScope {
        val uniqueUrls = urls.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        if (uniqueUrls.isEmpty()) return@supervisorScope emptySet()

        val semaphore = Semaphore(8)
        uniqueUrls.map { url ->
            async {
                semaphore.withPermit {
                    val (wasCached, previousValidator) = cacheStateProvider(url)
                    if (!wasCached) return@withPermit null

                    val remoteHeaders = headerProber(url) ?: return@withPermit null
                    val remoteValidator = extractValidator(remoteHeaders)
                    if (!hasThumbnailChanged(previousValidator, remoteValidator, wasCached = true)) {
                        return@withPermit null
                    }

                    if (onChangedRefresh(url, remoteValidator)) {
                        if (remoteValidator != null) {
                            knownValidators[url] = remoteValidator
                        }
                        url
                    } else {
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull().toSet()
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun getCacheState(imageLoader: ImageLoader, url: String): Pair<Boolean, String?> {
        val inMemory = imageLoader.memoryCache?.keys?.any { it.key == url } == true
        val known = knownValidators[url]
        if (inMemory && known != null) {
            return true to known
        }
        val snapshot = imageLoader.diskCache?.openSnapshot(url) ?: return inMemory to known
        val diskValidator = snapshot.use { snap ->
            if (known != null) return@use known
            try {
                val fileSystem = imageLoader.diskCache?.fileSystem ?: return@use null
                fileSystem.read(snap.metadata) {
                    parseMetadataHeaders(this)?.let(::extractValidator)
                }?.also { validator ->
                    knownValidators[url] = validator
                }
            } catch (_: Exception) {
                null
            }
        }
        return true to (known ?: diskValidator)
    }

    internal fun parseMetadataHeaders(source: BufferedSource): Headers? {
        return try {
            source.readUtf8LineStrict() // sentRequestAtMillis
            source.readUtf8LineStrict() // receivedResponseAtMillis
            source.readUtf8LineStrict() // isTls
            val headerCount = source.readUtf8LineStrict().toIntOrNull() ?: return null
            if (headerCount < 0) return null
            val builder = Headers.Builder()
            repeat(headerCount) {
                val line = source.readUtf8LineStrict()
                val colonIndex = line.indexOf(':')
                if (colonIndex > 0) {
                    val name = line.substring(0, colonIndex).trim()
                    val value = line.substring(colonIndex + 1).trim()
                    if (name.isNotEmpty()) {
                        builder.addUnsafeNonAscii(name, value)
                    }
                }
            }
            builder.build()
        } catch (_: Exception) {
            null
        }
    }

    private fun probeHeaders(url: String): Headers? {
        val request = Request.Builder()
            .url(url)
            .head()
            .header("Cache-Control", "no-cache")
            .build()
        return try {
            headClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.headers else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
