package com.glyphkit.engine.playback

import com.glyphkit.glyphscript.CompiledPattern
import com.glyphkit.observability.api.Span

/** A request on its way through the engine, with everything needed to pause and resume it. */
internal class Playback(val request: PlayRequest, val pattern: CompiledPattern, val order: Long, val submittedNanos: Long) {
    val run = pattern.start()
    val repeats = pattern.totalMs == null
    val inputs = request.inputs.toMutableMap()
    val smoothed = HashMap<String, Double>()

    // Touched only by the player.
    var span: Span? = null
    var playedMs = 0.0
    var activeMs = 0.0
    var frames = 0L
    var skipped = 0L
    var submitted = 0L
    var brightnessSum = 0.0
    val litMs = DoubleArray(pattern.device.channelCount)

    val touched get() = pattern.touchedChannels
}

/**
 * Decides which one request has the lights. It holds no clock and starts nothing, so every rule in
 * it can be tested directly. Not thread-safe: [GlyphEngine] guards it.
 *
 * - A higher priority interrupts a lower one.
 * - Something short interrupts a repeating pattern of the same priority, which carries on afterwards.
 * - Of two repeating patterns with the same priority, the newest shows.
 * - Everything else waits its turn, highest priority first.
 */
internal class Scheduler(private val maxQueue: Int = 20) {
    class Ended(val playback: Playback, val reason: EndReason)
    class Dropped(val playback: Playback, val reason: SuppressionReason)
    class Result(val position: Int, val ended: List<Ended> = emptyList(), val dropped: List<Dropped> = emptyList())

    var current: Playback? = null; private set
    private val waiting = mutableListOf<Playback>()
    val queue: List<Playback> get() = waiting.toList()

    fun submit(new: Playback): Result {
        val ended = mutableListOf<Ended>()
        val dropped = mutableListOf<Dropped>()
        new.request.key?.let { key -> ended += remove(EndReason.REPLACED) { it.request.key == key } }
        val now = current
        if (now == null || interrupts(new, now)) {
            // A short pattern makes no sense when continued from the middle; a repeating one does.
            if (now != null) if (now.repeats) enqueue(now) else ended += Ended(now, EndReason.PREEMPTED)
            current = new
        } else {
            enqueue(new)
        }
        while (waiting.size > maxQueue) dropped += Dropped(waiting.removeAt(waiting.lastIndex), SuppressionReason.QUEUE_FULL)
        return Result(if (current === new) 0 else waiting.indexOf(new) + 1, ended, dropped)
    }

    private fun interrupts(new: Playback, now: Playback): Boolean {
        val difference = new.request.priority.compareTo(now.request.priority)
        return difference > 0 || difference == 0 && now.repeats
    }

    /** Short patterns before repeating ones, or a repeating one would hold them up for ever. */
    private fun enqueue(playback: Playback) {
        waiting += playback
        waiting.sortWith(compareByDescending<Playback> { it.request.priority }.thenBy { it.repeats }.thenBy { if (it.repeats) -it.order else it.order })
    }

    /** Ends [playback] if it still has the lights, and moves on. */
    fun finish(playback: Playback, nowNanos: Long): List<Dropped> {
        if (current === playback) current = null
        return advance(nowNanos)
    }

    /** Gives free lights to the next in line, passing over what has waited too long. */
    fun advance(nowNanos: Long): List<Dropped> {
        val stale = waiting.filter { !it.repeats && (nowNanos - it.submittedNanos) / 1_000_000 > it.request.maxWaitMs }
        waiting.removeAll(stale)
        if (current == null) current = waiting.removeFirstOrNull()
        return stale.map { Dropped(it, SuppressionReason.EXPIRED_IN_QUEUE) }
    }

    /** Takes out everything that [matches]. Call [advance] afterwards. */
    fun remove(reason: EndReason, matches: (Playback) -> Boolean): List<Ended> {
        val gone = (listOfNotNull(current) + waiting).filter(matches)
        if (current in gone) current = null
        waiting.removeAll(gone)
        return gone.map { Ended(it, reason) }
    }

    fun all(): List<Playback> = listOfNotNull(current) + waiting
}
