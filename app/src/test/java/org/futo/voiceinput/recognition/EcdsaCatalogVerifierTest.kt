package org.futo.voiceinput.recognition

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class EcdsaCatalogVerifierTest {
    @get:Rule val temporary = TemporaryFolder()

    private val keys = ecKeys("secp256r1")
    private val body = """{"schemaVersion":1}""".toByteArray()
    private val signature = sign(keys, body)

    @Test fun validSignatureIsAcceptedWithARawOrPemKey() {
        val raw = keys.publicBase64()
        val pem = "-----BEGIN PUBLIC KEY-----\n${raw.chunked(64).joinToString("\r\n")}\n-----END PUBLIC KEY-----\n"
        assertTrue(EcdsaCatalogVerifier(raw).verify(body, signature))
        assertTrue(EcdsaCatalogVerifier(pem).verify(body, signature))
    }

    @Test fun changedBodyOrBadSignatureIsRefused() {
        val verifier = EcdsaCatalogVerifier(keys.publicBase64())
        val changed = body.clone().also { it[0] = (it[0] + 1).toByte() }
        assertFalse(verifier.verify(changed, signature))
        assertFalse(verifier.verify(body, null))
        assertFalse(verifier.verify(body, ByteArray(0)))
        assertFalse(verifier.verify(body, "not a DER signature".toByteArray()))
        assertFalse(verifier.verify(body, signature.copyOf(signature.size - 1)))
        assertFalse(verifier.verify(body, sign(ecKeys("secp256r1"), body)))
    }

    @Test fun unusableKeyRefusesEverything() {
        listOf("", "  \n", "not base64!", "AAAA").forEach { key ->
            assertFalse(key, EcdsaCatalogVerifier(key).verify(body, signature))
        }
        val p384 = ecKeys("secp384r1")
        assertFalse(EcdsaCatalogVerifier(p384.publicBase64()).verify(body, sign(p384, body)))
        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertFalse(EcdsaCatalogVerifier(rsa.publicBase64()).verify(body, signature))
    }

    @Test fun signedCatalogIsUsedCachedCheckedAgainAndReset() = runBlocking {
        val catalog = newerCatalog()
        val fetcher = object : CatalogFetcher {
            override suspend fun fetch(etag: String?) =
                CatalogFetchResult.Fetched(FetchedCatalogPayload(catalog, sign(keys, catalog), "etag"))
        }
        fun repository(key: String = keys.publicBase64()) = RecognitionCatalogRepository(
            bundledSource = { asset.readText() }, cacheDirectory = cache(),
            modelStore = RecognitionModelStore(temporary.root), fetcher = fetcher,
            verifier = EcdsaCatalogVerifier(key))

        assertEquals(CatalogRefreshResult.Failed(CatalogRefreshFailureKind.SIGNATURE), repository(key = "").refresh())

        val updated = repository().refresh() as CatalogRefreshResult.Updated
        assertEquals(1, updated.addedCount)
        assertEquals(CatalogSource.REMOTE, updated.snapshot.source)

        val restarted = repository().also { it.loadOverlay() }
        assertEquals(CatalogSource.CACHED_REMOTE, restarted.current.value.source)
        assertNotNull(restarted.modelById(ADDED_MODEL_ID))

        // Still valid JSON: only the signature can tell that the file changed.
        File(cache(), "remote-catalog.json").appendText(" ")
        val tampered = repository().also { it.loadOverlay() }
        assertEquals(CatalogSource.BUNDLED, tampered.current.value.source)
        assertNull(tampered.modelById(ADDED_MODEL_ID))

        restarted.clearRemoteCache()
        assertEquals(CatalogSource.BUNDLED, restarted.current.value.source)
        assertNull(restarted.modelById(ADDED_MODEL_ID))
        assertTrue(cache().listFiles().orEmpty().isEmpty())
    }

    private val asset = File("src/main/assets/model-catalog.json")

    private fun cache() = File(temporary.root, "catalog")

    /** The bundled catalog with a higher version and one more model. */
    private fun newerCatalog(): ByteArray {
        val bundled = catalogJson.parseToJsonElement(asset.readText()).jsonObject
        val models = bundled.getValue("models").jsonArray
        val added = JsonObject(models.last().jsonObject + mapOf(
            "id" to JsonPrimitive(ADDED_MODEL_ID), "directoryName" to JsonPrimitive(ADDED_MODEL_ID)))
        val version = bundled.getValue("catalogVersion").jsonPrimitive.int + 1
        return JsonObject(bundled + mapOf(
            "catalogVersion" to JsonPrimitive(version), "models" to JsonArray(models + added)
        )).toString().toByteArray()
    }

    private fun ecKeys(curve: String): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()

    private fun KeyPair.publicBase64(): String = Base64.getEncoder().encodeToString(public.encoded)

    private fun sign(keys: KeyPair, bytes: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(keys.private)
        update(bytes)
        sign()
    }

    private companion object {
        const val ADDED_MODEL_ID = "signed-test-model"
    }
}
