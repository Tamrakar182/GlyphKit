# The Homebrew formula. scripts/release.sh fills in the version and the checksum.
class Glyphkit < Formula
  desc "Shows what your development tools are doing on a Nothing Phone's lights"
  homepage "https://github.com/Tamrakar182/GlyphKit"
  url "@URL@"
  sha256 "@SHA256@"
  license "MIT"

  depends_on "openjdk@21"

  def install
    (libexec/"bin").install "bin/glyphkit"
    libexec.install "lib"
    bin.install "bin/glyphkit-hook"
    prefix.install "integrations"
    # Other tools' settings point at GLYPHKIT_INSTALL, so it must not contain the version.
    (bin/"glyphkit").write_env_script libexec/"bin/glyphkit",
                                      JAVA_HOME:        Language::Java.java_home("21"),
                                      GLYPHKIT_INSTALL: opt_prefix
    generate_completions_from_executable(bin/"glyphkit", "completions")
  end

  service do
    run [opt_bin/"glyphkit", "daemon"]
    # glyphkit quit ends it without an error, and then it stays off.
    keep_alive successful_exit: false
    environment_variables PATH: std_service_path_env
    log_path var/"log/glyphkit.log"
    error_log_path var/"log/glyphkit.log"
  end

  def caveats
    <<~EOS
      Set everything up, step by step:
        glyphkit setup
    EOS
  end

  test do
    assert_match version.to_s, shell_output("#{bin}/glyphkit version")
    assert_equal "", pipe_output("#{bin}/glyphkit-hook codex", "{}", 0)
  end
end
