# Tracing

Each action gets a trace ID that travels with it, in the W3C `traceparent` form.

```
$ glyphkit play all-done
$ glyphkit trace last
desktop      35.6 ms  Play requested
desktop       0.1 ms    Device resolved
desktop      17.9 ms    Transport message sent
phone        10.5 ms      Message received
phone        10.0 ms        Animation scheduled
phone      1804.2 ms        Animation played
phone         0.1 ms          Glyph session opened
phone         0.0 ms          First frame submitted
```

Events start with `Event received`, followed by `Automation rule evaluated` and `Pattern selected`.

The inspector draws the same steps as bars. Heartbeats between the devices leave no trace; their answer times are under Health.

## Reading times

- Each duration comes from the monotonic clock of the device named on its line.
- Phone and computer clocks differ, so start times from the two are never subtracted. For the delay between them, use the round trip that `Transport message sent` measures.

## Stages

`ACCEPTED`, `DELIVERED`, `SCHEDULED`, `FRAME_SUBMITTED`, `SDK_SUCCEEDED`, `ILLUMINATION_CONFIRMED`. Each is reported only once it has happened. See [OBSERVABILITY.md](OBSERVABILITY.md) for what the last two mean.
