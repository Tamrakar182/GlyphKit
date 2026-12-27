package np.com.manjultamrakar.glyphkit.engine.playback

import np.com.manjultamrakar.glyphkit.glyphscript.CompiledPattern
import np.com.manjultamrakar.glyphkit.observability.api.Span

internal class Playback(val request: PlayRequest, val pattern: CompiledPattern, val order: Long, val submittedNanos: Long) {
    val run = pattern.start()
    val repeats = pattern.totalMs == null
    val inputs = request.inputs.toMutableMap()
    val smoothed = HashMap<String, Double>()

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

    private fun enqueue(playback: Playback) {
        waiting += playback
        waiting.sortWith(compareByDescending<Playback> { it.request.priority }.thenBy { it.repeats }.thenBy { if (it.repeats) -it.order else it.order })
    }

    fun finish(playback: Playback, nowNanos: Long): List<Dropped> {
        if (current === playback) current = null
        return advance(nowNanos)
    }

    fun advance(nowNanos: Long): List<Dropped> {
        val stale = waiting.filter { !it.repeats && (nowNanos - it.submittedNanos) / 1_000_000 > it.request.maxWaitMs }
        waiting.removeAll(stale)
        if (current == null) current = waiting.removeFirstOrNull()
        return stale.map { Dropped(it, SuppressionReason.EXPIRED_IN_QUEUE) }
    }

    fun remove(reason: EndReason, matches: (Playback) -> Boolean): List<Ended> {
        val gone = (listOfNotNull(current) + waiting).filter(matches)
        if (current in gone) current = null
        waiting.removeAll(gone)
        return gone.map { Ended(it, reason) }
    }

    fun all(): List<Playback> = listOfNotNull(current) + waiting
}
