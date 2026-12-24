# GlyphScript

A light animation as JSON. It is data: nothing in it runs as code.

```json
{
  "schemaVersion": 1,
  "name": "Midnight Comet",
  "durationMs": 2400,
  "repeatCount": 3,
  "brightness": 0.45,
  "tracks": [
    { "target": "ARC", "effect": "COMET", "tailLength": 8, "easing": "EASE_IN_OUT" },
    { "target": "A", "effect": "BREATHE", "minimumBrightness": 0.05, "maximumBrightness": 0.3 }
  ]
}
```

Save it as `comet.json` and run `glyphkit play comet.json`. Mistakes come back with the path of the field.

- **Targets:** `ALL`, `ARC` (C1 to C24), `A`, `B`, one channel (`C5`), a range (`C1-C8`), a list (`A,B`) or a name from `groups`.
- **Effects:** see [ANIMATION_EFFECTS.md](ANIMATION_EFFECTS.md).
- **Time:** `startMs`, `delayMs`, `durationMs` (one run), `repeatCount` (0 means until stopped), `phase`, `spread`, `speed`, and `playback` `FORWARD`, `REVERSE` or `ALTERNATE`.
- **Groups:** `children` with `arrangement` `PARALLEL` or `SEQUENCE`, up to 4 deep.
- **Blending:** `REPLACE`, `MAXIMUM` (default), `ADD`, `MULTIPLY`, `AVERAGE`.
- **Easing:** a name, or `{"type":"CUBIC_BEZIER","points":[x1,y1,x2,y2]}`.
- **Inheritance:** `"extends": "midnight-comet"` starts from a saved pattern. Fields you give replace its own.
- **Chance:** the same `seed` always gives the same sparkle.

## Reacting to values

```json
{
  "schemaVersion": 1,
  "name": "Busy Comet",
  "durationMs": 2600,
  "repeatCount": 0,
  "parameters": { "agents": { "minimum": 0, "maximum": 10, "default": 1, "source": "ACTIVE_SUBAGENTS" } },
  "tracks": [
    { "target": "ARC", "effect": "COMET", "speedBinding": { "parameter": "agents", "inputRange": [1, 10], "outputRange": [0.5, 2.0] } }
  ]
}
```

Sources: `TASK_PROGRESS`, `TASK_DURATION_SECONDS`, `ACTIVE_TASKS`, `ACTIVE_SUBAGENTS`, `BUILD_DURATION_SECONDS`, `CONNECTION_LATENCY_MS`, `BATTERY_PERCENT`, `CURRENT_HOUR`. So far only `ACTIVE_SUBAGENTS` and the two durations are fed in; the others use their default. Changes glide over about a quarter of a second.
