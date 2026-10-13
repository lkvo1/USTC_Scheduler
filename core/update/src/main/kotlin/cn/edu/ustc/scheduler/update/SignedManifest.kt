package cn.edu.ustc.scheduler.update

import org.json.JSONException
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * ECDSA P-256 signatures over the manifest text. The private key stays on the publisher's
 * machine; the app embeds the public key (X.509 SubjectPublicKeyInfo, Base64). P-256 rather than
 * Ed25519 because Android only verifies Ed25519 from API 33 and minSdk is 26.
 */
object ManifestSignature {
    private const val ALGORITHM = "SHA256withECDSA"

    fun generateKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    /** Signs [data] with a PKCS#8-encoded EC private key; returns the DER signature in Base64. */
    fun sign(data: ByteArray, privateKeyPkcs8: ByteArray): String {
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(privateKeyPkcs8))
        val signer = Signature.getInstance(ALGORITHM).apply {
            initSign(key)
            update(data)
        }
        return Base64.getEncoder().encodeToString(signer.sign())
    }

    /** False for a wrong signature, a malformed signature or a malformed key. */
    fun verify(data: ByteArray, signature: String, publicKey: String): Boolean = try {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKey.trim())))
        Signature.getInstance(ALGORITHM).run {
            initVerify(key)
            update(data)
            verify(Base64.getDecoder().decode(signature.trim()))
        }
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}

/**
 * update.json: `{"manifest": "<manifest JSON as a string>", "signature": "<Base64>"}`. The
 * manifest travels as a string so the signed bytes survive any re-serialization, and manifest and
 * signature live in one file that the publisher replaces atomically.
 */
object SignedManifest {
    fun wrap(manifestJson: String, signature: String): String =
        JSONObject().put("manifest", manifestJson).put("signature", signature).toString(2)

    /**
     * Verifies the envelope against [publicKey] and parses it. A manifest for another
     * [packageName] is refused, so a key reused across apps cannot cross-install.
     */
    fun open(envelope: String, publicKey: String, packageName: String): UpdateManifest {
        val (manifest, signature) = try {
            val o = JSONObject(envelope)
            o.getString("manifest") to o.getString("signature")
        } catch (e: JSONException) {
            throw UpdateException("更新信息格式不对", e)
        }
        if (!ManifestSignature.verify(manifest.toByteArray(Charsets.UTF_8), signature, publicKey)) {
            throw UpdateException("更新信息签名无效，已忽略")
        }
        val parsed = UpdateManifest.parse(manifest)
        if (parsed.packageName != packageName) throw UpdateException("更新信息不属于本应用")
        return parsed
    }
}
