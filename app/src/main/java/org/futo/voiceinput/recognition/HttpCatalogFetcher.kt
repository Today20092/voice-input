package org.futo.voiceinput.recognition

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Downloads the catalog and its detached signature. Every redirect must stay on HTTPS. */
class HttpCatalogFetcher(
    private val catalogUrl: String,
    private val signatureUrl: String = "$catalogUrl.sig",
    private val maxBodyBytes: Int = CatalogValidator.MAX_CATALOG_BYTES,
    private val maxSignatureBytes: Int = 4096,
    client: OkHttpClient = defaultClient()
) : CatalogFetcher {
    // Redirects are followed in download(), which checks each one.
    private val httpClient = client.newBuilder().followRedirects(false).build()

    override suspend fun fetch(etag: String?): CatalogFetchResult = withContext(Dispatchers.IO) {
        try {
            val catalog = download(catalogUrl, maxBodyBytes, etag)
            if (catalog is CatalogFetchResult.Fetched) {
                // A missing, refused or oversized signature stays null, so the repository reports SIGNATURE.
                val signature = download(signatureUrl, maxSignatureBytes, etag = null) as? CatalogFetchResult.Fetched
                CatalogFetchResult.Fetched(catalog.payload.copy(signature = signature?.payload?.body))
            } else {
                catalog
            }
        } catch (_: IOException) {
            CatalogFetchResult.Failed(CatalogRefreshFailureKind.NETWORK)
        }
    }

    /** One file, returned as a payload without a signature. */
    private suspend fun download(address: String, maxBytes: Int, etag: String?): CatalogFetchResult {
        var url: HttpUrl? = address.toHttpUrlOrNull()
        repeat(MAX_REDIRECTS + 1) {
            coroutineContext.ensureActive()
            val target = url?.takeIf { it.isHttps } ?: return HTTP_FAILURE
            val request = Request.Builder().url(target).header("User-Agent", "Today20092-VoiceInput")
            // The saved ETag is not signed, and OkHttp throws on characters it cannot send.
            etag?.takeIf { value -> value.all { it in ' '..'~' } }?.let { request.header("If-None-Match", it) }
            httpClient.newCall(request.build()).execute().use { response ->
                when {
                    response.code == 304 -> return CatalogFetchResult.NotModified
                    response.isSuccessful -> {
                        val body = response.body ?: return HTTP_FAILURE
                        // The length can be unknown or wrong, so the bytes are counted too.
                        if (body.contentLength() > maxBytes || body.source().request(maxBytes + 1L)) {
                            return CatalogFetchResult.Failed(CatalogRefreshFailureKind.SIZE_LIMIT)
                        }
                        return CatalogFetchResult.Fetched(FetchedCatalogPayload(
                            body.source().readByteArray(), signature = null, etag = response.header("ETag")))
                    }
                    response.isRedirect -> {
                        url = response.header("Location")?.let(target::resolve)
                    }
                    else -> return HTTP_FAILURE
                }
            }
        }
        return HTTP_FAILURE
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        val HTTP_FAILURE = CatalogFetchResult.Failed(CatalogRefreshFailureKind.HTTP)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    }
}
