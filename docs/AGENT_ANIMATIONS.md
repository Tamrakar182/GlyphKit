# Animations made by agents

Connect the agent once (`glyphkit setup claude-code` or `codex`), then ask:

> Create three Knight Rider-style animations for my Nothing Phone (2a), with different speeds and fading tails.

1. The agent reads the format, effects and lights: `glyph_get_animation_schema`, `glyph_get_effect_catalog`, `glyph_get_device_geometry`.
2. It writes scripts, checks them with `glyph_validate_pattern`, and looks at them with `glyph_render_contact_sheet`. That returns a real picture from the evaluator that also drives the lights.
3. `glyph_preview_variations` puts up to six next to each other in the phone app, under Patterns.
4. You compare them there, try them on the lights, change brightness and speed, keep or reject them, or ask for a change such as "Longer trail".
5. The agent reads your answer with `glyph_get_preview_feedback` and answers with `glyph_refine_pattern`. Earlier versions stay, up to ten, and can be restored.
6. You choose when it plays, in the app. For an agent to do that itself, allow it: `glyphkit mcp allow claude-code ASSIGN`.

Nothing is pushed to the agent. It sees your choice the next time you talk to it.

## Permissions

| Permission | Allows | By default |
|---|---|---|
| `DESIGN` | Read about the lights, make, check, draw, suggest and save patterns | yes |
| `PREVIEW` | Play on the phone, within its limits | yes |
| `DIAGNOSTICS` | Read redacted logs, traces and measurements | yes |
| `ASSIGN` | Decide which pattern answers an event | no |

`glyphkit mcp clients` shows them. An agent names itself, so this guards against surprises, not against hostile programs. No permission lets anyone change the phone's safety limits; see [ANIMATION_SAFETY.md](ANIMATION_SAFETY.md).

The scripts are described in [GLYPHSCRIPT.md](GLYPHSCRIPT.md), every tool in [MCP_TOOLS.md](MCP_TOOLS.md).
