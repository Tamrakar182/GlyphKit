# MCP tools

What an agent can ask GlyphKit. How to use them is in [AGENT_ANIMATIONS.md](AGENT_ANIMATIONS.md) and [MCP_DIAGNOSTICS.md](MCP_DIAGNOSTICS.md).

This page is generated from the code.

| Tool | What it does | Changes something | Arguments (required in bold) |
|---|---|---|---|
| `glyph_get_animation_schema` | The JSON Schema of GlyphScript, the format patterns are written in, with an example. Read it before writing a pattern. |  |  |
| `glyph_get_effect_catalog` | Every effect a track can use, what it looks like and which settings matter to it. |  |  |
| `glyph_get_device_geometry` | Where each light sits, and the groups and order effects travel along. |  | `device` |
| `glyph_list_patterns` | Built-in patterns, saved ones and suggestions. |  | `status`, `includeBuiltIn` |
| `glyph_generate_variations` | Ready-made, always repeatable variations of a pattern: slower, softer, mirrored and so on. For your own ideas, write scripts instead. |  | `patternId`, `script`, `count`, `seed` |
| `glyph_validate_pattern` | Checks a pattern and lists every problem with its place in the script. |  | `patternId`, `script` |
| `glyph_compile_pattern` | Checks and compiles a pattern, and measures its brightness, flashing and timing. |  | `patternId`, `script` |
| `glyph_render_preview` | Pictures of single moments of a pattern. |  | `patternId`, `script`, `timesMs`, `style`, `parameters` |
| `glyph_render_contact_sheet` | One picture with evenly spaced frames of a pattern. Look at it before you suggest the pattern to anyone. |  | `patternId`, `script`, `frameCount`, `columns`, `includeTimestamps`, `style`, `device`, `parameters` |
| `glyph_compare_patterns` | One picture with a strip of frames and a light-over-time chart per pattern, and their measurements side by side. |  | `patternIds`, `scripts` |
| `glyph_analyze_pattern` | Duration, brightness, flashing and update rate of a pattern. The intensity is an estimate of how striking it looks, not of power use. |  | `patternId`, `script`, `includePictures` |
| `glyph_preview_pattern` | Plays a pattern on the phone's real lights, once. Look at a contact sheet first. The person's limits and quiet hours apply. The answer says whether frames were handed to the lights, never that light was seen. | yes | `patternId`, `script` |
| `glyph_preview_variations` | Puts 1 to 6 patterns side by side in the phone app, where the person can compare, try, save or reject them. Ask for their choice with glyph_get_preview_feedback; nothing is pushed to you. | yes | **`scripts`**, `note` |
| `glyph_get_preview_feedback` | What the person did with your suggestions: saved, rejected, marked as favourite, or asked to change. |  |  |
| `glyph_refine_pattern` | Changes a saved or suggested pattern and keeps the earlier version. Changing a built-in one makes a copy. | yes | **`patternId`**, `changes`, `script`, `note` |
| `glyph_save_pattern` | Keeps a suggestion, or saves a new script. Do this once the person has chosen. | yes | `patternId`, `script` |
| `glyph_assign_pattern` | Makes a pattern answer an event from now on, for example AGENT_TURN_STARTED in claude-code. Patterns for work in progress repeat until the work ends. | yes | **`patternId`**, **`events`**, `source`, `project`, `minimumDurationSeconds` |
| `glyph_list_rules` | Which pattern answers which event. |  |  |
| `glyph_export_pattern` | A pattern as text that can be shared and imported elsewhere. |  | **`patternId`** |
| `glyph_import_pattern` | Checks an exported pattern and saves it. | yes | **`text`** |
| `glyph_stop` | Turns the lights off now and empties the queue. | yes |  |
| `glyph_get_health` | Start here: is everything running, and what looks wrong? |  |  |
| `glyph_get_metrics` | Counts, averages and percentiles. Percentiles are within about 10%. |  | `metrics`, `timeRange` |
| `glyph_get_analytics` | How often each event happened, which tool caused the most failures, and which patterns kept the lights on longest. |  | `timeRange` |
| `glyph_get_recent_errors` | Failed events and logged errors, newest first, each with its trace. |  | `timeRange`, `limit` |
| `glyph_get_logs` | Search the redacted logs of the computer and the phone. |  | `timeRange`, `minimumLevel`, `module`, `event`, `traceId`, `text`, `limit` |
| `glyph_get_trace` | Every step of one action. Durations are reliable; start times of the phone and the computer come from different clocks, so don't subtract them. |  | **`traceId`** |
| `glyph_find_event` | Find events by tool, type, project or session. |  | `source`, `eventType`, `project`, `sessionId`, `timeRange`, `includeTrace`, `limit` |
| `glyph_get_connection_health` | The link to the phone: state, delays, losses and its latest messages, without their content. |  | `timeRange` |
| `glyph_get_hardware_health` | What the phone says about its lights. Nothing's SDK hides most errors, so no error isn't proof of light. |  |  |
| `glyph_get_scheduler_state` | What is playing, what waits, and the latest decisions with their reasons. |  |  |
| `glyph_get_rule_evaluation` | Why each rule did or didn't answer an event, condition by condition. Kept since the desktop agent started. |  | `traceId`, `limit` |
| `glyph_get_animation_metrics` | Playback numbers: frames, skipped frames, evaluation time, suppressions. Look here when an animation stutters. |  | `timeRange` |
| `glyph_get_mcp_metrics` | Calls, failures and delays per tool. |  | `timeRange` |
| `glyph_get_crash_summary` | Crashes and failures that were survived. |  | `timeRange`, `limit` |
| `glyph_diagnose_event` | Follows the latest matching event through rules, delivery, scheduling and the lights, and says where it stopped. Only states what the records show. |  | `source`, `eventType`, `project`, `sessionId`, `timeRange`, `includeTrace`, `limit` |
| `glyph_run_self_test` | Checks storage, patterns, the link and the phone, without using the lights. |  |  |
