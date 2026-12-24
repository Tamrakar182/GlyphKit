package com.glyphkit.glyphscript

/** Ships with GlyphKit. Saving a change to one of these makes a copy. */
object BuiltInPatterns {
    private fun pattern(id: String, name: String, description: String, durationMs: Int, repeatCount: Int, brightness: Double, vararg tracks: Track, parameters: Map<String, Parameter> = emptyMap()) =
        GlyphScript(id = id, name = name, description = description, durationMs = durationMs, repeatCount = repeatCount, brightness = brightness, parameters = parameters, tracks = tracks.toList())

    private val smooth = Easing(EasingType.EASE_IN_OUT)

    val all: List<GlyphScript> = listOf(
        pattern("midnight-comet", "Midnight Comet", "A slow comet with a soft tail", 2400, 3, 0.45,
            Track("ARC", Effect.COMET, tailLength = 8.0, easing = smooth),
            Track("A", Effect.BREATHE, minimumBrightness = 0.05, maximumBrightness = 0.3)),
        pattern("agent-activity", "Agent Activity", "A comet that speeds up as more subagents work", 2600, 0, 0.5,
            Track("ARC", Effect.COMET, tailLength = 9.0, speedBinding = Binding("activeAgents", listOf(1.0, 10.0), listOf(0.6, 2.0))),
            Track("A,B", Effect.BREATHE, minimumBrightness = 0.03, maximumBrightness = 0.2),
            parameters = mapOf("activeAgents" to Parameter(minimum = 0.0, maximum = 10.0, default = 1.0, source = RuntimeInput.ACTIVE_SUBAGENTS))),
        pattern("needs-you", "Needs You", "A heartbeat for approvals and questions", 1500, 6, 0.8,
            Track("ALL", Effect.HEARTBEAT)),
        pattern("all-done", "All Done", "The arc fills, then everything glows once", 1800, 1, 0.7,
            Track(arrangement = Arrangement.SEQUENCE, children = listOf(
                Track("ARC", Effect.PROGRESS, durationMs = 700, easing = Easing(EasingType.EASE_OUT)),
                Track("ALL", Effect.FADE, durationMs = 1100, easing = Easing(EasingType.EASE_IN))))),
        pattern("build-success", "Build Success", "A sweep up the arc and a soft landing on B", 1600, 2, 0.7,
            Track("ARC", Effect.SWEEP, durationMs = 900, width = 4.0),
            Track("B", Effect.PULSE, startMs = 700, durationMs = 900)),
        pattern("build-failed", "Build Failed", "Two firm pulses, then a rest", 2200, 2, 0.9,
            Track("ALL", Effect.DOUBLE_PULSE)),
        pattern("build-progress", "Build Progress", "Fills the arc as the work moves on", 2000, 0, 0.5,
            Track("ARC", Effect.PROGRESS, bindings = mapOf(Property.progress to Binding("progress", listOf(0.0, 1.0), listOf(0.0, 1.0)))),
            Track("B", Effect.BREATHE, minimumBrightness = 0.05, maximumBrightness = 0.4),
            parameters = mapOf("progress" to Parameter(minimum = 0.0, maximum = 1.0, default = 0.3, source = RuntimeInput.TASK_PROGRESS))),
        pattern("knight-scanner", "Knight Scanner", "A light running back and forth with a fading tail", 2000, 3, 0.6,
            Track("ARC", Effect.SCANNER, tailLength = 7.0)),
        pattern("clockwork", "Clockwork", "Steps round like a mechanical clock, with a tick", 6000, 1, 0.55,
            Track("ARC", Effect.CHASE, count = 1, tailLength = 2.0, durationMs = 6000),
            Track("A", Effect.PULSE, durationMs = 1000, repeatCount = 0, maximumBrightness = 0.35)),
        pattern("gentle-rain", "Gentle Rain", "Drops landing here and there", 6000, 2, 0.5,
            Track("ALL", Effect.RAIN, count = 7)),
        pattern("slow-orbit", "Slow Orbit", "One soft crest going round", 5000, 0, 0.4,
            Track("ALL", Effect.WAVE, width = 4.0)),
        pattern("twin-pulse", "Twin Pulse", "The two ends of the phone answer each other", 2400, 3, 0.6,
            Track("A", Effect.BREATHE), Track("B", Effect.BREATHE, phase = 0.5),
            Track("ARC", Effect.RIPPLE, width = 5.0, maximumBrightness = 0.7)),
        pattern("stardust", "Stardust", "Quiet twinkles", 6000, 0, 0.45,
            Track("ALL", Effect.SPARKLE, density = 0.22)),
        pattern("pendulum", "Pendulum", "A glow swinging from end to end", 2800, 0, 0.5,
            Track("ARC", Effect.PENDULUM, width = 5.0)),
    )

    val byId: Map<String, GlyphScript> = all.associateBy { it.id!! }
}
