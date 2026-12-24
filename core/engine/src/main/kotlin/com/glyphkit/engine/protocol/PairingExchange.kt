package com.glyphkit.engine.protocol

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The code a person carries from the computer to the phone. Letters that look like digits are left out. */
object PairingCodes {
    const val LENGTH = 8
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun create(random: SecureRandom = SecureRandom()): String = String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

    /** What was meant by what was typed: spaces, small letters and look-alikes are fine. */
    fun clean(typed: String): String = typed.uppercase().map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }.filter { it in ALPHABET }.joinToString("").take(LENGTH)
}

/**
 * One side's half of pairing. Both make a throwaway key and agree on a secret nobody else can work
 * out (ECDH, P-256). A proof made from the code shows that no one in between swapped the keys.
 * Neither the code nor the secret is ever sent.
 */
class PairingExchange {
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val key: String = Base64.getEncoder().encodeToString(pair.public.encoded)

    /** Everything both sides must agree on. */
    data class Meeting(val deviceId: String, val desktopNonce: String, val phoneNonce: String, val desktopKey: String, val phoneKey: String) {
        internal val text get() = "glyphkit-pairing:$desktopNonce:$phoneNonce:$desktopKey:$phoneKey:$deviceId"
    }

    /** What the code proves in one [meeting]. Slow to make on purpose, so codes can't be tried by the million. */
    class CodeProof(code: String, private val meeting: Meeting) {
        private val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(code.toCharArray(), "${meeting.desktopNonce}:${meeting.phoneNonce}".toByteArray(), ROUNDS, 256)).encoded

        fun of(side: Proof.Side): String = hmac(key, "$side:${meeting.text}")
        fun matches(side: Proof.Side, proof: String?): Boolean = proof != null && MessageDigest.isEqual(of(side).toByteArray(), proof.toByteArray())
    }

    /** Only call this once the other side's [CodeProof] matched. */
    fun secret(theirKey: String, meeting: Meeting): String {
        val theirs = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(theirKey)))
        val shared = KeyAgreement.getInstance("ECDH").run { init(pair.private); doPhase(theirs, true); generateSecret() }
        return hmac(shared, "secret:${meeting.text}")
    }

    private companion object {
        const val ROUNDS = 200_000

        fun hmac(key: ByteArray, text: String): String =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
