package np.com.manjultamrakar.glyphkit.desktop

import java.io.File
import java.util.concurrent.TimeUnit

object Adb {
    private val program: String? by lazy {
        val name = if (Windows.here) "adb.exe" else "adb"
        val sdks = listOfNotNull(System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT"), "${System.getProperty("user.home")}/Library/Android/sdk", "${System.getProperty("user.home")}/Android/Sdk", System.getenv("LOCALAPPDATA")?.let { "$it/Android/Sdk" })
        (sdks.map { File(it, "platform-tools/$name") } + System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, name) })
            .firstOrNull { it.canExecute() }?.path
    }

    val available: Boolean get() = program != null

    private fun run(vararg arguments: String): String? = runCatching {
        val process = ProcessBuilder(listOf(program!!) + arguments).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        if (process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0) output else null
    }.getOrNull()

    fun phones(): List<String> = run("devices").orEmpty().lines().drop(1).mapNotNull { line -> line.split('\t').takeIf { it.getOrNull(1) == "device" }?.first() }

    fun hasApp(phone: String) = run("-s", phone, "shell", "pm", "path", "np.com.manjultamrakar.glyphkit.android")?.contains("package:") == true

    fun connect(port: Int): List<String> = phones().filter { run("-s", it, "reverse", "tcp:$port", "tcp:$port") != null }
}
