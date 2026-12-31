# Run Bingo and MineHunt on a world server

Each match needs a fresh Overworld, Nether, and End. World Worker moves chunk generation and gameplay to a separate Folia server so that other matches on Paper can keep running. One Worker process has two independent slots, `bingo` and `minehunt`. Each runs one match at a time.

Both games default to `LOCAL` on Paper. Set either or both of `world-games.bingo.execution-mode` and `world-games.minehunt.execution-mode` to `REMOTE` to use [Redis, BungeeCord, and Worker](#configuration-example).

Core owns the roster, queue, schedule, start parameters, records, and database. Worker creates worlds, places players, runs the game, and reports each objective and result. Only Core writes scores. It replays the rules and commits a result only if both sides agree.

## Match lifecycle

```mermaid
sequenceDiagram
    participant C as Core
    participant W as Worker
    participant P as Proxy and players
    C->>C: Save roster, rules and presentation
    C->>W: Manifest and PREPARE
    W-->>C: READY
    loop Required arrivals
        C->>P: Request transfer
        P->>W: Connect
        W-->>C: PLAYER_ARRIVED
    end
    C->>W: START_COMMIT
    W-->>C: Objectives, events and heartbeats
    W-->>C: Result
    C->>C: Recompute and commit scores
    alt Another event round
        C->>W: PREPARE next round
        W-->>C: RELEASED for previous round, READY for next
    else End of match
        W->>P: Return players to lobby
        W->>W: Rotate worlds
        W-->>C: RELEASED
    end
```

A match moves through `CREATED`, `PREPARING`, `READY`, `ROUTING`, `COUNTDOWN`, `RUNNING`, `SETTLING`, and `FINISHED`. A fault or operator stop before completion leads to `ABORTED`. Both sides use `matchId` and `epoch` to discard late messages.

If a new match cannot start, inspect `workerReleased`. Even after `FINISHED`, Worker can still show results, return players, or replace worlds. An unrelated match can use the slot only when the database records `workerReleased` as 1.

## Player transfers

BungeeCord `Connect` requests a transfer. Core counts actual arrivals from `PLAYER_ARRIVED`. During the introduction, players receive no cards or supplies. The final countdown follows preparation and spawn distribution.

| Mode | Players Core waits for | Routing |
| --- | --- | --- |
| Manual or scheduled event | Roster members online on Core when worlds become ready | Send teams in batches and retry failures. Count players already on Worker. |
| Daily | All participants online at start | Send everyone at once. Worker reconfirms players who stayed. |
| Test | All required seats in the manifest | Send up to 12 every 4 ticks. Worker reconfirms players who stayed. |

Players who stay on Worker need no second transfer. Offline roster members can join a manual or event match later under the original identity.

`FormalTransferGate` tries to keep teams together. It allows 8 transfers at once by default, with up to 3 attempts of 35 seconds per player. Core starts immediately when everyone arrives. It waits for disconnected players up to the deadline. Defaults allow 45 seconds without a new arrival or 240 seconds in total.

When no more transfers can proceed or time runs out, Core can start with at least 90% of required players and at least one member of every team. It warns administrators and continues pending attempts. Otherwise it aborts with `formal-arrival-shortfall`. See [world game tuning](../03-operations/01-configuration-reference.md#world-game-tuning).

## Reconnects and spectators

Core holds players in the lobby until their match accepts them, then routes them by roster. Worker restores each returning player's role, inventory, progress, and location. Players outside a match or already leaving return when Core accepts logins.

For a dead player, `WorkerListener` waits for vanilla respawn. `WorkerArrivals` matches roster, slot, epoch, and connection. `WorkerPlayerRecovery` picks a valid bed, charged anchor, or safe spawn in the current worlds. A broken or invalid spawn falls back to the match spawn, in the Nether for a Nether start. Never return the player to the death location. Apply game mode after teleport. Elimination survives a reconnect.

Spectator seats can change mid-match. Only the latest acknowledgment can trigger transfer. Blink-Cut prevents visible trails during long teleports in one world. See [reconnection by game](../04-development/11-engineering-constraints-and-standards.md#reconnection-by-game).

## Entry timeouts

Daily and test matches require every expected arrival. By default, 45 seconds after `READY`, a missing player causes `arrival-timeout`. Find `pendingPlayers` on Core first.

| Symptom | What to inspect |
| --- | --- |
| No proxy connection attempts | Compare `world-games.worker-server` with BungeeCord `servers` and match both proxy channels. A panel label or hostname can differ from the server name. |
| Proxy cannot connect | Resolve the hostname and test the port from the proxy network. For containers, consider [per-connection DNS](01-auth-deployment.md#control-admission) and restart the proxy. |
| Worker accepts a connection but Core still waits | Trace the UUID through admission and roster logs. Find `PLAYER_ARRIVED` and look for event sequence gaps. |
| Only large tests fail | Compare `TEST_ROUTE` and `TEST_ADMISSION` times. Six batches for 64 players take about a second from first to last dispatch. |

For manual and scheduled matches, read `arrived` and `missing` in `FORMAL_TRANSFER`. A `stage=route-failed` entry means that the proxy declined the request. If a team is absent, inspect its logins and network. For scattered delays, measure proxy and Worker login times and reduce `max-in-flight` if needed. If enough players arrived but Core reports `arrival-timeout`, inspect Redis connectivity. Core could not write `START_COMMIT`.

After a fix, observe the transfer, the arrival event on Core, and the countdown.

## Code ownership

| Module | Responsibilities |
| --- | --- |
| `shared/common` | Manifest, binary codecs, state machine, presentation |
| `shared/redis` | Command and event streams, consumer groups, failed messages, chat |
| `shared/platform-bukkit` | Paper and Folia scheduling, objectives, player state, safe spawns, spectators |
| `world/bingo-rules` | Objective order, scores, ranks, and result checks without Bukkit |
| `world/minehunt-rules` | Roles, compasses, elimination, and victory rules without Bukkit |
| `world/world-worker` | Worlds, arrivals, departures, and gameplay on Folia |
| `core/core-games` | Local matches, remote manifests, result checks |
| `core/core-runtime` | Schedule, scoring, defaults, database |

After shared code, protocol, or rule changes, build both plugins at the repository root and deploy them together.

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am clean package
```

`WorldExecutionRouter` selects `LocalWorldExecutionGateway` or `RemoteWorldManager`. For remote starts, `RemoteBingoAdmission` or `RemoteMineHuntAdmission` freezes the parameters. `RemoteWorldMatch` tracks state and `RemoteWorldSeats` tracks the roster and arrivals. Reservations use the Worker and slot together.

`WorkerSlotDirectory` owns one `WorkerMatchRegistry` per slot. `WorkerMatchIndex` routes player events to the right `WorkerMatchSession` and `WorkerGameRuntime`. `WorldMatchPresentation` renders menus, sidebars, and Tab from the manifest. Chat and entities stay within each match. Tab lists everyone online on that server.

Local and remote Bingo share objectives, supplies, effects, world rules, and spawn distribution. `BingoEventTrigger` defines [event objectives](../04-development/10-bingo-development.md#event-routing) and `BingoObjectiveListener` receives actions. `BingoStatistics` and `BingoRidingTravel` take the maximum of player motion, vehicle motion, and vanilla statistics. They count fractional and return travel, exclude teleports and canceled moves, and leave vanilla statistics intact.

`MineHuntSession` and `MineHuntWorkerRuntime` share `MineHuntMatch`, `MineHuntEvents`, and `MineHuntReplayEngine`. Core confirms winners, elapsed time, and player data before it writes [daily records](../02-games/04-daily-mode.md#records-and-papi). Both games follow the [visibility contract](../04-development/03-spectator-visibility-contract.md). See the [package guide](../04-development/01-development.md#world-game-packages).

## Match manifest

Core stores the complete binary `MatchManifest` in the database. The roster, rules, world parameters, and presentation stay fixed through reconnects and configuration changes. Core can still read older Bingo snapshots for recovery.

Bingo supports manual, event, and daily play. It counts down and can share one card or assign cards per team or player. In the variation with replacement tasks, each four-minute batch skips squares that any team completed. Scoring follows square position. Reconnecting players keep their cards.

MineHunt runs in [daily mode](../02-games/04-daily-mode.md#minehunt). After role preferences close, the manifest records runners, hunters, delay, spawn range, and damage multipliers. Elapsed time includes the hunter delay and has no upper limit.

Core stores text, theme, menus, and sidebars under `<namespace>:world:presentation:<bundleId>`. Each use renews the 24-hour expiry. The manifest normally carries the SHA-256 digest and includes the full content on a cache miss. Worker keeps up to 32 bundles locally and compares their digests. If neither source has the content, Worker retries delivery before starting.

## Redis streams and storage

| Key | Purpose |
| --- | --- |
| `<namespace>:world:commands:<workerId>:<slotId>` | Manifest and commands for one slot |
| `<namespace>:world:events:<workerId>:<slotId>` | Worker events with a consumer group per Core |
| `<namespace>:world:lobby:<workerId>` | Core can accept returning players |
| `<namespace>:core:data-sync` | Database change notifications between Core instances |
| `<namespace>:chat:global` | Live Core chat only. Worker and `/teammsg` stay outside this channel. |

Blocking reads and commands use separate connections. Commands default to a five-second timeout. Reads allow the greater of ten seconds or the block interval plus five seconds. Reconnect delays grow from 100 milliseconds to five seconds. An idle stream can be healthy. Inspect backlog and consumer lag together.

1. Worker writes its claim before changing worlds. It writes events to disk before it sends them. On restart, it replays the outbox in order and then restores claims. It rejects old `PREPARE` messages for finished matches.
2. `RemoteWorldInbox` requires consecutive events. `RemoteWorldStore` saves the event, state, and progress in one transaction. After a database failure, Core retries only the write. Conflicting payloads for the same sequence number trigger quarantine and an alert.
3. In `SETTLING`, Core compares the last objective sequence and result digest. The roster and scores produce a stable transaction ID, so a repeated result cannot add points twice. See [score storage](../04-development/08-data-and-delivery.md).

Consumers acknowledge success with `XACK`. After a disconnect, `XAUTOCLAIM` recovers pending entries. Malformed or repeatedly failing messages go to a dead-letter stream for review. A command timeout does not cancel the match. A repeated `PREPARE` uses the same match.

## Failure and recovery

Worker sends a heartbeat every five seconds. During countdown or play, 20 seconds without any event causes Core to abort and wait for release. Settlement can finish without heartbeats. On restart, Core sends `ABORT` for its unreleased matches and waits for confirmation. It neither resumes them nor credits unfinished scores. Before switching to local play, drain remote matches and keep Redis available through release.

Once Core accepts logins, it refreshes the lobby key every 20 ticks with a four-second lifetime. Worker returns players only when one to four seconds remain. Normal tests use this path too. On test cancellation, `ABORT` lists test accounts to disconnect, including players still in transit. If the manifest is unreadable, Core logs the problem and sends a normal abort for an administrator to review. See [managed sessions](../04-development/10-bingo-development.md#managed-sessions-and-rounds).

Give each Worker a unique `worker-id` and one Core owner. With `redis.instance-id: auto`, Core saves its ID locally. If you copy its data to another instance, assign a different ID so the consumers do not compete. Core rereads data on notification and periodically reconciles missed changes. Chat has no replay.

## World rotation

After players leave, Worker warms a new set of three dimensions in the same process. They share a seed and their portals connect only to each other. All three switch together. The other slot can continue play. Worker closes and deletes old worlds only after players and active chunks leave. If closure stalls, the [reset supervisor](../../world/world-worker/README.md#world-reset) can restart an empty server with both slots idle.

| `RELEASED` field `worlds` | Meaning |
| --- | --- |
| `unclaimed` | The match never took a world. |
| `reset` | A new set is ready. Production matches normally finish this way. |
| `handoff` | The next event round takes over with `nextMatchId` and `nextEpoch`. |
| `reused` | Explicit development tests can keep the old worlds. |

## Configuration example

Merge these sections into the generated files. Preserve the headers. Replace `redis-host`, `world`, and `cc` with your Redis host and BungeeCord server names.

Core uses `plugins/ChampionshipsCore/config.yml`.

```yaml
redis:
  enabled: true
  instance-id: auto
  uri: redis://redis-host:6379/0
  namespace: championships
world-games:
  bingo:
    execution-mode: REMOTE
  minehunt:
    execution-mode: REMOTE
  worker-id: world-1
  worker-server: world
  proxy-channel: BungeeCord
  ready-timeout-seconds: 30
  arrival-timeout-seconds: 45
  heartbeat-timeout-seconds: 20
```

Worker uses `plugins/ChampionshipsWorldWorker/config.yml`.

```yaml
enabled: true
test:
  enabled: false
worker-id: world-1
redis:
  uri: redis://redis-host:6379/0
  namespace: championships
proxy:
  channel: BungeeCord
  return-server: "cc"
slots:
  bingo:
    world:
      overworld: {border: 16000, pregen-radius: 384}
      nether: {border: 16000, pregen-radius: 192}
      end: {border: 16000, pregen-radius: 0}
  minehunt:
    world:
      overworld: {border: 6000, pregen-radius: 384}
      nether: {border: 2000, pregen-radius: 192}
      end: {border: 4000, pregen-radius: 0}
```

Worker starts disabled. Before you enable it, match the Redis URI and namespace, Worker ID, and proxy channel. Set `world-games.worker-server` to the Worker server name and `proxy.return-server` to the Core name. For [forwarding tickets](01-auth-deployment.md#forwarding-tickets), put the AUTH secret in `forwarding-ticket.hmac-secret`.

Set game availability, rules, and presets in Core's `config/games.yml`. Worker warms the first worlds with its local parameters, then follows the manifest. Use [`/cc admin world border`](../03-operations/01-configuration-reference.md#world-game-tuning) for later changes. Worker keeps `slots/<slotId>/{matches,outbox,test-releases}`. If duplicate files disagree, startup stops. Compare match IDs and epochs before any cleanup.

## Upgrade and rollback

1. Close admission. Drain schedules, tests, and handoffs. Make sure that the proxy and both backends are empty.
2. Resolve pending score writes, outbox events, Redis backlog, and dead letters. Use the current binaries to finish outstanding `test-releases/*.release` and `matches/*.claim` records.
3. Make sure that no match is in transition, all releases reached the database, and the database account can alter tables.
4. Back up custom tasks, text, and maps. Review `world-games` IDs, server names, and timeouts. Leave generated headers intact.
5. Follow the [rolling upgrade](../03-operations/01-deployment-and-migration.md#rolling-upgrade). Recount players before each restart. A supervisor script change requires a full Worker instance restart.
6. Confirm both ready slots, successful database migration, a fresh lobby key, and no pending messages or releases.

For rollback, drain and release again. Test the previous binaries against a separate copy of the current schema and match records. Restore both plugins and configuration together. Never edit database migration markers, invent acknowledgments, clear consumer groups, or delete live claims.

## Integration tests

1. In isolation, run both games locally and compare scores.
2. Start Redis, BungeeCord, and Worker. Look for two `World slot ready` messages.
3. Switch to `REMOTE` and restart Core. Test transfer, objectives, death, respawn, settlement, return, and a second match.
4. Test each failure separately. Restart Worker and Core, interrupt Redis and the database, drop a player, and disconnect the proxy from a backend.
5. Make sure that sequences stay continuous, points post once, stale events have no effect, and entities, tasks, and chunks clear after play.
6. Use [LoadTest](../../world/world-loadtest/README.md) for chunks and entities, then [test 64 real connections](../05-validation/03-bingo-performance-validation.md).

Folia can distribute work when players spread out. More threads cannot split a crowded region. Measure TPS and MSPT per region, chunk latency, entity density, Redis, and database health. See the [Bingo troubleshooting guide](../05-validation/07-bingo-regression.md).
