# GlyphKit

GlyphKit shows what your development tools are doing on the lights of a Nothing Phone (2a). Put the
phone face down on your desk, and its lights tell you when Claude Code or Codex is working, when it
needs you, and whether your build passed.

| What happens                                 | What the lights do                                     |
|----------------------------------------------|--------------------------------------------------------|
| An agent is working                          | A comet runs along the arc, faster with more subagents |
| An agent needs approval or an answer         | A heartbeat                                            |
| An agent finishes, after at least 10 seconds | The arc fills, then everything glows once              |
| A build succeeds, after at least 10 seconds  | A sweep and a soft landing                             |
| A build or test fails                        | Two firm pulses                                        |

You can change all of this, make your own patterns, or ask an agent to make them for you.

## What you need

- A Nothing Phone (2a) with Android 14 or later. On other phones the app only shows a picture of the
  lights.
- A computer to run the desktop agent. It has been used on a Mac; Linux and Windows are untested.
- JDK 21 and the Android SDK, to build it. Gradle downloads the newer JDK it runs on by itself.
  There is no ready-made download yet.
- A USB cable for the first connection. After that, Wi-Fi or Tailscale will do.

## Install

```
scripts/fetch-glyph-sdk.sh                  # once: Nothing's SDK, which isn't in this repository
./gradlew :desktop:installDist              # the glyphkit command and desktop agent
./gradlew :androidApp:assembleDebug         # the phone app
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

The command is now at `desktop/build/install/glyphkit/bin/glyphkit`. Add that folder to your `PATH`;
the rest of this page just says `glyphkit`.

## Connect the phone

1. Start the desktop agent and keep it running: `glyphkit daemon`
2. Turn on USB debugging on the phone and plug it in.
3. Run `glyphkit pair` in another terminal, open GlyphKit on the phone and type the code.
4. Try it: `glyphkit play midnight-comet`

If the app connects but the lights stay dark, open **Test the lights** in the app.

### Without the cable

```
glyphkit network wifi          # or: tailscale, both, off
```

Do this while the phone is connected, so it learns the way back. For Wi-Fi, tap **Allow Wi-Fi
connection** in the app if it asks. You can then unplug the phone and turn USB debugging off.

The connection is encrypted, and the phone accepts only the computer it was paired with. It is off
until you turn it on.

## Connect your tools

GlyphKit never edits another tool's settings. These commands print what to add:

```
glyphkit setup claude-code
glyphkit setup codex
glyphkit setup gradle          # Android Studio's builds too
```

Anything else can report with a command, for example at the end of a script:

```
glyphkit event BUILD_SUCCEEDED --seconds 30 --source make
```

More in [Connecting your tools](docs/INTEGRATIONS.md).

## Choose what plays when

Use **Choose what plays when** in the app, or the command line:

```
glyphkit rules                                       # what plays when
glyphkit rule agent-done off
glyphkit rule build-success --min 30 --play knight-scanner
glyphkit rules restore                               # the built-in rules, as they were
```

To get new patterns, ask a connected agent: "Make three calm comets for my phone." They appear in
the app under **Patterns**, where you can try, adjust and keep them.
See [Animations made by agents](docs/AGENT_ANIMATIONS.md).

## When the lights don't react

| Command                      | What it tells you                                          |
|------------------------------|------------------------------------------------------------|
| `glyphkit status`            | What is connected and what is playing                      |
| `glyphkit why`               | Which rules matched the last events, and why others didn't |
| `glyphkit trace last`        | Every step of the last event, on both devices              |
| `glyphkit events --failures` | What went wrong lately                                     |

Quiet hours, "Use the lights" and the brightness limit are set in the phone app and always win.
`glyphkit help` lists every command.

## Safety and privacy

- Limits on flashing, brightness and playing time are enforced on the phone, and no message from the
  computer can change them. See [Animation safety](docs/ANIMATION_SAFETY.md).
- Records stay on your computer and your phone. Prompts, commands and code are never stored.
  See [Privacy](docs/PRIVACY.md).

## Develop

```
./gradlew test                              # every test
./gradlew :desktopApp:run                   # the analytics and inspector window
./gradlew :desktop:test -PupdateDocs        # after changing events, errors, effects or MCP tools
```

To try things without a phone or your real data, use the same temporary folder in two terminals:

```
export GLYPHKIT_HOME=/tmp/glyphkit-try GLYPHKIT_PORT=47700 GLYPHKIT_NO_ADB=1
glyphkit daemon                             # in the first
glyphkit simulate                           # in the second: a phone without the phone
```

[Architecture](docs/ARCHITECTURE.md) explains how the parts fit together, [PROGRESS.md](PROGRESS.md)
what is done and what is still untested. The animation format is
in [GLYPHSCRIPT.md](docs/GLYPHSCRIPT.md), and [CLAUDE.md](CLAUDE.md) holds the rules for changing
the code.

## Licences

No licence has been chosen for GlyphKit yet. Nothing's Glyph SDK has no stated licence, so it is
downloaded and not included. The Google Sans Flex font is under
the [SIL Open Font License](licenses/GoogleSansFlex-OFL.txt).

GlyphKit isn't made or endorsed by Nothing.
