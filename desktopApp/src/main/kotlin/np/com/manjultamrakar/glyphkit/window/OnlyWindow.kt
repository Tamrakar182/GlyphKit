package np.com.manjultamrakar.glyphkit.window

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock

class OnlyWindow(home: File) {
    private val request = File(home, "window.show")
    private val lock: FileLock?

    init {
        home.mkdirs()
        lock = runCatching { RandomAccessFile(File(home, "window.lock"), "rw").channel.tryLock() }.getOrNull()
        if (lock != null) request.delete() else request.writeText("")
    }

    val first: Boolean get() = lock != null

    fun wanted(): Boolean = request.exists() && request.delete()
}
