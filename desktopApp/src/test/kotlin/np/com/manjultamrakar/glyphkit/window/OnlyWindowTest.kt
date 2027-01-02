package np.com.manjultamrakar.glyphkit.window

import java.io.File
import kotlin.test.*

class OnlyWindowTest {
    private val home = kotlin.io.path.createTempDirectory("glyphkit").toFile()

    @AfterTest fun clean() { home.deleteRecursively() }

    @Test fun `the first window hears when somebody opens GlyphKit again`() {
        val first = OnlyWindow(home)
        assertTrue(first.first)
        assertFalse(first.wanted())
        File(home, "window.show").writeText("")
        assertTrue(first.wanted())
        assertFalse(first.wanted())
    }

    @Test fun `a second window gives way`() {
        val first = OnlyWindow(home)
        assertFalse(OnlyWindow(home).first)
        assertTrue(first.wanted())
    }
}
