<div align="center">

<img src="docs/images/icon.png" width="112" alt="">

# GlyphKit

**Your coding agents and builds, on the lights of a Nothing Phone.**

Put the phone face down on your desk. Its lights tell you when an agent is working,<br>
when it needs you, and whether your build passed.

[![CI](https://github.com/Tamrakar182/GlyphKit/actions/workflows/ci.yml/badge.svg)](https://github.com/Tamrakar182/GlyphKit/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/Tamrakar182/GlyphKit?color=d71921)](https://github.com/Tamrakar182/GlyphKit/releases)
[![Licence: MIT](https://img.shields.io/badge/licence-MIT-lightgrey)](LICENSE)

<img src="docs/images/lights.gif" width="800" alt="Five phones seen from the back, each playing one light pattern: working, needs you, finished, build passed and build failed">

</div>

Works with **Claude Code**, **Codex**, **OpenCode**, **Antigravity**, **Gradle** and **Android Studio**, and with anything that can run a command.

| What happens                                 | What the lights do                                     |
|----------------------------------------------|--------------------------------------------------------|
| An agent is working                          | A comet runs along the arc, faster with more subagents |
| An agent needs approval or an answer         | A heartbeat                                            |
| An agent finishes, after at least 10 seconds | The arc fills, then everything glows once              |
| A build succeeds, after at least 10 seconds  | A sweep and a soft landing                             |
| A build or test fails                        | Two firm pulses                                        |

You can change all of this, make your own patterns, or ask an agent to make them for you.

## Install

You need a **Nothing Phone (2a)** with Android 14 or later, a USB cable for the first connection, and a Mac. Linux should work but is untested. On other phones, the app only shows a picture of the lights.

<a name="install-the-phone-app"></a>
**1. The phone app.** Download `glyphkit-<version>.apk` from the [latest release](https://github.com/Tamrakar182/GlyphKit/releases/latest) and open it on the phone. A copy you built yourself has another signature and must be uninstalled first.

Or build it from this repository. That takes JDK 21 and the Android SDK. Turn on USB debugging, plug the phone in, and run:

```sh
git clone https://github.com/Tamrakar182/GlyphKit.git && cd GlyphKit
scripts/install-phone.sh
```

**2. The computer,** with [Homebrew](https://brew.sh):

```sh
brew install tamrakar182/tap/glyphkit
glyphkit setup
```

`glyphkit setup` starts the desktop agent, pairs the phone, connects the tools it finds and plays a first pattern. It shows every change to a tool's settings, asks first and keeps a copy. Run it again at any time: it only asks about what is left.

<details>
<summary>Without Homebrew</summary>

With JDK 21, in a copy of this repository:

```sh
./gradlew :desktop:installDist
```

The command is then at `desktop/build/install/glyphkit/bin/glyphkit`. Add that folder to your `PATH`.

</details>

**3. The Mac window,** if you want analytics and the inspector on the computer too. On Apple silicon:

```sh
brew install --cask tamrakar182/tap/glyphkit-app
```

Or take the DMG from the [latest release](https://github.com/Tamrakar182/GlyphKit/releases/latest). It needs the desktop agent from step 2. Closing the window leaves GlyphKit in the menu bar, which shows whether the phone is connected. Apple hasn't checked it, so the first time, macOS blocks it: allow it under **System Settings > Privacy & Security > Open Anyway**.

## The app

<p align="center">
  <img src="docs/images/app-home.png" width="24%" alt="Home, with a live picture of the lights and the connection to the computer">
  <img src="docs/images/app-patterns.png" width="24%" alt="The gallery of patterns">
  <img src="docs/images/app-studio.png" width="24%" alt="The studio, where a pattern is changed">
  <img src="docs/images/app-analytics.png" width="24%" alt="Analytics: events, success rate and agents at work">
</p>

Choose what plays when, set quiet hours and a brightness limit, browse 14 patterns and change them in the studio. Analytics and an inspector show what your tools did and why the lights reacted. They have a desktop window too (`./gradlew :desktopApp:run`):

<p align="center"><img src="docs/images/window.png" width="800" alt="The desktop window with build times, agent turns and when you develop"></p>

<sub>The pictures show example data.</sub>

## Use it

| Command                          | What it does                                                           |
|----------------------------------|------------------------------------------------------------------------|
| `glyphkit doctor`                | Checks everything and says how to fix what's wrong                     |
| `glyphkit status`                | What is connected and what is playing                                  |
| `glyphkit why`                   | Why the lights did or didn't react                                     |
| `glyphkit rules`                 | What plays when. Change it in the app or with `glyphkit rule`          |
| `glyphkit play midnight-comet`   | Plays a pattern. `glyphkit patterns` lists them, `glyphkit stop` ends it |
| `glyphkit network wifi`          | Lets the phone connect without the cable, encrypted. Or `tailscale`    |
| `glyphkit start`, `glyphkit quit` | Starts and stops the desktop agent. With Homebrew it starts at login   |

`glyphkit help` lists the rest. If the app connects but the lights stay dark, open **Test the lights** in the app.

**Connect one tool,** or disconnect it with `--remove`:

```sh
glyphkit setup claude-code     # or: codex, opencode, antigravity, gradle
```

**Report from a script:**

```sh
glyphkit event BUILD_SUCCEEDED --seconds 30 --source make
```

**Get new patterns:** ask a connected agent for "three calm comets for my phone". They appear in the app under **Patterns**, where you try them and keep the ones you like.

## Safe and private

- Limits on flashing, brightness and playing time are enforced on the phone. No message from the computer can change them. See [Animation safety](docs/ANIMATION_SAFETY.md).
- Everything stays on your computer and your phone. Prompts, commands and code are never stored. See [Privacy](docs/PRIVACY.md).
- The phone accepts only the computer it was paired with, and the connection is encrypted.

## Learn more

[Connecting your tools](docs/INTEGRATIONS.md) · [Animations made by agents](docs/AGENT_ANIMATIONS.md) · [The animation format](docs/GLYPHSCRIPT.md) · [MCP tools](docs/MCP_TOOLS.md) · [Architecture](docs/ARCHITECTURE.md) · [What is still untested](PROGRESS.md)

Want to help? [CONTRIBUTING.md](CONTRIBUTING.md) has all you need, and you don't need a phone for most of it.

## Licence

[MIT](LICENSE). The fonts Geist, Roboto Serif and Doto are under the SIL Open Font License, in [licenses](licenses). The app lists everything it contains under **Licences**. Nothing's Glyph SDK has no stated licence, so it is downloaded when you build and not kept in this repository. The released phone app contains it.

GlyphKit isn't made or endorsed by Nothing. "Nothing" and "Glyph" belong to their owner.
