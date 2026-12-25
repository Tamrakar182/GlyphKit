# The Homebrew cask for the Mac window. scripts/cask.sh fills in the version and the checksum.
cask "glyphkit-app" do
  version "@VERSION@"
  sha256 "@SHA256@"

  url "https://github.com/Tamrakar182/GlyphKit/releases/download/v#{version}/glyphkit-#{version}-mac-arm64.dmg"
  name "GlyphKit"
  desc "Analytics and inspector window for GlyphKit"
  homepage "https://github.com/Tamrakar182/GlyphKit"

  depends_on arch: :arm64
  # The desktop agent, which the window shows.
  depends_on formula: "tamrakar182/tap/glyphkit"
  depends_on :macos

  app "GlyphKit.app"

  uninstall quit: "com.glyphkit.window"

  caveats <<~EOS
    Apple hasn't checked this app, so macOS blocks it the first time. Allow it under
      System Settings > Privacy & Security > Open Anyway
  EOS
end
