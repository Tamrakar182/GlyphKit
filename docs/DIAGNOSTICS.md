# Diagnostics

## From the terminal

```
glyphkit status            # what is connected and playing
glyphkit why               # the last decisions, condition by condition
glyphkit trace last        # one event, step by step, on both devices
glyphkit events --failures
```

## The inspector

In the desktop window, and in the phone app under Home, Developer.

| Tab | Shows |
|---|---|
| Events, Logs | A live list to search, filter and pause. Each entry can be copied; it is already redacted |
| Traces | Every step as a bar. Phone and computer each start at their own zero, because their clocks differ |
| Network | GlyphKit's own messages: type, size, answer time, retries. Never their content, and no other traffic |
| Hardware, Scheduler | What the phone says about its lights and its queue right now |
| Animations, MCP, Rules | Playback, tool calls with the names of their arguments, and why each rule did or didn't match |
| Performance, Crashes | Every measurement of today; crashes with the steps before them |

## Crashes

- Uncaught exceptions on both devices are saved and then passed on, so the app still ends and the platform still shows its message.
- On the phone, Android's own reasons for an ended app are read at the next start: not responding, native crash, low memory.
- Crash reports from the phone reach the computer when it connects.

## A file for a bug report

```
glyphkit diagnostics                              # list what it would contain
glyphkit diagnostics glyphkit-diagnostics.zip     # write it
```

Or "Diagnostics" in either app, where every file can be read first. It holds versions, recent logs, traces, totals, crashes, rules and the phone's state. Keys, pairing secrets, prompts, commands and personal paths are left out. Names you gave to projects and patterns are in it. GlyphKit never sends it anywhere.
