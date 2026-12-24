# Letting an agent find out why

> My Glyph did not activate after the last Gradle build. Investigate why.

`glyph_diagnose_event` with `{"source":"gradle"}` follows the latest event through every step and answers, for example:

```json
{
  "eventFound": true, "ruleMatched": false, "transportDelivered": false, "animationScheduled": false,
  "outcome": "SUPPRESSED", "reason": "SUPPRESSED_DURATION_THRESHOLD",
  "evidence": ["Rule \"Build succeeded\": Event is BUILD_SUCCEEDED: PASS; Rule is switched on: PASS; Duration is at least 10 s: FAIL; Quiet hours inactive: PASS"],
  "missing": [], "traceId": "…"
}
```

| Outcome | Meaning |
|---|---|
| `PLAYED` | Frames were handed to the lights without an error. Whether light appeared, only a person can say |
| `SUPPRESSED` | Something held it back on purpose: a rule's condition, quiet hours, another pattern |
| `FAILED` | A step failed; `reason` is an [error code](ERROR_CODES.md) and `hint` says what to try |
| `NO_RULE` | No rule is about this event |
| `NOT_FOUND` | The event never reached GlyphKit |
| `UNKNOWN` | The records don't settle it. `missing` names what would |

It states only what the records show. An agent can suggest a change; it can't make one to your rules without the `ASSIGN` permission.

To look further: `glyph_get_trace`, `glyph_get_rule_evaluation`, `glyph_get_connection_health`, `glyph_get_scheduler_state`, `glyph_get_hardware_health`, `glyph_get_recent_errors`. `glyph_run_self_test` checks everything without using the lights. All are listed in [MCP_TOOLS.md](MCP_TOOLS.md).

Rule conditions are kept in memory for the last 200 events. After a restart, the diagnosis reads them from the log instead.
