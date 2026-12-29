package org.futo.voiceinput.recognition

import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Checks a DER-encoded ECDSA P-256 signature over the exact catalog bytes.
 * [publicKeyBase64] is an X.509 SPKI key, with or without its PEM header. Without a usable key,
 * every catalog is refused.
 */
class EcdsaCatalogVerifier(private val publicKeyBase64: String) : CatalogSignatureVerifier {
    // Lazy, because the repository can be created on the main thread.
    private val publicKey: ECPublicKey? by lazy { runCatching { readKey() }.getOrNull() }

    override fun verify(body: ByteArray, signature: ByteArray?): Boolean {
        if (signature == null || signature.isEmpty()) return false
        val key = publicKey ?: return false
        return runCatching {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update(body)
                verify(signature)
            }
        }.getOrDefault(false) // A malformed signature throws.
    }

    private fun readKey(): ECPublicKey? {
        val encoded = publicKeyBase64
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .filterNot { it.isWhitespace() }
        val key = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(encoded))) as? ECPublicKey
        return key?.takeIf { it.params.curve.field.fieldSize == 256 }
    }
}
