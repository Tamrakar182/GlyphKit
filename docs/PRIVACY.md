# Privacy

- Records stay on your computer (`~/.glyphkit/observability`) and in the phone app's private storage. The phone sends its records only to the computer it is paired with. Without a cable they travel encrypted, straight between the two over your Wi-Fi or your Tailscale network.
- Nothing goes to any other service. The remote export hooks are off, and crash reports, performance data and usage each need their own consent.
- Before anything is stored, GlyphKit removes tokens, keys, passwords, e-mail addresses and paths in your home folder. Values named like prompts, commands or environment variables are dropped whole. This works by pattern, so an unusual secret in free text could get past it.
- Hooks hand the agent whole events, which include prompts and commands. These stay in memory for the moment it takes to read the event type, ids and times, and are never stored. The Gradle plugin never sends error messages, only the kind of failure and the task's name without its module.
- Agents that call GlyphKit's tools see redacted records of all your projects, not only the one they work in. `glyphkit mcp deny <agent> DIAGNOSTICS` stops that.
- Projects are named by you or by a hash, never by a path.
- To erase everything on the computer, stop the desktop agent and delete `~/.glyphkit`. On the phone, clear the app's storage.
