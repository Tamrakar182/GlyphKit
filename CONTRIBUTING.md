# Contributing

Bug reports, patterns, new tools and support for more phones are all welcome. For something big, open an issue first.

## Get it running

You need JDK 21. The phone app also needs the Android SDK.

```
./gradlew test                       # every test (the phone app's part needs scripts/fetch-glyph-sdk.sh first)
./gradlew :desktop:installDist       # desktop/build/install/glyphkit/bin/glyphkit
scripts/install-phone.sh             # build the phone app and install it
./gradlew :desktopApp:run            # the analytics and inspector window
```

You don't need a phone. Use the same temporary folder in two terminals, and your own data stays out of it:

```
export GLYPHKIT_HOME=/tmp/glyphkit-try GLYPHKIT_PORT=47700 GLYPHKIT_NO_ADB=1
glyphkit daemon                      # in the first
glyphkit simulate                    # in the second: a phone without the phone
```

[Architecture](docs/ARCHITECTURE.md) explains how the parts fit together, [PROGRESS.md](PROGRESS.md) what is still untested, and [CLAUDE.md](CLAUDE.md) holds the rules for changing the code. They apply to people too.

After changing events, errors, effects or MCP tools, run `./gradlew :desktop:test -PupdateDocs` to update their lists in `docs`.

If you add a library to the phone app, add its licence to `licenses/app.txt`. The build stops until you do.

## Adding a tool

1. Teach `Integrations` to read its events. Read named fields only, never keep a prompt, command or file.
2. Add it to `Tool` and `Setup`, with a way to remove it again.
3. Add tests to `IntegrationsTest` and `SetupTest`, and a row to `docs/INTEGRATIONS.md`.

## Releasing

1. Set the new version in `build.gradle.kts` and in `Daemon.kt`, and describe it in `CHANGELOG.md`.
2. Run the tests on a Mac as well, which CI only does when asked: `gh workflow run ci.yml`.
3. If the formula, `scripts/release.sh` or the start scripts changed, try the installation on a Mac runner: `gh workflow run homebrew.yml`.
4. Once that is on `main` and CI is green: `git tag v0.2.0 && git push origin v0.2.0`.

The release workflow tests, builds, signs the phone app, makes the GitHub release and updates the Homebrew tap. The Mac window is built only when asked, before or after a release:

```
gh workflow run mac-app.yml                 # a DMG of main, to download from the run
gh workflow run mac-app.yml --ref v0.2.0    # also adds it to that release
```

The DMG isn't signed by Apple, which needs a paid developer account. It is for the processor of the runner, Apple silicon.

Releasing needs three things once:

- A public repository named `homebrew-tap` with at least one commit: `gh repo create homebrew-tap --public --add-readme`
- A secret `TAP_TOKEN` in this repository: a fine-grained token that may write the contents of `homebrew-tap` and nothing else.
- A signing key. Android only installs an update signed with the same key, so **keep a backup of it and its password somewhere else**. `gh` asks for each value, which keeps it out of the shell history:

```
keytool -genkeypair -v -keystore ~/glyphkit-release.jks -alias glyphkit -keyalg RSA -keysize 4096 -validity 10000
base64 -i ~/glyphkit-release.jks | gh secret set GLYPHKIT_KEYSTORE_BASE64
gh secret set GLYPHKIT_KEYSTORE_PASSWORD
gh secret set GLYPHKIT_KEY_ALIAS      # glyphkit
gh secret set GLYPHKIT_KEY_PASSWORD   # the same as the keystore password, unless you chose another
```

To sign on your own computer, put `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in `keystore.properties`, which Git ignores, and build with `./gradlew --no-configuration-cache :androidApp:assembleRelease`.

Once the release has its DMG, `scripts/cask.sh` writes the Mac window's cask into `build/homebrew/Casks`. Copy it into `Casks/` of the tap and push. It holds the DMG's checksum, so do it again if the DMG is ever replaced.

`scripts/release.sh` builds the Homebrew files into `build/release` without publishing anything.
