package np.com.manjultamrakar.glyphkit.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.serialization.json.*
import np.com.manjultamrakar.glyphkit.desktop.integrations.Setup
import np.com.manjultamrakar.glyphkit.desktop.integrations.Step
import np.com.manjultamrakar.glyphkit.desktop.integrations.Tool

class WindowsSetupTest {
    private val user = Files.createTempDirectory("glyphkit-windows").toFile()
    private val install = File(user, "Glyph Kit").apply { File(this, "integrations").mkdirs(); File("src/dist/integrations/glyphkit-opencode.js").copyTo(File(this, "integrations/glyphkit-opencode.js")) }
    private val hook = "$install/bin/glyphkit-hook.exe".replace('\\', '/')
    private fun setup(vararg environment: Pair<String, String>) = Setup(install, user, mapOf(*environment), windows = true) { null }
    private fun Setup.edit(tool: Tool) = connect(tool).filterIsInstance<Step.Edit>().forEach { apply(it) }
    private fun json(path: String) = Json.parseToJsonElement(File(user, path).readText()).jsonObject
    private fun firstHook(path: String, event: String) = json(path)["hooks"]!!.jsonObject[event]!!.jsonArray.single().jsonObject["hooks"]!!.jsonArray.single().jsonObject

    @AfterTest fun clean() { user.deleteRecursively() }

    @Test fun `Claude Code starts the hook program without a shell`() {
        val setup = setup(); setup.edit(Tool.CLAUDE_CODE)
        val added = firstHook(".claude/settings.json", "Stop")
        assertEquals(hook, added["command"]!!.jsonPrimitive.content)
        assertEquals(listOf("claude-code"), added["args"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(setup.connect(Tool.CLAUDE_CODE).none { it is Step.Edit })
        setup.disconnect(Tool.CLAUDE_CODE).filterIsInstance<Step.Edit>().forEach { setup.apply(it) }
        assertEquals(JsonObject(emptyMap()), json(".claude/settings.json"))
    }

    @Test fun `the other tools get the program in quotes`() {
        val setup = setup(); for (tool in listOf(Tool.CODEX, Tool.ANTIGRAVITY, Tool.OPENCODE)) setup.edit(tool)
        assertEquals("\"$hook\" codex", firstHook(".codex/hooks.json", "Stop")["command"]!!.jsonPrimitive.content)
        assertEquals("\"$hook\" antigravity", json(".gemini/config/hooks.json")["glyphkit"]!!.jsonObject["Stop"]!!.jsonArray.single().jsonObject["command"]!!.jsonPrimitive.content)
        assertTrue("const HOOK = \"$hook\"" in File(user, ".config/opencode/plugins/glyphkit.js").readText())
        assertEquals(File(install, "bin/glyphkit.exe").path, json(".config/opencode/opencode.json")["mcp"]!!.jsonObject["glyphkit"]!!.jsonObject["command"]!!.jsonArray.first().jsonPrimitive.content)
    }

    @Test fun `Gradle reads the path without escapes`() {
        val setup = setup(); setup.edit(Tool.GRADLE)
        assertFalse('\\' in File(user, ".gradle/init.d/glyphkit.init.gradle").readText())
    }

    @Test fun `a tool installed by npm is found`() {
        val tools = File(user, "npm").apply { mkdirs() }
        assertFalse(setup("PATH" to tools.path).installed(Tool.CLAUDE_CODE))
        File(tools, "claude.cmd").writeText("")
        assertTrue(setup("PATH" to tools.path).installed(Tool.CLAUDE_CODE))
    }
}
