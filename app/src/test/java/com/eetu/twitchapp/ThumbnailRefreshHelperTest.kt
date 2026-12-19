package com.eetu.twitchapp

import com.eetu.twitchapp.utils.ThumbnailRefreshHelper
import kotlinx.coroutines.test.runTest
import okhttp3.Headers.Companion.headersOf
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ThumbnailRefreshHelperTest {

    @Before
    fun setUp() {
        ThumbnailRefreshHelper.clearRecordedValidators()
    }

    @Test
    fun extractValidator_prefersEtagOverLastModifiedAndLength() {
        val headers = headersOf(
            "ETag", "\"abc123\"",
            "Last-Modified", "Sat, 19 Dec 2026 22:00:00 GMT",
            "Content-Length", "48167"
        )
        assertEquals("etag:\"abc123\"", ThumbnailRefreshHelper.extractValidator(headers))
    }

    @Test
    fun extractValidator_fallsBackToLastModifiedAndContentLength() {
        val headers = headersOf(
            "Last-Modified", "Sat, 19 Dec 2026 22:00:00 GMT",
            "Content-Length", "48167"
        )
        assertEquals(
            "lm:Sat, 19 Dec 2026 22:00:00 GMT|len:48167",
            ThumbnailRefreshHelper.extractValidator(headers)
        )
    }

    @Test
    fun extractValidator_fallsBackToContentLengthOnly() {
        val headers = headersOf("Content-Length", "12345")
        assertEquals("len:12345", ThumbnailRefreshHelper.extractValidator(headers))
    }

    @Test
    fun extractValidator_returnsNullWhenNoValidatorsPresent() {
        assertNull(ThumbnailRefreshHelper.extractValidator(headersOf("Content-Type", "image/jpeg")))
    }

    @Test
    fun hasThumbnailChanged_handlesAllCases() {
        assertFalse(ThumbnailRefreshHelper.hasThumbnailChanged("etag:\"1\"", "etag:\"2\"", wasCached = false))
        assertFalse(ThumbnailRefreshHelper.hasThumbnailChanged("etag:\"1\"", null, wasCached = true))
        assertFalse(ThumbnailRefreshHelper.hasThumbnailChanged("etag:\"1\"", "etag:\"1\"", wasCached = true))
        assertTrue(ThumbnailRefreshHelper.hasThumbnailChanged("etag:\"1\"", "etag:\"2\"", wasCached = true))
        assertTrue(ThumbnailRefreshHelper.hasThumbnailChanged(null, "etag:\"2\"", wasCached = true))
    }

    @Test
    fun findChangedUrls_updatesOnlyChangedCachedUrlsAndDeduplicates() = runTest {
        val unchangedUrl = "https://static-cdn.jtvnw.net/previews-ttv/live_user_alpha-640x360.jpg"
        val changedUrl = "https://static-cdn.jtvnw.net/previews-ttv/live_user_beta-640x360.jpg"
        val uncachedUrl = "https://static-cdn.jtvnw.net/previews-ttv/live_user_gamma-640x360.jpg"
        val failedProbeUrl = "https://static-cdn.jtvnw.net/previews-ttv/live_user_delta-640x360.jpg"

        val probedUrls = mutableListOf<String>()
        val refreshedUrls = mutableListOf<String>()

        val result = ThumbnailRefreshHelper.findChangedUrls(
            urls = listOf(unchangedUrl, changedUrl, changedUrl, uncachedUrl, failedProbeUrl, " "),
            cacheStateProvider = { url ->
                when (url) {
                    unchangedUrl -> true to "etag:\"same\""
                    changedUrl -> true to "etag:\"old\""
                    uncachedUrl -> false to null
                    failedProbeUrl -> true to "etag:\"cached\""
                    else -> false to null
                }
            },
            headerProber = { url ->
                probedUrls.add(url)
                when (url) {
                    unchangedUrl -> headersOf("ETag", "\"same\"")
                    changedUrl -> headersOf("ETag", "\"new\"")
                    else -> null
                }
            },
            onChangedRefresh = { url, _ ->
                refreshedUrls.add(url)
                true
            }
        )

        assertEquals(setOf(changedUrl), result)
        assertEquals(listOf(changedUrl), refreshedUrls)
        assertFalse("Uncached URL should not be probed", probedUrls.contains(uncachedUrl))
        assertEquals(3, probedUrls.size)
        assertEquals("etag:\"new\"", ThumbnailRefreshHelper.getRecordedValidator(changedUrl))
    }

    @Test
    fun findChangedUrls_doesNotReportChangedWhenRefreshFails() = runTest {
        val url = "https://static-cdn.jtvnw.net/previews-ttv/live_user_fail-640x360.jpg"
        ThumbnailRefreshHelper.recordResponseHeaders(url, headersOf("ETag", "\"old\""))

        val result = ThumbnailRefreshHelper.findChangedUrls(
            urls = listOf(url),
            cacheStateProvider = { true to ThumbnailRefreshHelper.getRecordedValidator(it) },
            headerProber = { headersOf("ETag", "\"new\"") },
            onChangedRefresh = { _, _ -> false }
        )

        assertTrue(result.isEmpty())
        assertEquals("etag:\"old\"", ThumbnailRefreshHelper.getRecordedValidator(url))
    }

    @Test
    fun parseMetadataHeaders_readsCoilDiskCacheMetadataFormat() {
        val metadata = """
            1700000000000
            1700000000100
            1
            3
            content-type:image/jpeg
            etag:"d1a3f59e51e835b4"
            content-length:48167
        """.trimIndent() + "\n"

        val headers = ThumbnailRefreshHelper.parseMetadataHeaders(Buffer().writeUtf8(metadata))
        assertNotNull(headers)
        assertEquals("\"d1a3f59e51e835b4\"", headers?.get("ETag"))
        assertEquals("etag:\"d1a3f59e51e835b4\"", ThumbnailRefreshHelper.extractValidator(headers!!))
    }
}
