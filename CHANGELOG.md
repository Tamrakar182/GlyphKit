# Changelog

## Unreleased

- GlyphKit for Windows: the desktop agent, the `glyphkit` command and the window in one installer, also as a portable `.zip` and for Scoop.

## 0.2.1

- Double-clicking the title bar of the Mac window restores its size too, not only expands it.

## 0.2.0

- The Mac window has GlyphKit's own icon, and a dark title bar.
- It stays in the menu bar when closed, and shows there whether the phone is connected.
- The app IDs, packages and Gradle plugin ID now start with `np.com.manjultamrakar.glyphkit`. Android installs the phone app as a new one: remove the old one and pair again. An existing Gradle connection keeps working.

## 0.1.0

The first version.

- Shows on the lights of a Nothing Phone (2a) when an agent works, needs you or finishes, and how builds and tests went.
- Connects Claude Code, Codex, OpenCode, Antigravity and Gradle, including Android Studio. Anything else can use `glyphkit event`.
- A phone app with rules, 14 patterns, an editor, analytics and an inspector, and the last two in a desktop window as well.
- An MCP server, so agents can make animations and explain what the lights did.
- An encrypted connection over USB, Wi-Fi or Tailscale.
- `glyphkit setup`, `glyphkit doctor` and a Homebrew formula.
