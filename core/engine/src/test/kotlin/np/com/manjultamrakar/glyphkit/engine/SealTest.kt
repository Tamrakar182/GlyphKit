package np.com.manjultamrakar.glyphkit.engine

import kotlin.test.*
import kotlinx.coroutines.test.runTest
import np.com.manjultamrakar.glyphkit.engine.protocol.Proof.Side
import np.com.manjultamrakar.glyphkit.engine.protocol.Seal

class SealTest {
    private val phone = Seal("secret", Side.PHONE, "a", "b")
    private val desktop = Seal("secret", Side.DESKTOP, "a", "b")
    private suspend fun Seal.seal(text: String): ByteArray { lateinit var out: ByteArray; send(text) { out = it }; return out }

    @Test fun `each side reads the other`() = runTest {
        for (text in listOf("one", "", "ünï ☄")) { assertEquals(text, desktop.open(phone.seal(text))); assertEquals(text, phone.open(desktop.seal(text))) }
        assertFalse("hunter2" in String(phone.seal("hunter2"), Charsets.ISO_8859_1))
        assertNotEquals(phone.seal("same").toList().drop(8), phone.seal("same").toList().drop(8))
    }

    @Test fun `a change, a repeat, an old one and an echo are refused, and the next good one still opens`() = runTest {
        val first = phone.seal("first"); val second = phone.seal("second")
        for (i in second.indices) assertNull(desktop.open(second.clone().also { it[i] = (it[i] + 1).toByte() }), "byte $i")
        assertEquals("second", desktop.open(second))
        assertNull(desktop.open(second)); assertNull(desktop.open(first)); assertNull(phone.open(phone.seal("echo")))
        assertNull(desktop.open(ByteArray(0))); assertNull(desktop.open("""{"v":1}""".toByteArray()))
        assertEquals("third", desktop.open(phone.seal("third")))
    }

    @Test fun `another secret or another connection opens nothing`() = runTest {
        val sealed = phone.seal("x")
        for (other in listOf(Seal("other", Side.DESKTOP, "a", "b"), Seal("secret", Side.DESKTOP, "c", "b"), Seal("secret", Side.DESKTOP, "a", "c"))) assertNull(other.open(sealed))
    }

    @Test fun `a message that couldn't be sent doesn't stop the next one`() = runTest {
        assertFails { phone.send("lost") { error("gone") } }; assertEquals("next", desktop.open(phone.seal("next")))
    }
}
