# What unattended tests establish

Select an [identity and control path](01-game-test-research.md) and the [game matrix](02-game-test-matrix.md) before running. Keep each run's logs, counts and failure samples under `/tmp`. Separate environments and builds. Mark cases as untested, failed, observer-assisted or passed.

## Choose evidence

| Layer | Evidence to retain | Still requires separate testing |
| --- | --- | --- |
| Node `npm test` and `npm run test:scenarios` | Parsing, six phases, voting, actions, reconnects, scoreboard and terminal assertions across 23 synthetic games | Server scheduling, latency and map geometry |
| Targeted and full Maven tests | Classes, passes, skips and causes, failure traces for algorithms, configuration, transactions and contracts | Native packets, rendering, collisions and disk writes |
| Isolated Paper | Player role, location, tracking packets, Blink-Cut, menus, sidebar and score ledger | Proxy arrivals, Folia ownership and dual-slot release |
| Isolated proxy, Core and Worker | UUID continuity, slot replacement, return authentication and release | Production capacity and official credential lifetime |

`TEST` supplies 16 temporary teams of four, signed leases, developer replacement, departure, viewing and cleanup. `TEST_EVENT` follows YAML rounds and retains teams and cumulative results between rounds. [RCON control](01-game-test-research.md#managed-commands) binds creation, issue, start, reports and stop to one `sessionId`. Both keep `COMPLETED` for inspection.

The `resident` harness keeps 64 connections across eight Node processes by default until a stop file appears. Profiles inspect live entities, blocks and inventory, measure reach, aim and select real weapon slots. `src/matrix.js` supplies action and evidence requirements to aggregate assertions.

Use cc-web for provisioning, `CUSTOM_UUID`, `lease web`, CIDR sync and AuthMe comparisons. For isolated servers without it, use `OfflinePlayer:<username>` leases. Outside test sessions, `GAME`, `EVENT` and `DAILY` keep their normal paths.

## Run in stages

1. Establish a `resident` and `idle` baseline for 64 clients. Inspect login, AuthMe confirmation, temporary teams, teleports, viewing and normal departure.
2. Play a real map through preparation, gameplay, death, respawn and one settlement. Start a second match without residual claims.
3. Use `game` with `CC_TEST_GAME`. Inject disconnects, falls and deaths separately. Compare actions, feedback and recovery points.
4. For remote Bingo correlate `READY`, `STARTED` and terminal events by match. An abort can precede start. Require three fresh dimension UUIDs, `RELEASED` and Core `workerReleased=1`. Read `COMPLETED` before `stop --confirm`. Inspect temporary team removal and next admission. Follow [managed sessions](../05-validation/07-bingo-regression.md#managed-test-sessions).

## Bingo evidence

Compare [telemetry](01-game-test-research.md#structured-telemetry), proxy routing, Worker events, Core scores and world release. For each connection inspect `cc:test_telemetry` phase, round and role alongside lease and AuthMe confirmation.

| Case | Evidence |
| --- | --- |
| `LOCAL` manual | Ordinary players, unscored external viewers, card projection, collection, reconnect and exit |
| `TEST` and `TEST_EVENT` | Single and consecutive rounds with 64 actual arrivals, temporary teams, personal and team cards, test scores, return authentication and next-round unlock |
| Disconnect in `PREPARATION`, `PROGRESS` and `END` | Stable UUIDs, roles, card, location and frozen scores without stale callbacks |
| Concurrent tasks | First valid team completion only, simultaneous lines across tiers, sequence, summary, individual transactions and unchanged official totals |
| Failure | Scatter, transfer, process and issuer interruptions with revocation, outbox replay, world replacement and release |

Disclose direct connections, simulated signing and world reuse in the report. Exercise actual cc-web provisioning, proxy transfer and external reset independently. See [Bingo troubleshooting](../05-validation/07-bingo-regression.md).

## Native review

Record build, map revision, roster size, mode, target phase, stimulus, expected result and observation per case. A normal start leaves reconnect behavior untested.

| Stage | Requirement |
| --- | --- |
| Before play | Count 16 teams of four separately from viewers. Record formal capacity, team composition and available copies. |
| Introduction | Enter the target world before mode and equipment changes. For eight LaserBox pairs share occupancy across four lanes and isolate events by pair. |
| Countdown | Require one admission, actual arrivals and correct teams. Reconnect without duplicate kit or conflicting reservation. |
| Play | Record deaths synchronously. Compare [cooldown and elimination recovery](../04-development/11-engineering-constraints-and-standards.md#reconnection-by-game), actions, feedback and score deltas. |
| Tracking | Use four perspectives for three-block Blink-Cut, hidden respawn teleport, mode and gear after landing, final reveal and complete Tab. |
| Between rounds and finish | Retain waiting identities, invalidate old callbacks at next start and require `dirtyLobby=0` after return. Inspect score persistence and world release independently. |

## Multi-match and official runs

- Test four, eight and sixteen teams, five-team byes and partial teams. Inspect votes, parallel copies, lanes, restaurants and chase rounds. Test finalist attendance and pauses separately. Vary daily MineHunt faction counts.
- Compare [external viewers, eliminated players, vanilla spectators and invisible competitors](../05-validation/02-spectator-visibility-validation.md). `genericProtection` can include temporary dimension protection. Require zero `dirtyLobby`.
- Compare transaction IDs, standings before and after undo and replay results. Granted progress demonstrates settlement only. Injected observer actions demonstrate the affected mechanism only. Report independent completion only after bots perform the actions.
- After every return compare Node RSS, unreferenced chunk caches, Folia region timing and Redis pending counts. Require zero `moved too quickly` and vehicle resets. Repeated reconnects can conceal leaks.

cc-web owns official registration, assignments and confirmation. On the live host use operational commands such as `cc-botctl status` for supervisor, active and sleeping teams. Sample wake, transfer, drain and credential deactivation on a redacted timeline. Never import test rosters, reset scores, inject faults or run isolated suites there.

Core and Worker default `test.enabled` off. Keep `harness/protocol-client` outside plugin packages. For added coverage update `src/matrix.js`, `src/profiles/` and `src/validation.js` under the harness, Core test sessions and `core/command/game/`, `core/core-runtime/src/main/resources/test/events/`, this guide, the [matrix](02-game-test-matrix.md) and the [client guide](../../harness/protocol-client/README.md). Follow [remote deployment](../01-getting-started/02-world-remote-architecture.md) and [authentication setup](../01-getting-started/01-auth-deployment.md) for shared changes.
