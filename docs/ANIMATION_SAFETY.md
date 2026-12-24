# Animation safety

The phone checks every pattern before it plays, whoever sent it.

| Limit | Value |
|---|---|
| Flashes per second, for a whole zone | 3, or 1 with "Less flashing" |
| Flashes per second, for a single light | 5 |
| Brightness | The slider in the app |
| Continuous play | 15 minutes |
| Updates per second | 60 |
| Tracks, nesting, keyframes, parameters | 64, 4, 64, 8 |
| Size | 64 KB |

- Patterns with parameters are checked at their defaults and at their extremes.
- **Stop:** `glyphkit stop`, the button in the app, or the one in its notification. The lights are off within a frame.
- **Quiet hours** hold back everything except what you start on the phone itself, and stop what is already playing.
- Only the app can change these settings. The protocol has no message for it.

These limits are cautious choices, not a medical guarantee for people with photosensitive epilepsy.
