# Run unattended protocol tests

The Node harness connects through real Minecraft login, sends player input and records packets. Core and World Worker decide gameplay, scores and recovery. Compare both sides before accepting a result. Choose the identity path before starting.

| Run | Identity and scope |
| --- | --- |
| Isolated `TEST` or `TEST_EVENT` | Signed leases for 16 temporary teams of four. Exercise single matches, schedules, faults and isolated points. |
| Isolated multi-match suite | `OBSERVE` authenticates 64 seats and four outside viewers. Ordinary commands drive matches, packet assertions, handoffs and returns. |
| Official bots | cc-web confirms assignments. `fleet-supervisor` on the bot host reads only confirmed deployments and uses official identities. Never import fixtures, reset scores or inject faults here. |

## Modes and data

Both servers default `test.enabled` to `false`. Enabling it opens admission against the current database, Redis, worlds and event bus. Use dedicated isolated resources for tests that change scores or inject faults. Inspect `status` for existing sessions. Leave active official copies and Worker slots free.

1. Configure independent AUTH, CORE and BOT [signing keys](../03-operations/01-configuration-reference.md#signing-keys). Core uses `leaderboard-sync.base-url` and `leaderboard-sync.hmac-secret` without requiring board uploads. Both request and server identity are `cc-core`.
2. Derive the lease key as lowercase hexadecimal HMAC-SHA256 of the exact UTF-8 label in [TestLeaseToken](../../shared/common/src/main/java/ink/ziip/championshipscore/auth/TestLeaseToken.java) under the CORE key. Use the same `CC_CORE_HMAC_SECRET` on the isolated offline coordinator.
3. Start with one bot through the trusted proxy. After login succeeds, expand to 64. Manual resident runs need no RCON. Remote Bingo and daily-only MineHunt each claim three dimensions in separate Worker slots. See [world reset](../../world/world-worker/README.md#world-reset). Core runs the other 21 games.

`TestSessionManager` owns the roster, leases, temporary teams, rounds and cleanup. The harness handles AuthMe input, teleport confirmation, respawn, heartbeats and reports. AuthProxy provides the profile UUID, and AuthBridge syncs AuthMe and confirms each login. Worker receives frozen manifests and reports arrival, settlement and release.

## Start a session manually

Grant `cc.test.automation` explicitly to the sender. The permission also applies to console and does not follow `cc.admin`. Choose one of the first two commands, register leases, authenticate clients and inspect status before running.

```text
/cc game test single start <game> <map> [profile] [difficulty] [remix]
/cc game test event start <event-profile> [difficulty] [remix]
/cc game test lease <signed-token|web>
/cc game test status
/cc game test run
```

`single` starts `GameRunMode.TEST`. `event` runs `GameRunMode.TEST_EVENT` rounds in order from `plugins/ChampionshipsCore/config/test/events/<profile>.yml`. Both use real preparation, countdown, play, settlement and restoration. The test session advances rounds separately from official `ScheduleManager`. The built-in `smoke` chooses available maps. Set each `map` in `config/test/events/smoke.yml` to fix names. Existing local files survive.

Wait for `READY`, 64 bound seats and 16 temporary teams before `run`. Natural completion waits for venue restoration and remote release. Read retained results in `COMPLETED` before `/cc game test stop --confirm`.

The creator starts outside the roster. Use these commands during setup.

```text
/cc game test join <1-16>
/cc game test leave
/cc game test spectate
/cc game test spectate leave
```

Joining replaces a bot and revokes its lease. Leaving or switching teams returns the seat. Use `/cc game test lease web` to issue only missing bot leases. Preserve authenticated connections. Seat changes invalidate late issue replies. Freeze membership at start. Viewing through `SpectatorManager` keeps real `GameMode.SPECTATOR` and full Tab without using a player seat.

## Identity and UUID

The login path determines identity. The game client never generates or supplies its own UUID. Core compares the expected lease UUID with Paper, AuthProxy and AuthMe confirmation. A backend with `online-mode=false` can sit behind a trusted proxy. In cc-web `CUSTOM_UUID` means the website account UUID.

| Path | Procedure |
| --- | --- |
| Integrated cc-web | Generate a distinct password per bot. Sign `/api/internal/test/bots/provision` as `cc-bot` with `CC_BOT_HMAC_SECRET` and compare the roster. Skip provisioning for existing accounts. Core calls `/api/internal/test/bots/leases` with CORE credentials through `/cc game test lease web`. AuthProxy injects the same current profile UUID. |
| Isolated fixture without cc-web | Use `npm run lease` with `OfflinePlayer:<username>`. Still require AuthMe and AuthBridge. Without confirmation even `bound=64` stays `AUTHENTICATING`. Valid leased bots use test admission while ordinary players follow `identity.mode`. |

`PlayerListener` accepts only the current pre-login. On the tick after AuthMe success, AuthBridge requests admission with a 2400-tick timeout. Restore match state only after temporary identity and authentication records agree. Frozen seats retain UUID and lease. Leaving Core ends that login. Returning from Worker requires full authentication again. See [match lifecycle](../04-development/07-match-lifecycle.md) and [three-stage reconnect](../05-validation/07-bingo-regression.md#three-stage-reconnect).

Check CIDR, account state, bans and maintenance. Disconnect expired or replayed leases, wrong generation or UUID and unconfirmed logins. Bind each lease to server, session, generation, username, expected UUID, expiry and one-time nonce. Bind asynchronous issue to the seat revision too. Stop, reload, disable and replacement invalidate old callbacks.

## Structured telemetry

After login register `cc:test_telemetry` through `minecraft:register`. With testing enabled, `TestTelemetryChannel` sends UTF-8 JSON to eligible online leased clients. Before sending on the entity thread, recheck plugin, connection and expiry.

| Field | Contract |
| --- | --- |
| `v`, `source` | Use the channel's fixed protocol discriminator and `core`, `world`, `minehunt` or `bingo`. |
| `game`, `map` | Nonempty names |
| `phase` | `WAITING`, `VOTING`, `PREPARATION`, `COUNTDOWN`, `PROGRESS` or `END` |
| `round`, `role`, `ts` | One-based round, `PLAYER` or `SPECTATOR`, Unix milliseconds |
| Optional `stage`, `totalRounds` | Arena stage, `SCHEDULE_COUNTDOWN` or `HELD_INTERMISSION` and known total |
| Optional `timerRemaining`, `serverTick` | Seconds left and server tick. Sample every 20 ticks. |
| Optional `movementFrozen`, `ruleIntroduction` | Countdown movement lock and introduction flag |

Core sends frames to leased participants and viewers during manual, official, daily and test play. Online lease holders receive schedule and final countdowns. Held intervals use `phase=WAITING` and opening countdowns use `phase=PREPARATION`.

Enable `test.enabled` at both ends for remote runs. In `PREPARE`, Core includes expiry only for authenticated participants with valid leases, including daily MineHunt `OBSERVE` players. Worker checks match roster, current connection and expiry before every send. Renewed leases require readmission to update Worker.

`src/packets.js` discards malformed fields, invalid UTF-8 and frames above 32766 bytes. After the first valid frame trust telemetry even for same-phase round or role changes. Before it, titles, action bar and chat can supply phase hints. Compare actual transfers, score transactions and releases separately.

The harness records and evaluates virtual maps and sidebars by phase and role. Inspect voting closure masks and slowing reveals in sidebar and title packets. The championship suite drives 64 votes before the first game. Give the coordinator read access to the isolated world to look for leftover `map_*.dat`. See [maps, sidebars and votes](../../harness/protocol-client/README.md#maps-sidebars-and-votes).

## Resident clients

Run from `harness/protocol-client`. Resident mode stays online until the file at `CC_TEST_STOP_FILE` appears. This example spreads 64 connections across eight Node processes.

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=idle \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
CC_TEST_REPORT=/tmp/cc-game-test-harness/resident.json \
npm run connect
```

Use `idle` for login and connection baselines. Switch `CC_TEST_ACTION` to `game` and optionally set `CC_TEST_GAME` for movement, aim, voting, items and combat by phase. Core handles these as player connections.

For official teams use [cc-botctl](../../harness/protocol-client/README.md#competition-supervisor) for preflight, status, sleep, wake and drain. Nonfinalists can enter `HIBERNATED` during finals while competitors stay online. The supervisor owns connections and processes. Scripts cannot register players or edit teams.

Both paths use deterministic 20 Hz steps. Require login, teleport confirmation and vehicle control when applicable before movement. Deduplicate votes by window ID and `window.revision`. Stagger departures and release chunks. Track sleep and credential deactivation separately.

## Managed commands

Use controlled internal RCON without a leading slash. Only the coordinator holds RCON and web management credentials. Workers receive neither. `--json` shares ordinary permissions, parsing and state. Substitute the complete `sessionId` from this creation reply for `<id>`. Never substitute a match ID or earlier session.

| RCON command | Reply and action |
| --- | --- |
| `cc game test --json single start bingo area default EASY NONE` | `action=created` with `sessionId`. Omitted difficulty and remix use fixed points defaults. |
| `cc game test --json event start bingo-return` | `action=created` with `sessionId`. Omitted values preserve each YAML round. Explicit values override every round. |
| `cc game test --json observe start [count] [prefix] [start-index]` | `action=created`. Defaults are 64, `autobot` and 0. Only authentication is managed. |
| `cc game test --json lease-token <signed-token> <id>` | `action=lease-token` and same ID. Register individual offline leases or add observers. |
| `cc game test --json lease web <id>` | `action=lease` and same ID. Wait for asynchronous batch completion before login. |
| `cc game test --json status` | `action=none` when idle or `action=status` with `session`. Ownership remains visible during cleanup. |
| `cc game test --json run <id>` | `action=run` and same ID. Poll and require actual start events. |
| `cc game test --json stop --confirm <id>` | `action=stop` and same ID. Poll until `action=none`. |

Read by exact fields and enums regardless of property order. A newly created single match before issue can return this status.

```json
{
  "action": "status",
  "session": {
    "sessionId": "00000000-0000-4000-8000-000000000001",
    "mode": "SINGLE_GAME",
    "state": "AUTHENTICATING",
    "bound": 0,
    "transientTeams": 0,
    "eventRound": -1,
    "standings": 0,
    "webLeases": 0,
    "leaseFailed": false,
    "cleanupFailed": false
  }
}
```

1. Validate creation before provisioning. Fail on silence, refusal, malformed JSON, `action=error` or wrong ID. After timeout inspect `status` because creation might have succeeded. Never take over unknown sessions or parse localized prose.
2. For all-bot `SINGLE_GAME` and `EVENT`, require `webLeases=64` for the current seat revision before connecting through web issue. Reject `leaseFailed`. Before `run` require `state=READY`, `bound=64` including developer replacements and `transientTeams=16`.
3. Read `eventRound` as zero-based, or `-1` for single games, before start or after orchestration. `standings` counts players with cumulative results. `RUNNING` includes transfers, returns, authentication and restoration. Compare remote `matchId`, `epoch` and `STARTED`.
4. Accept only `COMPLETED` as a natural automated endpoint. Reject `FAILED`, early `STOPPING`, `CLOSED`, disappearance or changed identity. Read results, create the stop file and wait for shard reports and exits before stopping the original ID. On `cleanupFailed`, preserve evidence and retry only that ID.
5. Update `TestSessionControl`, `TestSessionManager`, `src/core-control.js` and both test suites together. Upgrade Core before the coordinator. The Worker sync protocol is separate.

## Observation and cleanup

`OBSERVE` accepts custom counts, prefixes and starting indices and allows additional signed viewers. Require all AuthMe confirmations before `READY` with `transientTeams=0`. Late additions or disconnects restore `AUTHENTICATING` temporarily without interrupting official games. There is no `run` or automatic finish. Use `/cc game`, `/cc event`, `/cc finale` and `/cc spectate`. Stopping revokes leases and releases added reservations only. Database teams and results remain. See [sandbox controls](../../harness/protocol-client/README.md#sandbox-and-fault-injection).

For managed matches `GameExecutionContext` and `SettlementPolicy` mark test points with the session ID. Temporary teams stay outside official membership. On stop or failure revoke leases, cancel orchestration, stop owned games, await restoration and Worker `RELEASED`, then remove temporary teams and identities. Preserve ownership after failure. After a Core crash reconcile persisted reservations and matches under [remote recovery](../04-development/10-bingo-development.md).

## Extend the harness

| Responsibility | Location |
| --- | --- |
| Sessions and identities | `core/core-runtime/src/main/java/ink/ziip/championshipscore/core/test/` |
| Commands | `core/command/game/TestMainCommand`, `TestSessionControl`, `src/core-control.js` |
| Schedules | `core/core-runtime/src/main/resources/test/events/` |
| Leases | `shared/common/src/main/java/ink/ziip/championshipscore/auth/` and `TestLeaseAdmission` |
| Remote admission | `core/core-games/src/main/java/ink/ziip/championshipscore/games/world/execution/` and `world/world-worker/src/main/java/ink/ziip/championshipscore/worker/` |
| Protocol actions | `harness/protocol-client/src/` |

For a new game, use resident idle clients for authentication, teams, transfers, spectating and natural exit. Then lock the game and exercise the [matrix](02-game-test-matrix.md). See [commands](../03-reference/01-commands.md), [UUIDs](../04-development/04-player-uuid-contract.md) and [remote architecture](../01-getting-started/02-world-remote-architecture.md). Documentation, fixture and harness-only changes need no plugin deployment. Follow [plugin updates](../../README.md#plugin-updates) for protocol, shared display or authentication changes.
