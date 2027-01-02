package np.com.manjultamrakar.glyphkit.window

import java.io.File

class WindowsAgent(private val program: File) {
    private val folder: File = program.parentFile

    fun start() {
        val _ = runCatching { ProcessBuilder(program.path, "start").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() }
    }

    fun openSetup() {
        val terminal = ProcessBuilder("cmd.exe", "/c", "start", "GlyphKit setup", "cmd.exe", "/k", "glyphkit setup").directory(File(System.getProperty("user.home")))
        val environment = terminal.environment()
        environment["PATH"] = listOfNotNull(folder.path, environment["PATH"]).joinToString(File.pathSeparator)
        val _ = runCatching { terminal.start() }
    }

    companion object {
        fun here(): WindowsAgent? = System.getProperty("compose.application.resources.dir")?.let { File(it, "agent/bin/glyphkit.exe") }?.takeIf { it.isFile }?.let(::WindowsAgent)
    }
}
