package com.glyphkit.observability.storage

import com.glyphkit.observability.api.GlyphJson
import java.io.File
import java.io.FileOutputStream
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.serialization.KSerializer

/** The newest [capacity] items, safe to use from any thread. */
class RingBuffer<T>(private val capacity: Int) {
    private val items = ArrayDeque<T>()
    private val listeners = CopyOnWriteArrayList<(T) -> Unit>()

    fun add(item: T) {
        synchronized(items) {
            if (items.size == capacity) items.removeFirst()
            items.addLast(item)
        }
        for (listener in listeners) runCatching { listener(item) }
    }

    /** Puts [older] before what is already here, for loading history after start. */
    fun prepend(older: List<T>) = synchronized(items) {
        for (item in older.asReversed()) {
            if (items.size == capacity) break
            items.addFirst(item)
        }
    }

    fun snapshot(): List<T> = synchronized(items) { items.toList() }
    fun clear() = synchronized(items) { items.clear() }

    fun listen(listener: (T) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }
}

/**
 * Runs all disk work on one background thread. Callers never wait: when the queue is full the
 * work is dropped and counted, because losing a log is better than stalling an animation.
 */
class BackgroundWriter(name: String, capacity: Int = 8_192) : AutoCloseable {
    private val queue = ArrayBlockingQueue<() -> Unit>(capacity)
    val dropped = AtomicLong()
    @Volatile private var closed = false

    private val worker = thread(name = name, isDaemon = true, priority = Thread.MIN_PRIORITY) {
        while (true) {
            val task = try {
                queue.poll(250, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                null
            }
            if (task != null) runCatching(task) else if (closed) break
        }
    }

    fun submit(task: () -> Unit) {
        if (closed || !queue.offer(task)) dropped.incrementAndGet()
    }

    /** Waits until everything queued so far is written, or [timeoutMs] passes. */
    fun flush(timeoutMs: Long = 2_000): Boolean {
        if (Thread.currentThread() === worker) return true
        val done = CountDownLatch(1)
        if (!queue.offer({ done.countDown() }, timeoutMs, TimeUnit.MILLISECONDS)) return false
        return done.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    override fun close() {
        closed = true
        worker.join(2_000)
    }
}

/** Append-only JSON lines in rotating files. Only call from the [BackgroundWriter] thread. */
class RotatingFile<T>(
    private val directory: File,
    private val serializer: KSerializer<T>,
    private val retention: () -> Duration,
    private val maxBytes: () -> Long,
) {
    private var current: File? = null
    private var stream: FileOutputStream? = null
    private var written = 0L

    fun append(item: T) {
        val line = (GlyphJson.encodeToString(serializer, item) + "\n").toByteArray()
        if (stream == null || written + line.size > fileLimit()) rotate()
        stream?.write(line)
        written += line.size
    }

    private fun fileLimit() = (maxBytes() / 8).coerceIn(64 * 1024L, 4 * 1024 * 1024L)

    private fun rotate() {
        stream?.close()
        directory.mkdirs()
        var file = File(directory, "${System.currentTimeMillis()}.jsonl")
        while (file.exists()) file = File(directory, "${file.nameWithoutExtension.toLong() + 1}.jsonl")
        current = file
        stream = FileOutputStream(file, true)
        written = 0
        prune()
    }

    private fun files() = directory.listFiles { file -> file.extension == "jsonl" }.orEmpty().sortedBy { it.name }

    fun prune() {
        val cutoff = System.currentTimeMillis() - retention().toMillis()
        var total = 0L
        for (file in files().asReversed()) {
            total += file.length()
            if (file != current && (file.lastModified() < cutoff || total > maxBytes())) file.delete()
        }
    }

    /** The newest [limit] readable entries, oldest first. Damaged lines are skipped. */
    fun load(limit: Int): List<T> {
        val result = ArrayDeque<T>()
        for (file in files().asReversed()) {
            if (file == current) continue
            val items = file.readLines().mapNotNull { runCatching { GlyphJson.decodeFromString(serializer, it) }.getOrNull() }
            for (item in items.asReversed()) {
                if (result.size == limit) return result.toList()
                result.addFirst(item)
            }
        }
        return result.toList()
    }

    fun clear() {
        stream?.close()
        stream = null
        current = null
        files().forEach { it.delete() }
    }

    fun close() {
        stream?.close()
        stream = null
    }
}

/** Replaces [file] in one step, so a crash can't leave half a document behind. */
fun writeAtomically(file: File, text: String) {
    file.parentFile?.mkdirs()
    val temporary = File(file.parentFile, ".${file.name}.tmp")
    temporary.writeText(text)
    if (!temporary.renameTo(file)) {
        file.delete()
        check(temporary.renameTo(file)) { "Could not replace ${file.name}" }
    }
}
