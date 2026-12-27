package np.com.manjultamrakar.glyphkit.engine.protocol

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class Seal(secret: String, mine: Proof.Side, desktopNonce: String, phoneNonce: String) {
    private val sending = key(secret, mine, desktopNonce, phoneNonce)
    private val receiving = key(secret, if (mine == Proof.Side.PHONE) Proof.Side.DESKTOP else Proof.Side.PHONE, desktopNonce, phoneNonce)
    private val order = Mutex()
    private var sent = 0L
    private var received = 0L

    suspend fun send(text: String, transmit: suspend (ByteArray) -> Unit) = order.withLock {
        val number = ByteBuffer.allocate(NUMBER_BYTES).putLong(++sent).array()
        transmit(number + cipher(Cipher.ENCRYPT_MODE, sending, number).doFinal(text.toByteArray()))
    }

    fun open(sealed: ByteArray): String? {
        if (sealed.size < EXTRA_BYTES) return null
        val number = sealed.copyOf(NUMBER_BYTES)
        val count = ByteBuffer.wrap(number).long
        if (count <= received) return null
        val text = try {
            cipher(Cipher.DECRYPT_MODE, receiving, number).doFinal(sealed, NUMBER_BYTES, sealed.size - NUMBER_BYTES)
        } catch (_: GeneralSecurityException) {
            return null
        }
        received = count
        return String(text)
    }

    companion object {
        private const val NUMBER_BYTES = 8
        private const val TAG_BYTES = 16
        const val EXTRA_BYTES = NUMBER_BYTES + TAG_BYTES

        fun wish(nonce: String): String = "$nonce:sealed"

        private fun key(secret: String, side: Proof.Side, desktopNonce: String, phoneNonce: String) = SecretKeySpec(
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }.doFinal("glyphkit-seal:$side:$desktopNonce:$phoneNonce".toByteArray()), "AES",
        )

        private fun cipher(mode: Int, key: SecretKeySpec, number: ByteArray) =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(TAG_BYTES * 8, ByteArray(4) + number)) }
    }
}
