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

**Get it for:** [Nothing Phone](#install-the-phone-app) · [macOS](#macos) · [Windows](#windows) · [Linux](#linux) · [Mac window](#3-the-mac-window-optional)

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

You need two things: the app on your phone, and the desktop agent on your computer. Use a USB cable for the first connection.

<a name="install-the-phone-app"></a>
### 1. The phone app

For the **Nothing Phone (2a)** with Android 14 or later. On other phones, the app only shows a picture of the lights.

[![Download the APK](https://img.shields.io/badge/Download-APK-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/Tamrakar182/GlyphKit/releases/latest)
[![Get it on Obtainium](https://img.shields.io/badge/Obtainium-Get%20updates-d71921?style=for-the-badge&logo=obtainium&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Tamrakar182/GlyphKit/)

- **APK:** download `glyphkit-<version>.apk` from the [latest release](https://github.com/Tamrakar182/GlyphKit/releases/latest) and open it on the phone.
- **Obtainium:** installs GlyphKit from GitHub and tells you about updates. Install [Obtainium](https://github.com/ImranR98/Obtainium) first, then tap the button on your phone.

<details>
<summary>Build it yourself</summary>

That takes JDK 21 and the Android SDK. Turn on USB debugging, plug the phone in, and run:

```sh
git clone https://github.com/Tamrakar182/GlyphKit.git && cd GlyphKit
scripts/install-phone.sh
```

Your own build has another signature than the released app, so uninstall one before you install the other.

</details>

### 2. The desktop agent

#### macOS

[![Install with Homebrew](https://img.shields.io/badge/Homebrew-glyphkit-FBB040?style=for-the-badge&logo=homebrew&logoColor=white)](https://github.com/Tamrakar182/homebrew-tap)

```sh
brew install tamrakar182/tap/glyphkit
glyphkit setup
```

`glyphkit setup` starts the desktop agent, pairs the phone, connects the tools it finds and plays a first pattern. It shows every change to a tool's settings, asks first and keeps a copy. Run it again at any time: it only asks about what is left.

#### Windows

[![Download the .msi](https://img.shields.io/badge/Download-.msi-0078D4?style=for-the-badge)](https://github.com/Tamrakar182/GlyphKit/releases/latest)
[![Download the portable .zip](https://img.shields.io/badge/Download-Portable%20.zip-555555?style=for-the-badge)](https://github.com/Tamrakar182/GlyphKit/releases/latest)

For 64-bit Windows 10 and 11. The desktop agent, the `glyphkit` command and a window with analytics and the inspector come together, and you don't need Java. Choose one:

- **Installer:** download `glyphkit-<version>-windows-x64.msi` from the [latest release](https://github.com/Tamrakar182/GlyphKit/releases/latest) and open it. It doesn't need administrator rights.
- **Portable:** download `glyphkit-<version>-windows-x64.zip`, unpack it where it can stay, and open `GlyphKit.exe`.
- **[Scoop](https://scoop.sh):** this also puts `glyphkit` on your `PATH`, and `scoop update glyphkit` updates it.

  ```powershell
  scoop install https://github.com/Tamrakar182/GlyphKit/releases/latest/download/glyphkit.json
  ```

The first time you open GlyphKit, it starts the desktop agent and opens `glyphkit setup` in a terminal. To run it again, choose **Set up in a terminal** from the GlyphKit icon in the taskbar's notification area. Closing the window leaves GlyphKit there, and the desktop agent starts when you log in.

USB needs `adb`. If you don't have Android Studio, run `winget install Google.PlatformTools`.

The app isn't signed, so Windows may say it protected your PC: choose **More info > Run anyway**.

With the installer or the portable version, `glyphkit` isn't on your `PATH`. The setup terminal has it, or add the folder `app\resources\agent\bin` inside GlyphKit's folder yourself. The installer's folder is `%LOCALAPPDATA%\GlyphKit`.

#### Linux

[![Download the .tar.gz](https://img.shields.io/badge/Download-.tar.gz-555555?style=for-the-badge&logo=linux&logoColor=white)](https://github.com/Tamrakar182/GlyphKit/releases/latest)

Should work, but is untested. You need Java 21. Download `glyphkit-<version>.tar.gz` from the [latest release](https://github.com/Tamrakar182/GlyphKit/releases/latest), then:

```sh
tar -xzf glyphkit-<version>.tar.gz
glyphkit-<version>/bin/glyphkit setup
```

Keep the folder where it is, because your tools are connected to it, and add its `bin` folder to your `PATH`. This also works on a Mac without Homebrew.

<details>
<summary>Build it yourself</summary>

With JDK 21, in a copy of this repository:

```sh
./gradlew :desktop:installDist
```

The command is then at `desktop/build/install/glyphkit/bin/glyphkit`. Add that folder to your `PATH`.

</details>

### 3. The Mac window (optional)

Shows analytics and the inspector on the computer too. For Macs with Apple silicon.

[![Install with Homebrew](https://img.shields.io/badge/Homebrew-glyphkit--app-FBB040?style=for-the-badge&logo=homebrew&logoColor=white)](https://github.com/Tamrakar182/homebrew-tap)
[![Download the .dmg](https://img.shields.io/badge/Download-.dmg-000000?style=for-the-badge&logo=apple&logoColor=white)](https://github.com/Tamrakar182/GlyphKit/releases/latest)

```sh
brew install --cask tamrakar182/tap/glyphkit-app
```

Or take the `.dmg` from the [latest release](https://github.com/Tamrakar182/GlyphKit/releases/latest). It needs the desktop agent from step 2. Closing the window leaves GlyphKit in the menu bar, which shows whether the phone is connected.

Apple hasn't checked it, so the first time, macOS blocks it: allow it under **System Settings > Privacy & Security > Open Anyway**.

### 4. Connect your tools

`glyphkit setup` offers to connect the tools it finds. To connect one by itself, or disconnect it with `--remove`:

| Tool | Command |
|---|---|
| Claude Code | `glyphkit setup claude-code` |
| Codex | `glyphkit setup codex` |
| OpenCode | `glyphkit setup opencode` |
| Antigravity | `glyphkit setup antigravity` |
| Gradle and Android Studio | `glyphkit setup gradle` |
| Anything else | `glyphkit event BUILD_SUCCEEDED --seconds 30 --source make` |

[Connecting your tools](docs/INTEGRATIONS.md) has the details.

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
| `glyphkit start`, `glyphkit quit` | Starts and stops the desktop agent. With Homebrew and on Windows it starts at login |

`glyphkit help` lists the rest. If the app connects but the lights stay dark, open **Test the lights** in the app.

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
