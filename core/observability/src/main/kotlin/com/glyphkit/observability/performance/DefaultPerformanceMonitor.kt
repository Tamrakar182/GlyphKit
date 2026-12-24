package com.glyphkit.observability.performance

import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.MetricsCollector
import com.glyphkit.observability.api.PerformanceMonitor

/** Create it as early as possible: startup is measured from its creation. */
internal class DefaultPerformanceMonitor(private val metrics: MetricsCollector, private val node: String) : PerformanceMonitor {
    private val created = System.nanoTime()
    private var frames = 0
    private var slowest = 0L
    private var janky = 0L
    private var total = 0L

    override fun startupFinished() = metrics.record(Metric.APP_STARTUP, (System.nanoTime() - created) / 1e6, node)

    /** Reported once per 120 frames, because one record per frame would cost more than it tells. */
    @Synchronized
    override fun frameRendered(durationNanos: Long) {
        frames++
        total += durationNanos
        slowest = maxOf(slowest, durationNanos)
        if (durationNanos > JANK_NANOS) janky++
        if (frames < 120) return
        metrics.record(Metric.APP_FRAME, total / 1e6 / frames, "average")
        metrics.record(Metric.APP_FRAME, slowest / 1e6, "slowest")
        if (janky > 0) metrics.count(Metric.APP_JANKY_FRAMES, janky)
        frames = 0
        total = 0
        slowest = 0
        janky = 0
    }

    override fun sampleMemory() {
        val runtime = Runtime.getRuntime()
        metrics.gauge(Metric.APP_MEMORY, (runtime.totalMemory() - runtime.freeMemory()) / 1048576.0, node)
    }

    private companion object {
        const val JANK_NANOS = 16_700_000L
    }
}
