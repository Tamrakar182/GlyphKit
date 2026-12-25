# GlyphKit

Shows what development tools are doing on the lights of a Nothing Phone (2a). Read `PROGRESS.md` for where things stand and `docs/ARCHITECTURE.md` for how it fits together.

This file is for any coding agent. `CLAUDE.md` holds the same commands and rules for Claude Code: change both together.

## Commands

```
scripts/fetch-glyph-sdk.sh                       # once: Nothing's SDK, which isn't in the repository
./gradlew test                                   # every test
./gradlew :desktop:test --tests '*RulesTest'     # one class
scripts/install-phone.sh                         # build and install the phone app
scripts/release.sh                               # the Homebrew archive and formula, in build/release
./gradlew :desktop:installDist                   # desktop/build/install/glyphkit/bin/glyphkit
./gradlew :androidApp:assembleDebug :androidApp:lintDebug
./gradlew :desktopApp:run                        # analytics and inspector window
./gradlew :desktop:test -PupdateDocs             # after changing EventType, ErrorCode, Effect or an MCP tool
```

## Where things are

| Folder | What it holds |
|---|---|
| `core/observability` | Logs, traces, metrics, the event and error registries |
| `core/glyphscript` | The animation format, evaluator and safety checks |
| `core/engine` | Scheduler and player, rules, protocol, pairing, library |
| `core/device` | The phone's side of the connection |
| `desktop` | The agent, the `glyphkit` command, the MCP server, integrations |
| `desktopApp`, `androidApp` | The two apps. `ui` holds the screens they share |
| `gradlePlugin` | Reports builds. Plain Java without dependencies |

## Rules

- New events, metrics and errors go in their registries, never as loose strings.
- Never say something lit up. Nothing's SDK hides its errors; only a person can confirm light.
- Safety limits are enforced on the phone. Don't add a message that changes them.
- Don't subtract times from different devices.
- `core/*` runs on Android as well: Java 17 bytecode, no desktop-only classes.
- Integrations read named fields only. Never store or log a whole hook event.
- Change another tool's settings only through `Setup`: it shows the steps, asks and keeps a copy.
- Hooks, the OpenCode plugin and the Gradle plugin must never fail, slow or print into the tool they run in.
- `ui/src` is compiled into both apps: nothing Android-only or desktop-only in it.
- Don't commit `androidApp/libs/*.aar`; it has no licence.

## Connection and pairing

- The network port serves `/device` only. Commands, tools and pairing stay on `127.0.0.1`.
- Never send or log the pairing code, the pairing secret or the token in `~/.glyphkit`.
- New optional message fields are fine. Raise `PROTOCOL_VERSION` only when an older app could misread a message.

## Trying things

Use a temporary folder and another port, so the person's agent, phone and records stay out of it:

```
export GLYPHKIT_HOME=$(mktemp -d) GLYPHKIT_PORT=47700 GLYPHKIT_NO_ADB=1
G=desktop/build/install/glyphkit/bin/glyphkit
$G start                                         # and $G quit when done
$G simulate &                                    # a phone without the phone
$G play midnight-comet
```

- An agent may already be running from `desktop/build/install/glyphkit`. Check with `glyphkit status`, and ask before stopping it or installing over it.
- Don't move or delete that folder. `~/.gradle/init.d/glyphkit.init.gradle` may load its plugin from there, and then every Gradle build on the computer fails.

## Before you finish

- Run the tests, and `lintDebug` if you changed the Android app.
- Update the page in `docs/` that describes what you changed.
- Put what is done and what is still untested in `PROGRESS.md`. Keep apart what ran on the simulator, on the emulator and on a real phone.
