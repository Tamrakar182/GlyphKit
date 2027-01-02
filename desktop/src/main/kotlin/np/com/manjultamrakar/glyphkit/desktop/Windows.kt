package np.com.manjultamrakar.glyphkit.desktop

import java.io.File

object Windows {
    val here: Boolean = System.getProperty("os.name").startsWith("Windows")
    private const val LOGIN_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"

    fun find(command: String, path: String): File? =
        path.split(File.pathSeparator).filter { it.isNotBlank() }.flatMap { folder -> listOf("exe", "cmd", "bat").map { File(folder, "$command.$it") } }.firstOrNull { it.isFile }

    fun agent(install: File): List<String> {
        val packaged = File(install, "bin/glyphkit-agent.exe")
        return if (packaged.isFile) listOf(packaged.path) else listOf(File(install, "bin/glyphkit.bat").path, "daemon")
    }

    fun startAtLogin(program: String): List<String> = listOf("reg", "add", LOGIN_KEY, "/v", "GlyphKit", "/t", "REG_SZ", "/d", "\"\\\"$program\\\"\"", "/f")
}
