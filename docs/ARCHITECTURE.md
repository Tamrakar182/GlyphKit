# Architecture

```
hooks, Gradle, MCP ──HTTP──▶ desktop agent ──────────WebSocket──────────▶ phone app ──▶ Glyph lights
CLI, desktop window ─HTTP──▶ (rules, library, records)                    (limits, scheduler, player)
```

| Module | What it holds |
|---|---|
| `core/observability` | Logs, traces, metrics, events, crash reports, redaction, storage |
| `core/glyphscript` | The animation format, its effects, the evaluator and the safety checks |
| `core/engine` | `playback`: scheduler, player, simulator. `rules`: which event plays what. `protocol`: messages and reliable delivery. `library`: saved patterns and their versions. `insights`: what the dashboard and inspector show |
| `core/device` | The phone's side of the connection. The Android app and `glyphkit simulate` share it |
| `desktop` | The agent, the `glyphkit` command, the MCP server and the integrations |
| `desktopApp` | A window with analytics, inspector and diagnostics |
| `ui` | Those screens, compiled into the desktop window and the Android app alike |
| `gradlePlugin` | Reports builds. Java without dependencies, because it runs inside other people's builds |
| `androidApp` | The phone app and the output to Nothing's SDK |

## Who decides what

- **The desktop decides what should play.** It turns events into requests by way of rules.
- **The phone decides whether it may.** Brightness, flashing, time limits, quiet hours and the master switch live on the phone, are checked for every request, and no message can change them.
- **One evaluator** (`CompiledPattern`) makes every frame, for the lights and for previews.

## From a tool to the rules

- Claude Code, Codex and Antigravity run `bin/glyphkit-hook` for each event. It hands the event to the agent, prints nothing (for Antigravity the empty JSON object it waits for) and always succeeds. OpenCode loads a plugin (`desktop/src/dist/integrations`) that runs the same script.
- `Setup` works out what has to change in a tool's settings, and the command line does it only after a yes.
- `Integrations` turns that into an `Activity`. Only the fields it names are read, so prompts, answers, commands and file contents go no further.
- `Activities` sees every activity once: it keeps the open sessions, measures, and asks the rules.
- The MCP server is a thin program that passes calls to the agent, so agents see the same state as everyone else.

## Connection

- For everything on this computer, and for a phone on a cable, the agent listens on `127.0.0.1:47600`. `adb reverse` gives the phone a way there.
- `glyphkit network wifi`, `tailscale` or `both` opens port 47601 for paired phones. It is off by default, always TLS, and serves `/device` only: no commands, no tools, no pairing. It listens on every address but answers only on those of the chosen kind, never on public ones.
- The computer signs its own certificate. The phone gets its fingerprint and the computer's addresses each time it connects, with a proof made from the pairing secret, and accepts no other certificate. The first time therefore needs the cable.
- The phone tries the cable, then the address that last worked, then the rest: Wi-Fi, Tailscale and, on a Mac, its `.local` name. Tailscale addresses don't change, so they also lead back after the Wi-Fi address did.
- From Android 17 on, Wi-Fi needs the local network permission. The app asks for it on the home screen.
- Pairing uses a code of eight characters, valid for two minutes and five tries. Both sides agree on a secret with throwaway keys (ECDH on P-256) and each proves with the code that nobody swapped them (PBKDF2, HMAC-SHA256). Neither the code nor the secret is sent. From then on both sides prove they know it (HMAC-SHA256 over a fresh nonce) without sending it.
- Local programs need the token in `~/.glyphkit/token`, readable only by you. Requests from web pages are refused.
- A message that matters is repeated until it is confirmed, up to three times, and acted on once.

- After the greeting every message is sealed (AES-256-GCM, new keys for each connection and direction, made from the pairing secret), through the cable as well. Another app on the phone that had taken port 47600 and passed messages on could neither read, change nor repeat them. The phone insists on it, and its proof covers the wish, so it can't be taken out on the way.

**Known gaps:** the greeting itself is readable through the cable: the names and versions of both sides and the computer's addresses. The agent still lets in paired phone apps from before sealing, whose messages through the cable aren't encrypted. Someone who recorded the messages and later stole the pairing secret could read them.

## Nothing's SDK

- `setFrameColors(int[])` takes one level per channel. The SDK itself uses 4000 for "on". Nothing documents neither the range nor how often frames may come.
- The SDK catches errors from Nothing's service and only logs them, and ignores calls made before registration. A call that returns proves little.
- Nothing's readme says only apps on screen may use the lights. On a Phone (2a) with Android 17, a foreground service kept them running behind another app, seen by a person on 2026-12-25. No debug mode or key was needed.
