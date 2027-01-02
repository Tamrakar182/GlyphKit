# Progress

Last updated 2026-12-29.

## Done

**Phase 0, foundation:** observability, GlyphScript, scheduler, player, simulator, rules, protocol, hardware test screen.

**Phase 1, first light:** desktop agent, `glyphkit` command, Android app with pairing, live preview, stop and safety settings, connection over USB, traces across both devices.

Checked on an Android 17 emulator with the real agent and simulated lights: pairing, playing, rules, playing in the background, losing and regaining the connection.

**Phase 2, agents make animations:** MCP server with 37 tools, contact sheets, Agent Creations, Glyph Studio, versions, permissions.

**Phase 3, Claude Code and Codex:** hooks, sessions, projects, duplicates counted once.

**Phase 4, Gradle and Android Studio:** plugin applied through an init script, with builds, tests, installs and kinds of failure.

**Phase 5, insight:** analytics and inspector in the phone app and a desktop window, crash reports, diagnostic bundles.

**Sealed messages:** everything after the greeting is encrypted, through the cable too. Tested on the computer and the emulator, not yet on the real phone.

**Look:** both apps share one theme after Nothing's own apps (`ui/src/np/com/manjultamrakar/glyphkit/ui/Nothing.kt`), with open typefaces close to Nothing's (`licenses/`). Seen on the emulator only.

Tried with the real tools, on the emulator with simulated lights:

- Claude Code made three animations from one sentence and suggested them to the phone (workflow A).
- Codex found why the lights stayed off after a 4-second build: the rule asks for 10 (workflow B).
- Claude Code hooks and a real Gradle build of this project played patterns.

## Seen on a real Phone (2a)

2026-12-25, model A142, Android 17, Nothing debug mode **off**:

- A person saw a comet on the arc and breathing on A and B move smoothly **while another app was on screen**. A foreground service is enough; GlyphKit needn't stay open.
- `setFrameColors` accepts 60 updates a second, with no frames skipped in the app.
- With the cable out and `adb` seeing no phone, a pattern sent over Wi-Fi was seen on the lights. Android 17's local network permission was granted in the app.
- The person ran the checks under "Test the lights" and reported that the lights work. The answers to each check weren't written down here, so whether 4000 is the highest level still rests on what they saw.

**Installing:** `glyphkit setup`, `doctor`, `start` and `quit`, a Homebrew formula (`packaging/glyphkit.rb`) and `scripts/release.sh`. OpenCode 1.19.6 and 2.6.7 were tried for real, with a made-up model. The formula was installed from a local tap.

## Open

- **Releases:** 0.1.0 came out on 2026-12-25 and 0.2.0 on 2026-12-27, both with the phone app, the Homebrew archive and the DMG. For 0.1.0 the formula was copied into the tap by hand; the workflow updated it by itself for 0.2.0. 0.2.1, a fix for the title bar of the Mac window, is prepared but not released.
- **Phone app download:** the release has a signed APK. It contains Nothing's SDK, which has no stated licence, so ask Nothing whether it may be passed on.
- **Shrunk release app:** R8 is on, with Nothing's SDK left whole (`androidApp/proguard-rules.pro`). Pairing, playing and the main screens work on the emulator. On 2026-12-25 a person tried it on a real Phone (2a) and reported that it works.
- **Mac window as a DMG:** built on the owner's Mac with `scripts/publish-mac.sh`, or by hand with `mac-app.yml`. Not signed or notarised by Apple. Both releases have a DMG, and Homebrew's cask is at 0.2.0. The workflow was started once, for 0.1.0, and cancelled before it got a Mac, so it is untested. On an Apple silicon Mac the app was seen with its own icon in the menu bar, staying there when its window is closed and opening again. Choosing from its menu wasn't tried.
- **Windows:** the desktop agent, a hook program and the window are packaged together as an `.msi`, a portable `.zip` and a Scoop manifest. The `.msi` builds on Windows in CI, but the packaged app has not run there yet; the `windows` job tries it once the tests before it pass. On a Mac, only the settings written for the tools and the hook program were tested. Not tried: a real phone over USB or Wi-Fi, the real tools, the setup terminal and the tray.
- **Homebrew workflow:** `homebrew.yml` has never been started. The same installation passed on a Mac at GitHub on 2026-12-25, when it was still part of CI.
- **Antigravity** is written after its documentation and hasn't been tried in the app itself.
- **Wi-Fi and Tailscale:** `glyphkit network wifi | tailscale | both` lets a paired phone connect without a cable. Wi-Fi works on the real phone (see above). Not tried yet: Tailscale, reconnecting after the phone has slept, and battery use.
- **On the real phone:** the Patterns, Studio, Analytics and Inspector screens have only been seen on the emulator.
- **Codex hooks** haven't run live. They must be trusted with `/hooks` first. Codex's MCP connection has been tried.
- **Android Studio:** builds are told apart from the terminal, but this was not tried from the real program.
- **Rules** can be changed on the phone and with `glyphkit rule`, and **pairing** no longer sends its code or secret. Both are tested on the computer only, not yet on the real phone.
- **Agents name themselves** over MCP, so permissions guard against surprises, not hostile programs.
