package com.glyphkit.desktop

import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** What the owner calls this computer. Many networks make the host name an address, which helps nobody. */
val computerName: String by lazy {
    val chosen = if (System.getProperty("os.name").startsWith("Mac")) runCatching {
        val process = ProcessBuilder("scutil", "--get", "ComputerName").start()
        process.inputStream.bufferedReader().readText().trim().takeIf { process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0 }
    }.getOrNull() else null
    val host = runCatching { InetAddress.getLocalHost().hostName.substringBefore(".local") }.getOrNull()
    chosen?.takeIf { it.isNotEmpty() } ?: host?.takeIf { name -> name.any(Char::isLetter) && ':' !in name } ?: "your computer"
}
