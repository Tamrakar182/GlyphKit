# Event registry

Every analytics event GlyphKit can record. A property that isn't listed is dropped before anything is stored.

This page is generated from the code.

| Event | Group | Failure | Version | Properties |
|---|---|---|---|---|
| `APP_STARTED` | LIFECYCLE |  | 1 | `startupMs` |
| `APP_BACKGROUNDED` | LIFECYCLE |  | 1 |  |
| `APP_FOREGROUNDED` | LIFECYCLE |  | 1 |  |
| `APP_CRASH_RECOVERED` | LIFECYCLE | yes | 1 | `reason` |
| `DESKTOP_AGENT_STARTED` | LIFECYCLE |  | 1 |  |
| `DESKTOP_AGENT_STOPPED` | LIFECYCLE |  | 1 |  |
| `DEVICE_PAIRED` | LIFECYCLE |  | 1 | `model` |
| `DEVICE_UNPAIRED` | LIFECYCLE |  | 1 |  |
| `CONNECTION_STARTED` | CONNECTION |  | 1 | `attempt` |
| `CONNECTION_ESTABLISHED` | CONNECTION |  | 1 | `model`, `path` |
| `CONNECTION_FAILED` | CONNECTION | yes | 1 | `attempt` |
| `CONNECTION_LOST` | CONNECTION | yes | 1 | `reason` |
| `CONNECTION_RESTORED` | CONNECTION |  | 1 | `attempt`, `path` |
| `HEARTBEAT_MISSED` | CONNECTION | yes | 1 | `missed` |
| `MESSAGE_DROPPED` | CONNECTION | yes | 1 | `messageType`, `reason` |
| `MESSAGE_REJECTED` | CONNECTION | yes | 1 | `messageType`, `reason` |
| `PROTOCOL_VERSION_MISMATCH` | CONNECTION | yes | 1 | `remoteVersion` |
| `GLYPH_SDK_INITIALIZED` | GLYPH |  | 1 | `model` |
| `GLYPH_SDK_FAILED` | GLYPH | yes | 1 |  |
| `GLYPH_SESSION_OPENED` | GLYPH |  | 1 |  |
| `GLYPH_SESSION_CLOSED` | GLYPH |  | 1 |  |
| `GLYPH_SESSION_FAILED` | GLYPH | yes | 1 |  |
| `GLYPH_FRAME_SUBMISSION_FAILED` | GLYPH | yes | 1 | `failedFrames` |
| `GLYPH_HARDWARE_UNAVAILABLE` | GLYPH | yes | 1 |  |
| `GLYPH_RECONNECTION_ATTEMPTED` | GLYPH |  | 1 | `attempt` |
| `PATTERN_CREATED` | ANIMATION |  | 1 | `patternId`, `author` |
| `PATTERN_UPDATED` | ANIMATION |  | 1 | `patternId`, `author`, `revision` |
| `PATTERN_DELETED` | ANIMATION |  | 1 | `patternId` |
| `PATTERN_VALIDATED` | ANIMATION |  | 1 | `patternId` |
| `PATTERN_VALIDATION_FAILED` | ANIMATION | yes | 1 | `patternId`, `problem` |
| `PATTERN_PLAYBACK_STARTED` | ANIMATION |  | 1 | `patternId`, `output` |
| `PATTERN_PLAYBACK_COMPLETED` | ANIMATION |  | 1 | `patternId`, `output`, `activeMs`, `averageBrightness`, `frames`, `skippedFrames`, `channelUse` |
| `PATTERN_PLAYBACK_CANCELLED` | ANIMATION |  | 1 | `patternId`, `output`, `activeMs`, `reason`, `averageBrightness`, `frames`, `skippedFrames`, `channelUse` |
| `PATTERN_PREEMPTED` | ANIMATION |  | 1 | `patternId`, `byPatternId` |
| `PATTERN_SUPPRESSED` | ANIMATION |  | 1 | `patternId`, `reason` |
| `PATTERN_PREVIEWED` | ANIMATION |  | 1 | `patternId`, `output` |
| `PATTERN_EXPORTED` | ANIMATION |  | 1 | `patternId` |
| `PATTERN_IMPORTED` | ANIMATION |  | 1 | `patternId` |
| `AGENT_SESSION_STARTED` | AGENT |  | 1 |  |
| `AGENT_SESSION_COMPLETED` | AGENT |  | 1 |  |
| `AGENT_TURN_STARTED` | AGENT |  | 1 |  |
| `AGENT_TURN_COMPLETED` | AGENT |  | 1 |  |
| `AGENT_TURN_FAILED` | AGENT | yes | 1 | `reason` |
| `AGENT_TURN_INTERRUPTED` | AGENT |  | 1 |  |
| `AGENT_APPROVAL_REQUESTED` | AGENT |  | 1 |  |
| `AGENT_INPUT_REQUIRED` | AGENT |  | 1 |  |
| `AGENT_SUBAGENT_STARTED` | AGENT |  | 1 | `activeSubagents` |
| `AGENT_SUBAGENT_COMPLETED` | AGENT |  | 1 | `activeSubagents` |
| `MCP_CLIENT_CONNECTED` | MCP |  | 1 | `client` |
| `MCP_CLIENT_DISCONNECTED` | MCP |  | 1 | `client` |
| `MCP_TOOL_CALLED` | MCP |  | 1 | `client`, `tool` |
| `MCP_TOOL_COMPLETED` | MCP |  | 1 | `client`, `tool` |
| `MCP_TOOL_FAILED` | MCP | yes | 1 | `client`, `tool` |
| `MCP_PERMISSION_REJECTED` | MCP | yes | 1 | `client`, `tool`, `permission` |
| `MCP_SCHEMA_VALIDATION_FAILED` | MCP | yes | 1 | `client`, `tool` |
| `MCP_PREVIEW_GENERATED` | MCP |  | 1 | `client`, `patternId`, `kind` |
| `MCP_PATTERN_GENERATED` | MCP |  | 1 | `client`, `patternId` |
| `BUILD_STARTED` | BUILD |  | 1 | `startedBy` |
| `BUILD_SUCCEEDED` | BUILD |  | 1 | `tasks`, `startedBy` |
| `BUILD_FAILED` | BUILD | yes | 1 | `tasks`, `startedBy`, `failureType`, `failedTask` |
| `BUILD_CANCELLED` | BUILD |  | 1 | `tasks`, `startedBy` |
| `TEST_COMPLETED` | BUILD |  | 1 | `passed`, `skipped` |
| `TEST_FAILED` | BUILD | yes | 1 | `passed`, `failed`, `skipped` |
| `INSTALL_COMPLETED` | BUILD |  | 1 |  |
| `RULE_CREATED` | AUTOMATION |  | 1 | `ruleId`, `author` |
| `RULE_UPDATED` | AUTOMATION |  | 1 | `ruleId` |
| `RULE_DELETED` | AUTOMATION |  | 1 | `ruleId` |
| `RULE_MATCHED` | AUTOMATION |  | 1 | `ruleId` |
| `RULE_EXECUTED` | AUTOMATION |  | 1 | `ruleId`, `patternId` |
| `RULE_SUPPRESSED` | AUTOMATION |  | 1 | `ruleId`, `reason` |
| `RULE_CONFLICT` | AUTOMATION |  | 1 | `ruleId`, `withRuleId` |
| `RULE_FAILED` | AUTOMATION | yes | 1 | `ruleId` |
