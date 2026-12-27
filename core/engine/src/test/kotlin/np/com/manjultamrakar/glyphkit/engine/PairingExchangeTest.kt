package np.com.manjultamrakar.glyphkit.engine

import kotlin.test.*
import np.com.manjultamrakar.glyphkit.engine.protocol.*
import np.com.manjultamrakar.glyphkit.engine.protocol.PairingExchange.CodeProof
import np.com.manjultamrakar.glyphkit.engine.protocol.PairingExchange.Meeting
import np.com.manjultamrakar.glyphkit.engine.protocol.Proof.Side

class PairingExchangeTest {
    private val desktop = PairingExchange()
    private val phone = PairingExchange()
    private val meeting = Meeting("phone-1", "a", "b", desktop.key, phone.key)

    @Test fun `both sides reach the same secret and a stranger doesn't`() {
        val secret = desktop.secret(phone.key, meeting)
        assertEquals(secret, phone.secret(desktop.key, meeting)); assertEquals(64, secret.length)
        assertNotEquals(secret, PairingExchange().secret(phone.key, meeting))
        assertNotEquals(secret, desktop.secret(phone.key, meeting.copy(phoneNonce = "c")))
    }

    @Test fun `the code vouches for the keys, the device and the side`() {
        val proof = CodeProof("K7QF2MXD", meeting).of(Side.PHONE)
        assertTrue(CodeProof("K7QF2MXD", meeting).matches(Side.PHONE, proof))
        assertFalse(CodeProof("K7QF2MXE", meeting).matches(Side.PHONE, proof))
        assertFalse(CodeProof("K7QF2MXD", meeting).matches(Side.DESKTOP, proof))
        for (changed in listOf(meeting.copy(desktopKey = PairingExchange().key), meeting.copy(phoneKey = PairingExchange().key), meeting.copy(deviceId = "phone-2")))
            assertFalse(CodeProof("K7QF2MXD", changed).matches(Side.PHONE, proof))
        assertFalse(CodeProof("K7QF2MXD", meeting).matches(Side.PHONE, null))
    }

    @Test fun `codes forgive how they are typed`() {
        assertEquals("K7QF01M1", PairingCodes.clean(" k7qf oimL "))
        repeat(50) { val code = PairingCodes.create(); assertEquals(PairingCodes.LENGTH, code.length); assertEquals(code, PairingCodes.clean(code.lowercase().chunked(4).joinToString(" "))) }
    }
}
