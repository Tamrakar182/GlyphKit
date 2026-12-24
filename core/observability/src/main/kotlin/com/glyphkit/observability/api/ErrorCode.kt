package com.glyphkit.observability.api

/** Every failure GlyphKit reports. [hint] is what a person or an agent should try next. */
enum class ErrorCode(val area: String, val hint: String) {
    SDK_UNSUPPORTED_DEVICE("hardware", "This phone has no Glyph layout GlyphKit knows. Use the simulator."),
    SDK_DISCONNECTED("hardware", "Nothing's Glyph service stopped. GlyphKit reconnects by itself; reopen the app if it doesn't."),
    SDK_REGISTRATION_REFUSED("hardware", "The Glyph service refused the app. Turn on Glyph debug mode over adb; it expires after 48 hours."),
    SDK_SESSION_FAILED("hardware", "Another app may hold the Glyph lights. Close it and try again."),
    SDK_FRAME_REJECTED("hardware", "The Glyph service rejected a frame. Check the hardware tab for its last answer."),
    SDK_BACKGROUND_RESTRICTED("hardware", "Nothing only allows foreground apps to use the lights. Bring GlyphKit to the front."),
    TRANSPORT_NO_DEVICE("transport", "No phone is connected. Open the app, then check its Wi-Fi or Tailscale, or plug it in and run `glyphkit connect`."),
    TRANSPORT_LOST("transport", "The link to the phone dropped. It comes back by itself over Wi-Fi or Tailscale; with a cable, check it and run `glyphkit connect`."),
    TRANSPORT_ACK_TIMEOUT("transport", "The phone didn't confirm in time. It may be asleep or the app may be closed."),
    TRANSPORT_AUTH_FAILED("transport", "The phone's pairing isn't valid. Pair it again with `glyphkit pair`."),
    PROTOCOL_VERSION_MISMATCH("transport", "The phone app and the desktop agent speak different versions. Update both."),
    PROTOCOL_MALFORMED("transport", "A message couldn't be read. Update both sides if it keeps happening."),
    PATTERN_INVALID("animation", "Validate the pattern and fix the problems it lists."),
    PATTERN_UNSAFE("animation", "The pattern exceeds a safety limit. Slow it down, dim it or shorten it."),
    PATTERN_NOT_FOUND("animation", "List the saved patterns and use one of their ids."),
    RULE_INVALID("rules", "Check the rule's event, pattern and conditions."),
    MCP_PERMISSION_DENIED("mcp", "Give this client the missing permission with `glyphkit mcp allow`."),
    MCP_INVALID_ARGUMENTS("mcp", "Check the arguments against the tool's schema."),
    MCP_UNKNOWN_TOOL("mcp", "List the available tools."),
    DAEMON_UNREACHABLE("desktop", "Start the desktop agent with `glyphkit daemon`."),
    STORAGE_FAILED("storage", "Check free disk space and the permissions of the GlyphKit data folder."),
    UNCAUGHT_EXCEPTION("crash", "Export a diagnostic bundle and look at the newest crash report."),
    BUILD_FAILED("build", "Open the build output in Gradle or Android Studio."),
    INTERNAL("internal", "Look at the related trace and logs."),
}
