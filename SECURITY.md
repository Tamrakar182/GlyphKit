# Security

Please [report problems privately](https://github.com/Tamrakar182/GlyphKit/security/advisories/new), not in a public issue. Only the newest version gets fixes.

Worth a report, for example:

- Another device or program can control the lights or read what GlyphKit recorded, without having been paired or being the same user on the computer.
- Prompts, commands, code or keys end up in GlyphKit's records or in a diagnostics file.
- A message from the computer gets around the limits on flashing and brightness.

Known, and not a flaw: agents name themselves when they connect over MCP, so permissions prevent surprises, not attacks by programs you run yourself.

[Privacy](docs/PRIVACY.md) says what is stored, [Architecture](docs/ARCHITECTURE.md) how the connection is protected.
