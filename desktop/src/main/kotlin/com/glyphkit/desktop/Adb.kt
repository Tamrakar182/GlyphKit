package com.glyphkit.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/** Lets a phone on USB reach the daemon at its own 127.0.0.1. */
object Adb {
    private val program: String? by lazy {
        val name = if (System.getProperty("os.name").startsWith("Windows")) "adb.exe" else "adb"
        val sdks = listOfNotNull(System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT"), "${System.getProperty("user.home")}/Library/Android/sdk", "${System.getProperty("user.home")}/Android/Sdk")
        (sdks.map { File(it, "platform-tools/$name") } + System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, name) })
            .firstOrNull { it.canExecute() }?.path
    }

    val available: Boolean get() = program != null

    private fun run(vararg arguments: String): String? = runCatching {
        val process = ProcessBuilder(listOf(program!!) + arguments).redirectErrorStream(true).start()
        // Read before waiting, or a full pipe would block adb.
        val output = process.inputStream.bufferedReader().readText()
        if (process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0) output else null
    }.getOrNull()

    fun phones(): List<String> = run("devices").orEmpty().lines().drop(1).mapNotNull { line -> line.split('\t').takeIf { it.getOrNull(1) == "device" }?.first() }

    fun hasApp(phone: String) = run("-s", phone, "shell", "pm", "path", "com.glyphkit.android")?.contains("package:") == true

    /** Returns the phones that can now reach [port]. */
    fun connect(port: Int): List<String> = phones().filter { run("-s", it, "reverse", "tcp:$port", "tcp:$port") != null }
}
