# GlyphKit

Shows what development tools are doing on the lights of a Nothing Phone (2a). Read `PROGRESS.md` for where things stand and `docs/ARCHITECTURE.md` for how it fits together.

## Commands

```
scripts/fetch-glyph-sdk.sh                       # once: Nothing's SDK, which isn't in the repository
./gradlew test                                   # every test
scripts/install-phone.sh                         # build and install the phone app
scripts/release.sh                               # the Homebrew archive and formula, in build/release
./gradlew :desktop:installDist                   # desktop/build/install/glyphkit/bin/glyphkit
./gradlew :androidApp:assembleDebug
./gradlew :desktopApp:run                        # analytics and inspector window
./gradlew :desktop:test -PupdateDocs             # after changing EventType, ErrorCode, Effect or an MCP tool
```

Try things without touching real data: set `GLYPHKIT_HOME` to a temporary folder, run `glyphkit start` (and `quit`), and `glyphkit simulate` in place of a phone.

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
