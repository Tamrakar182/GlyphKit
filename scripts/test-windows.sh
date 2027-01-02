#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
version=$(sed -n 's/^versionName=//p' gradle.properties | tr -d '\r')
fail() { echo "$1" >&2; exit 1; }
check() {
  local app=$1 agent=$1/app/resources/agent/bin home output
  echo "Testing $app"
  home=$(mktemp -d)
  export GLYPHKIT_PORT=47700 GLYPHKIT_NO_ADB=1
  GLYPHKIT_HOME=$(cygpath -w "$home"); export GLYPHKIT_HOME
  [[ $("$agent/glyphkit.exe" version | tr -d '\r') == "glyphkit $version" ]] || fail "glyphkit.exe doesn't say its version."
  "$agent/glyphkit.exe" start || { cat "$home/daemon.log" >&2; fail "The desktop agent didn't start."; }
  "$agent/glyphkit.exe" status
  "$agent/glyphkit.exe" network wifi
  "$agent/glyphkit.exe" network off

  send() { echo "{\"session_id\":\"test\",\"hook_event_name\":\"$2\",\"turn_id\":\"1\",\"cwd\":\"C:/\"}" | "$agent/glyphkit-hook.exe" "$1"; }
  output=$(send claude-code UserPromptSubmit)
  [[ -z $output ]] || fail "The hook printed: $output"
  "$agent/glyphkit.exe" sessions | grep -q 'claude-code *working' || fail "The hook didn't reach the desktop agent."
  send claude-code Stop
  output=$(echo '{"hookEventName":"PreInvocation","conversationId":"c","rootConversationId":"c"}' | "$agent/glyphkit-hook.exe" antigravity | tr -d '\r')
  [[ $output == '{}' ]] || fail "Antigravity got $output"

  output=$(echo '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}' | timeout 60 "$agent/glyphkit.exe" mcp)
  grep -q serverInfo <<< "$output" || fail "The MCP server didn't answer: $output"

  "$app/GlyphKit.exe" &
  local window=$!
  sleep 15
  kill -0 "$window" 2>/dev/null || fail "The window closed by itself."
  [[ -f $home/window.lock ]] || fail "The window didn't start."
  kill "$window"
  "$agent/glyphkit.exe" quit
  unset GLYPHKIT_PORT GLYPHKIT_NO_ADB GLYPHKIT_HOME
  echo "$app works."
}

portable=$(mktemp -d)
"$(cygpath -u "$SYSTEMROOT")/System32/tar.exe" -xf build/windows/*.zip -C "$(cygpath -w "$portable")"
check "$portable/GlyphKit"

msi=$(cygpath -w build/windows/*.msi)
MSYS2_ARG_CONV_EXCL='*' msiexec /i "$msi" /qn /norestart
installed=$(cygpath -u "$LOCALAPPDATA")/GlyphKit
check "$installed"

agent=$installed/app/resources/agent/bin
"$agent/glyphkit.exe" start
MSYS2_ARG_CONV_EXCL='*' reg query 'HKCU\Software\Microsoft\Windows\CurrentVersion\Run' /v GlyphKit | grep -qF '\GlyphKit\app\resources\agent\bin\glyphkit-agent.exe"' || fail "The desktop agent isn't started at login."
"$agent/glyphkit.exe" quit
echo "Everything works."
