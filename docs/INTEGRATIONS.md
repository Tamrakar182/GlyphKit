# Connecting your tools

GlyphKit never edits another tool's settings. `glyphkit setup <tool>` prints what to add, with the right paths for your copy.

| Tool | Command | What it reports |
|---|---|---|
| Claude Code | `glyphkit setup claude-code` | Sessions, turns, interruptions, failures, approvals, subagents |
| Codex | `glyphkit setup codex` | The same. Codex skips new hooks until you review them with `/hooks` |
| Gradle and Android Studio | `glyphkit setup gradle` | Builds, their length, tests, installs and the kind of failure. Needs Gradle 8.1 or newer. Reading a project ("sync") isn't reported |
| Anything else | `glyphkit event BUILD_SUCCEEDED --seconds 30 --source make` | Whatever you tell it |

Try it without the tool:

```
echo '{"session_id":"demo","hook_event_name":"UserPromptSubmit","turn_id":"1","cwd":"'$PWD'"}' | bin/glyphkit-hook claude-code
glyphkit sessions
echo '{"session_id":"demo","hook_event_name":"Stop","turn_id":"1"}' | bin/glyphkit-hook claude-code
```

## The same thing only once

- A prompt, question or build that is reported twice, for example by hooks in your settings and in the project, counts once.
- A turn ends once, even if another hook sends the agent back to work.
- Rules can have a pause between two plays (`cooldownMs`). `glyphkit why` shows when that held something back.

## Rules

`glyphkit rules` lists what plays when, and "Choose what plays when" in the phone app shows the same.

```
glyphkit rule agent-done off
glyphkit rule build-success --min 30 --play knight-scanner
glyphkit rule build-success --min any
glyphkit rules restore
```

A shortest or longest length only makes sense for events that report one: finished turns, sessions and builds. Any other event would never match.

## Projects

A project appears as `project-1a2b3c`, made from its folder but not traceable to it. Give it a name with `glyphkit project "Garden app"`, run inside the folder. Subfolders of a repository count as the same project.
