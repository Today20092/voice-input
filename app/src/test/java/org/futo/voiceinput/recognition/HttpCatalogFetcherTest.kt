package org.futo.voiceinput.recognition

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HttpCatalogFetcherTest {
    private val body = "catalog".toByteArray()
    private val signature = "signature".toByteArray()
    private val requests = mutableListOf<Request>()

    @Test fun catalogSignatureAndEtagAreFetchedAcrossHttpsRedirects() {
        val storage = "https://storage.example.net/catalog"
        val payload = fetched(fetch(etag = "\"old\"", replies = mapOf(
            CATALOG to redirect(storage),
            storage to Reply(200, body, "ETag" to "\"new\""),
            SIGNATURE to redirect("/moved.sig"),
            "https://example.com/moved.sig" to Reply(200, signature))))
        assertArrayEquals(body, payload.body)
        assertArrayEquals(signature, payload.signature)
        assertEquals("\"new\"", payload.etag)
        assertEquals(listOf("\"old\"", "\"old\"", null, null), requests.map { it.header("If-None-Match") })
        assertTrue(requests.all { it.header("User-Agent") == "Today20092-VoiceInput" })
    }

    @Test fun unchangedCatalogIsNotDownloadedAgain() {
        assertEquals(CatalogFetchResult.NotModified, fetch(etag = "\"old\"", replies = mapOf(CATALOG to Reply(304))))
        assertEquals("\"old\"", requests.single().header("If-None-Match"))
    }

    @Test fun etagThatCannotBeSentIsLeftOut() {
        val result = fetch(etag = "bad\nvalue", replies = mapOf(CATALOG to Reply(200, body)))
        assertArrayEquals(body, fetched(result).body)
        assertNull(requests.first().header("If-None-Match"))
    }

    @Test fun httpErrorsAreReported() {
        listOf(404, 500).forEach { code ->
            assertEquals(failed(CatalogRefreshFailureKind.HTTP), fetch(mapOf(CATALOG to Reply(code))))
        }
    }

    @Test fun missingOrOversizedSignatureIsNull() {
        listOf(Reply(404), Reply(200, ByteArray(4097)), redirect("http://example.com/models.json.sig")).forEach {
            val payload = fetched(fetch(mapOf(CATALOG to Reply(200, body), SIGNATURE to it)))
            assertArrayEquals(body, payload.body)
            assertNull(payload.signature)
        }
    }

    @Test fun oversizedCatalogIsRefusedWithAndWithoutAContentLength() {
        val limit = CatalogValidator.MAX_CATALOG_BYTES
        // The declared length alone must stop the download: this body has nothing to read.
        val declared = Reply(200, responseBody = { Buffer().asResponseBody(null, limit + 1L) })
        val chunked = Reply(200, responseBody = { Buffer().write(ByteArray(limit + 1)).asResponseBody(null, -1L) })
        listOf(declared, chunked).forEach {
            assertEquals(failed(CatalogRefreshFailureKind.SIZE_LIMIT), fetch(mapOf(CATALOG to it)))
        }
        val largest = fetched(fetch(mapOf(CATALOG to Reply(200, ByteArray(limit)))))
        assertEquals(limit, largest.body.size)
    }

    @Test fun plainHttpIsNeverRequested() {
        assertEquals(failed(CatalogRefreshFailureKind.HTTP),
            fetch(mapOf(CATALOG to redirect("http://example.com/models.json"))))
        assertEquals(listOf(CATALOG), requests.map { it.url.toString() })

        requests.clear()
        listOf("http://example.com/models.json", "", "not a url").forEach { url ->
            assertEquals(failed(CatalogRefreshFailureKind.HTTP), fetch(emptyMap(), url = url))
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun redirectLoopsStopAfterFiveHops() {
        assertEquals(failed(CatalogRefreshFailureKind.HTTP), fetch(mapOf(CATALOG to redirect(CATALOG))))
        assertEquals(6, requests.size)
    }

    @Test fun connectionErrorsAreReportedAsNetwork() {
        val offline = Reply(200, responseBody = { throw IOException("offline") })
        assertEquals(failed(CatalogRefreshFailureKind.NETWORK), fetch(mapOf(CATALOG to offline)))
        assertEquals(failed(CatalogRefreshFailureKind.NETWORK),
            fetch(mapOf(CATALOG to Reply(200, body), SIGNATURE to offline)))
    }

    private class Reply(
        val code: Int,
        bytes: ByteArray = ByteArray(0),
        vararg val headers: Pair<String, String>,
        val responseBody: () -> ResponseBody = { bytes.toResponseBody() }
    )

    private fun redirect(location: String) = Reply(302, ByteArray(0), "Location" to location)

    private fun failed(kind: CatalogRefreshFailureKind) = CatalogFetchResult.Failed(kind)

    private fun fetched(result: CatalogFetchResult) = (result as CatalogFetchResult.Fetched).payload

    /** Answers from [replies] without a network. Any other address is a 404. */
    private fun fetch(replies: Map<String, Reply>, etag: String? = null, url: String = CATALOG): CatalogFetchResult {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            val reply = replies[chain.request().url.toString()] ?: Reply(404)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(reply.code).message("Test").body(reply.responseBody())
                .apply { reply.headers.forEach { (name, value) -> header(name, value) } }
                .build()
        }.build()
        return runBlocking { HttpCatalogFetcher(url, client = client).fetch(etag) }
    }

    private companion object {
        const val CATALOG = "https://example.com/models.json"
        const val SIGNATURE = "https://example.com/models.json.sig"
    }
}
