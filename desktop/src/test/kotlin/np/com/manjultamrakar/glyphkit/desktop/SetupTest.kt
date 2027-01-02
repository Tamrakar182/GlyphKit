package np.com.manjultamrakar.glyphkit.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*
import kotlinx.serialization.json.*
import np.com.manjultamrakar.glyphkit.desktop.integrations.Setup
import np.com.manjultamrakar.glyphkit.desktop.integrations.Step
import np.com.manjultamrakar.glyphkit.desktop.integrations.Tool
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS

@DisabledOnOs(OS.WINDOWS)
class SetupTest {
    private val user = Files.createTempDirectory("glyphkit-setup").toFile()
    private val install = File(user, "opt glyphkit").apply { File(this, "integrations").mkdirs(); File("src/dist/integrations/glyphkit-opencode.js").copyTo(File(this, "integrations/glyphkit-opencode.js")) }
    private val ran = mutableListOf<List<String>>()
    private fun setup(vararg environment: Pair<String, String>, home: File = install) = Setup(home, user, mapOf(*environment), windows = false) { ran += it; null }
    private fun file(path: String, text: String? = null) = File(user, path).apply { parentFile.mkdirs(); text?.let(::writeText) }
    private fun json(path: String) = Json.parseToJsonElement(File(user, path).readText()).jsonObject
    private fun Setup.applyAll(steps: List<Step>) = steps.forEach { apply(it) }
    @AfterTest fun clean() { user.deleteRecursively() }

    @Test fun `hooks join the ones that are there and leave without a trace`() {
        val before = """{"model":"x","hooks":{"Stop":[{"matcher":"a","hooks":[{"type":"command","command":"say done"}]}]},"big":12345678901234567890}"""
        val settings = file(".claude/settings.json", before)
        Files.setPosixFilePermissions(settings.toPath(), PosixFilePermissions.fromString("rw-------"))
        val setup = setup(); setup.applyAll(setup.connect(Tool.CLAUDE_CODE))
        val hooks = json(".claude/settings.json")["hooks"]!!.jsonObject
        assertEquals(listOf("say done", "\"$install/bin/glyphkit-hook\" claude-code"), hooks["Stop"]!!.jsonArray.map { it.jsonObject["hooks"]!!.jsonArray.single().jsonObject["command"]!!.jsonPrimitive.content })
        assertTrue(hooks.keys.containsAll(listOf("UserPromptSubmit", "StopFailure", "PermissionRequest"))); assertTrue("12345678901234567890" in settings.readText())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(settings.toPath()))); assertEquals(before, File(user, ".claude/settings.json.before-glyphkit").readText())
        assertTrue(setup.connect(Tool.CLAUDE_CODE).none { it is Step.Edit }, "a second time changes nothing")
        setup.applyAll(setup.disconnect(Tool.CLAUDE_CODE)); assertEquals(Json.parseToJsonElement(before), json(".claude/settings.json"))
    }

    @Test fun `hooks of a copy elsewhere are replaced where they are`() {
        file(".codex/hooks.json", "{}")
        val old = setup(home = File("/old")); old.applyAll(old.connect(Tool.CODEX).filterIsInstance<Step.Edit>())
        val setup = setup(); setup.applyAll(setup.connect(Tool.CODEX).filterIsInstance<Step.Edit>())
        val text = File(user, ".codex/hooks.json").readText(); assertFalse("/old" in text)
        assertTrue(json(".codex/hooks.json")["hooks"]!!.jsonObject.values.all { it.jsonArray.size == 1 })
        file(".codex/config.toml", "[hooks.state]\n"); assertTrue(setup.connect(Tool.CODEX).none { it is Step.ByHand && "config.toml" in it.what })
        file(".codex/config.toml", "[[hooks.Stop]]\n"); assertTrue(setup.connect(Tool.CODEX).any { it is Step.ByHand && "config.toml" in it.what })
    }

    @Test fun `OpenCode gets a plugin and a server, in either form of its settings`() {
        file(".config/opencode/opencode.json", """{"mcp":{"servers":{"other":{"type":"local","command":["x"]}}}}""")
        val setup = setup(); setup.applyAll(setup.connect(Tool.OPENCODE))
        assertTrue("const HOOK = \"$install/bin/glyphkit-hook\"" in File(user, ".config/opencode/plugins/glyphkit.js").readText())
        assertEquals(setOf("other", "glyphkit"), json(".config/opencode/opencode.json")["mcp"]!!.jsonObject["servers"]!!.jsonObject.keys); assertEquals(emptyList(), setup.connect(Tool.OPENCODE))
        setup.applyAll(setup.disconnect(Tool.OPENCODE)); assertFalse(File(user, ".config/opencode/plugins/glyphkit.js").exists()); assertEquals(setOf("other"), json(".config/opencode/opencode.json")["mcp"]!!.jsonObject["servers"]!!.jsonObject.keys)
        val comments = file(".config/opencode/opencode.jsonc", "{\n  // mine\n}\n")
        assertEquals(1, setup.connect(Tool.OPENCODE).count { it is Step.ByHand }); setup.applyAll(setup.connect(Tool.OPENCODE)); assertTrue("// mine" in comments.readText())
        val elsewhere = setup("XDG_CONFIG_HOME" to "$user/xdg"); elsewhere.applyAll(elsewhere.connect(Tool.OPENCODE)); assertEquals(setOf("glyphkit"), json("xdg/opencode/opencode.json")["mcp"]!!.jsonObject.keys)
    }

    @Test fun `Antigravity and Gradle come and go`() {
        file(".gemini/config/hooks.json", """{"lint":{"Stop":[]}}""")
        val setup = setup()
        for (tool in listOf(Tool.ANTIGRAVITY, Tool.GRADLE)) { setup.applyAll(setup.connect(tool)); assertEquals(emptyList(), setup.connect(tool)) }
        assertEquals(setOf("lint", "glyphkit"), json(".gemini/config/hooks.json").keys); assertEquals("$install/bin/glyphkit", json(".gemini/config/mcp_config.json")["mcpServers"]!!.jsonObject["glyphkit"]!!.jsonObject["command"]!!.jsonPrimitive.content)
        assertTrue("$install/integrations/glyphkit-gradle.jar" in File(user, ".gradle/init.d/glyphkit.init.gradle").readText())
        for (tool in listOf(Tool.ANTIGRAVITY, Tool.GRADLE)) { setup.applyAll(setup.disconnect(tool)); assertEquals(emptyList(), setup.disconnect(tool)) }
        assertEquals(setOf("lint"), json(".gemini/config/hooks.json").keys); assertFalse(File(user, ".gradle/init.d/glyphkit.init.gradle").exists())
    }

    @Test fun `a file that changed meanwhile is left alone and a link stays one`() {
        val real = file("dotfiles/settings.json", "{}"); File(user, ".claude").mkdirs()
        val link = File(user, ".claude/settings.json"); Files.createSymbolicLink(link.toPath(), real.toPath())
        val setup = setup(); val step = setup.connect(Tool.CLAUDE_CODE).first()
        real.writeText("""{"a":1}"""); assertFailsWith<IllegalStateException> { setup.apply(step) }; assertEquals("""{"a":1}""", real.readText())
        setup.apply(setup.connect(Tool.CLAUDE_CODE).first()); assertTrue(Files.isSymbolicLink(link.toPath())); assertTrue("glyphkit-hook" in real.readText())
    }

    @Test fun `the claude command registers the server, replacing another copy`() {
        file("bin/claude", "").setExecutable(true); file(".claude.json", """{"mcpServers":{"glyphkit":{"command":"/old/bin/glyphkit"}}}""")
        val commands = setup("PATH" to "$user/bin").connect(Tool.CLAUDE_CODE).filterIsInstance<Step.Run>().map { it.command.take(3) }
        assertEquals(listOf(listOf("claude", "mcp", "remove"), listOf("claude", "mcp", "add")), commands); assertTrue(ran.isEmpty(), "planning runs nothing that changes anything")
    }

    @Test fun `help and completions know every command, and typos find theirs`() {
        for (command in Commands.all) { assertNotNull(Commands.help(command.name)); for (shell in listOf("bash", "zsh", "fish")) assertTrue(command.name in Commands.completions(shell)!!) }
        assertEquals("status", Commands.closest("statsu")); assertNull(Commands.closest("frobnicate")); assertNull(Commands.completions("tcsh"))
    }
}
