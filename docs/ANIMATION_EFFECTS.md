# Animation effects

The effects a GlyphScript track can use. How to use them is in [GLYPHSCRIPT.md](GLYPHSCRIPT.md).

This page is generated from the code.

| Effect | What it looks like | Moves along the channels | Extra settings |
|---|---|---|---|
| `PULSE` | A quick rise and a slow fall. |  |  |
| `DOUBLE_PULSE` | Two quick pulses, then a rest. |  |  |
| `BREATHE` | A smooth swell and fade, like breathing. |  |  |
| `HEARTBEAT` | A strong beat, a softer one, then a rest. |  |  |
| `WAVE` | One soft crest travelling along the channels and wrapping round. | yes | `width` |
| `SINE_WAVE` | A repeating wave across all the channels, moving along them. | yes | `count` |
| `SWEEP` | A soft-edged band passing from one end to the other. | yes | `width` |
| `REVERSE_SWEEP` | SWEEP from the far end. | yes | `width` |
| `COMET` | A bright head with a fading tail that leaves at the end. | yes | `tailLength` |
| `METEOR` | A comet that speeds up and sheds sparks. | yes | `tailLength`, `seed` |
| `CHASE` | Evenly spaced heads running round and round. | yes | `count`, `tailLength` |
| `SPARKLE` | Random twinkles, the same ones every time for the same seed. | yes | `density`, `seed` |
| `RAIN` | Drops that land at random places and spread a little. | yes | `count`, `seed` |
| `BOUNCE` | A dot that drops to the far end and bounces to rest. | yes | `width` |
| `RIPPLE` | A ring moving out from the middle. | yes | `width` |
| `CASCADE` | Channels switch on one after another, then off the same way. | yes |  |
| `PROGRESS` | Fills the channels up to `progress`, or over time. | yes | `progress` |
| `PENDULUM` | A glow swinging from end to end, slowing at the turns. | yes | `width` |
| `ALTERNATING` | Odd and even channels taking turns. | yes |  |
| `FADE` | Fades out. With direction REVERSE it fades in. |  |  |
| `HOLD` | Steady light. |  |  |
| `COUNTDOWN` | Starts full and empties. | yes |  |
| `SCANNER` | A light running back and forth with a tail behind it. | yes | `tailLength` |
| `KEYFRAMES` | Follows the brightness in `keyframes`. |  | `keyframes` |
