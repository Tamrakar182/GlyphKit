# Analytics

The Analytics screen is in the phone app and in the desktop window (`./gradlew :desktopApp:run`). Both show the same numbers, made on the computer from the records of both devices. Without the computer, the phone shows only its own.

| Section | Shows |
|---|---|
| Overview | Events, success rate, open sessions, lights, connection |
| Development | When you work, build times and failures, agents' turns and how many ran at once, waiting for approval |
| Lights | Patterns played, time with light, which lights, brightness, what was held back |
| Health | Answer time, lost messages, light sessions, memory, crashes, failures |
| Agent tools | Calls, failures, agents, animations and rules made by agents |

Point at or tap a chart to read a value and open its trace. Every chart can be shown as a table.

## How to read the numbers

- **Success rate** counts builds and agent turns that finished or failed. Cancelled and interrupted ones aren't counted.
- **Time with light** is time with a frame that wasn't dark. It isn't proof that light was seen.
- **Waited for approval** runs from the request to the end of the tool. Claude Code reports how long the tool itself took, and that is taken off. Codex doesn't, so its waits look longer than they were.
- **A dash** means nothing was counted. It is never shown as 0% or 100%.
- **Percentiles** are within about 10%.
- **How far back:** totals are kept for 90 days. Charts of single builds and turns use events, which are kept for 7.

The events are in [EVENT_REGISTRY.md](EVENT_REGISTRY.md). To add one, put it in `EventType` with the properties it may carry, then run `./gradlew :desktop:test -PupdateDocs`.
