# Observability

Everything is recorded on the device where it happens, in the background, and never holds up an animation. The phone sends its records to its paired computer, so one place has the whole story.

```kotlin
val o = LocalObservability(ObservedApp("desktop", "daemon", "0.1.0", PROTOCOL_VERSION), File(home, "observability"))
val span = o.tracer.start("Event received", parent)
o.logger("rules").info("RULE_EVALUATED", "matched", EventContext(trace = span.context))
o.analytics.track(EventType.BUILD_SUCCEEDED, EventContext(span.context), durationMs = 4_200)
o.metrics.record(Metric.TRANSPORT_ROUND_TRIP, 12.0)
span.end()
```

`Observability.None` switches everything off without changing any caller.

## Kept for

| Record | Time |
|---|---|
| Debug logs | 24 hours |
| Logs, events, traces | 7 days |
| Crash reports | 30 days |
| Totals | 90 days |

Each kind also has a size limit of 20 MB. When the write queue is full, records are dropped and counted instead of waiting.

## From phone to computer

The phone sends its logs, events, traces, measurements and crash reports to its paired computer. The analytics screen, inspector and `glyphkit` commands read them there: see [ANALYTICS.md](ANALYTICS.md) and [DIAGNOSTICS.md](DIAGNOSTICS.md).

## Rules for code

- Add events, metrics and errors to their registries: `EventType`, `Metric`, `ErrorCode`. No loose strings.
- Don't log single frames. The player adds up a whole playback and records it once.
- Don't claim light. The furthest a program can say is `SDK_SUCCEEDED`; only a person's answer makes it `ILLUMINATION_CONFIRMED`.
