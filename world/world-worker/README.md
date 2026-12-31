# Championships World Worker

World Worker runs Bingo and MineHunt on a separate Folia server. One process can host one match of each at the same time. Each slot has its own worlds, roster, command stream, and event stream. Both use Core's lobby heartbeat for returns.

The `bingo` slot handles tournaments, daily play, and managed tests. The `minehunt` slot accepts daily rosters only. Core freezes the rules, players, and presentation for each match. Worker prepares the worlds, spreads players, runs the match, and sends results back. See the [message flow](../../docs/01-getting-started/02-world-remote-architecture.md).

## Install

Use Java, Folia, PacketEvents, a matching Core build, Redis, and a proxy that supports BungeeCord plugin messages. Chunky speeds up warmup. Without it, Worker loads chunks asynchronously in sequence. PlaceholderAPI and Vulcan are optional. Before a Folia upgrade, test native world attachment, teleports, and unloads in isolation.

Keep a permanent waiting world such as `level-name=world`. Persist the plugin data and world directories. Reserve memory and disk for both slots and for old and new dimensions to coexist during rotation.

Build from the repository root.

```bash
mvn -B -ntp -pl world/world-worker -am package
```

Install one Worker JAR from `world/world-worker/target/` per Folia server. The generated configuration starts with `enabled: false`. Review Redis, proxy routing, and slot parameters before enabling it.

## Configuration

See [defaults](src/main/resources/config.yml) and the [paired example](../../docs/01-getting-started/02-world-remote-architecture.md#configuration-example). At startup `WorkerConfig.migrateIfNeeded` calls `ConfigUpgrade`. It inspects the header, converts each step, and replaces the file atomically on success. Custom values and secrets survive. Worker never accesses Core's database or card files.

| Key | What to set |
| --- | --- |
| `worker-id` | Match Core's `world-games.worker-id`. Both default to `world-1`. |
| `proxy.return-server` | Core's proxy name, normally `cc`. Set Core's `world-games.worker-server` to the Worker name, normally `world`. |
| `slots.bingo.world` and `slots.minehunt.world` | Set `border` diameter and `pregen-radius` in blocks under `overworld`, `nether`, and `end`. Zero radius still loads the center chunk. |
| `seed-filter` | Select acceptable seeds and biomes. At the default path, Worker renames the old `.bingo-seed` to `.world-seed`. If both exist it keeps the latter. |

Set each remote game to `REMOTE` in Core. The default Redis consumer group is `world-workers`. Migration preserves custom group names. Worker uses local world parameters for initial warmup and the `MatchManifest` afterward.

With `cc.admin`, use `/cc world reload` to validate both slots. Idle borders change immediately. New radii take effect on the next generation. Active matches and submitted warmup tasks continue unchanged. For regular tuning, use [Core commands](../../docs/03-operations/01-configuration-reference.md#world-game-tuning).

Worker stores claims, events, and test receipts under `slots/<slotId>/{matches,outbox,test-releases}`. `WorkerStorageMigration` sorts older records by slot. If two files with the same name disagree, resolve the conflict before retrying. On a fresh installation without configuration, Worker can import compatible files from a sibling `ChampionshipsBingoWorker` directory. Review the import before moving the old directory away.

## Play and return

The waiting world blocks damage, block breaks, containers, and portals. Worker compares connection, match, and epoch before each teleport. Tab lists everyone online on the server. Entity visibility, chat, team chat, spectators, and sidebars stay within a match.

Players can complete `/cc play leave` and `/cc spectate leave` with Tab. Spectators can right-click the red dye in hotbar slot six or click it in inventory. Core's `spectator.hotbar.leave` controls the button. Worker moves it if the slot is occupied. With no space left, Worker keeps the player's item and the command still works. Administrators can stop one slot with `/cc game stop bingo --confirm` or `/cc game stop minehunt --confirm`.

### MineHunt

Players [choose roles](../../docs/02-games/04-daily-mode.md#minehunt) on Core before their UUIDs enter the manifest. Runners start around a ring and can move immediately. Hunters wait at a safe center for 30 seconds by default. Their compasses point to a target in the same dimension or the last portal the target used.

The timer counts up without a limit. Runners win when the dragon dies or all hunters forfeit. Hunters win when all runners are out. Worker sends the outcome, elapsed time, and personal combat statistics to Core.

### Bingo

Each team shares one safe landing point. Primary and fallback searches share `scatter-max-tries`, normally 32 candidate chunk loads or 40 in daily play. Worker loads up to four chunks concurrently, scans up to 256 columns per chunk, and maintains separation between teams.

Players who reconnect during preparation wait until every team has a destination. Only then does Worker equip and move them. If terrain or loading fails, abort and return players. Never start everyone at a shared spawn. See [Bingo development](../../docs/04-development/10-bingo-development.md).

### Respawn and visibility

1. For dead or zero-health connections, `WorkerListener` completes vanilla respawn. On Folia, wait on the entity thread for live placement. Ignore callbacks from replaced connections.
2. `WorkerArrivals` compares UUID, slot, match, and epoch. `WorkerPlayerRecovery` chooses a safe role-specific position away from the death location. Apply game mode, cards, and equipment after arrival.
3. `WorkerVisibilityManager` maintains both viewing directions. Spectators use server spectator mode and client adventure mode. They see invisible competitors but cannot advance objectives. Apply [spectator distance preferences](../../docs/04-development/03-spectator-visibility-contract.md#spectator-distance). Use `SpectatorProtocolGateway.teleportAsync` for Blink-Cut on same-world teleports of at least three blocks.
4. Clear managed state on return. Wait for all target players to leave the server before releasing the slot.

Hunters can respawn at valid beds or anchors. Dead runners become spectators. See [reconnection by game](../../docs/04-development/11-engineering-constraints-and-standards.md#reconnection-by-game).

### Match display

Before play, Core resolves `config/message.yml`, `config/gui.yml`, and `config/scoreboards.yml` into a `PresentationBundle`. It carries `presentation.theme.*`, task text, spectator controls, player lists, and native `{...}` sidebar fields. `WorldMatchPresentation` restores the match's `ThemePalette` and expands MiniMessage parameters once.

If tasks or templates fail validation, compare both builds and read the preparation logs. Leave the manifest and digest intact. See [cards and remote resources](../../docs/04-development/09-presentation-resources.md#remote-tasks-and-cards).

## Paired updates and recovery

1. Pair each Worker with one Core. Compare proxy names, instance labels, and container hostnames separately. [Drain both streams and outstanding matches](../../docs/01-getting-started/02-world-remote-architecture.md#upgrade-and-rollback).
2. Under each `slots/<slotId>/`, let the old process finish recovery and release for any legacy `test-releases/*.release` files. Unresolved files block startup. Do not delete them.
3. Stage the exact installed Worker filename in Folia's `plugins/update/`. Never overwrite the live JAR. Before each restart, require zero players from `list` on both backends and `glist` on the proxy. Follow the [proxy, Worker, Core order](../../docs/03-operations/01-deployment-and-migration.md#rolling-upgrade).
4. Wait for two `World slot ready` messages before starting the paired Core. Recovery can require a world rotation first.
5. Confirm lobby key renewal, release records, and consumer progress on both sides.

At startup, Worker replays `outbox/` in order before it reads active `matches/<matchId>-<epoch>.claim` files. Claims contain dimension UUIDs, reuse permission, persisted sequence, terminal state, and a reserved release event. Rejected admissions record only the reason. Interrupted matches abort and release.

Keep `matches/settled/*.receipt` permanently. These receipts prevent late `PREPARE` commands from taking a slot again. Use active claims and the outbox to identify unfinished work.

### Test departures

After each `TEST` or `TEST_EVENT` round, return the roster to the lobby for fresh authentication. On cancellation, Core includes revoked test UUIDs in `ABORT`. `WorkerRoster` accepts only a subset of the original roster. Revocations accumulate even on redelivery. `WorkerReturnRouter` also inspects late arrivals and disconnects revoked accounts without waiting for the lobby heartbeat.

Wait for actual departure before rotation and `RELEASED`. Count Core arrival events, Worker logins, proxy departures, and final releases separately. For repeated lobby rejection, compare the match, epoch, persistent reservation, and current lease. Never edit manifests or kick by name. See [managed tests](../../docs/05-validation/07-bingo-regression.md#managed-test-sessions).

## World reset

Run [world-reset-loop.sh](../../scripts/world-reset-loop.sh) from the Folia working directory. Substitute the installed JAR filename.

```bash
bash world-reset-loop.sh -- java -jar folia.jar --nogui
```

Each generation shares one seed across `<game>_g<N>`, `<game>_g<N>_nether`, and `<game>_g<N>_the_end`. Both slots share the warmup queue. Low TPS defers new work. An idle server keeps one generation per slot, six dimensions in total.

After everyone leaves, Worker creates and warms the next generation asynchronously. It swaps all three dimensions together while the other match continues. When players, chunk tickets, and active regions clear, the global thread closes the old worlds. Before asynchronous deletion, Worker confirms `.cc_world_managed` ownership in all three and removes matching `plugins/Chunky/tasks/<dimension>.properties`.

### Reuse after restart

When warmup finishes, Worker atomically writes `.cc_world_ready` in the Overworld directory with its format, generation name, seed, and three completed radii. Preparation, first entry, teleport into the generation, portal creation, or rotation invalidates the record.

An idle restart can reuse the newest complete generation per slot with its original seed, world UUIDs, and structure salt. Each dimension loads its center chunk. Only increased radii need more generation.

During startup, Worker inspects directories and containers synchronously. If any dimension is loaded, skip the whole generation. Reuse requires ownership markers, `.cc-structure-salt`, complete saves, and no container name conflict. Split layouts require `data/paper/metadata.dat` and `data/minecraft/world_gen_settings.dat`. Legacy layouts require `level.dat`.

If mounting fails, Worker invalidates readiness, releases partial mounts, and creates a new generation. It removes used, incomplete, and older managed generations only after confirming ownership. It skips symlinks and missing or mismatched markers. Cleanup includes Chunky tasks for unloaded match dimensions under `tasks/minecraft/`.

### Supervisor restarts

Only a failed mount, failed close, or persistent drain problem can request restart. Worker waits for two idle slots and zero players before writing `dual-idle` to `.cc-world-restart`.

After Java exits, the supervisor scans `world/dimensions/minecraft/` and the working directory. It keeps the newest complete idle generation per slot and cleans other owned dimensions and stale tasks. Ordinary shutdown ends after cleanup. Only a restart marker relaunches the process. The supervisor also supports the older hard-link handoff test with failure code 74. Never fabricate markers or delete claims by hand.

## Troubleshooting

In isolation, run one slot while rotating the other, then reverse roles. Confirm separate streams, disjoint old and new dimension UUIDs, working portals, complete departure receipts, and removal of old directories. Test End returns, beds, anchors, and cross-region reconnects.

| Symptom | Inspect first |
| --- | --- |
| No `READY` | `enabled`, `worker-id`, Redis namespace, pending entries, dead letters, and world load logs |
| No transfer or start | Proxy name, `proxy.channel`, roster, `START_COMMIT`, required `PLAYER_ARRIVED` events, and deadline |
| Preparation abort | Separate `team-scatter-prepare-failed` from `team-scatter-teleport-failed`. `No safe Bingo spawn` identifies the team and attempt count. Inspect lifecycle and scheduling for load errors, generation speed and disk for timeouts. |
| Missing or duplicate objectives | Objective logs, `eventSeq`, `completionSeq`, Worker outbox, and Core `RemoteWorldInbox` |
| Display mismatch | Paired build, restart, manifest, and shared platform code |
| Missing chat | Roster, team, and channel scope |
| Lobby return failure | `proxy.return-server`, channel, Core login readiness, and TTL renewal for `<namespace>:world:lobby:<workerId>`. After ten seconds, inspect return warnings and live connections. |
| Slow ticks or frames | Region MSPT, entities, chunks, and generation latency |
| Next match blocked or old worlds remain | Claims, dimension UUIDs, ownership, supervisor, `RELEASED`, `workerReleased`, and any pending event handoff |

Across rounds, track unloads, tickets, region threads, pending events, and `RedisConsumerLoop`. Commands time out after five seconds and blocking reads use `max(10s, block + cmd)`. Reconnects use jitter and rate limits. The outbox replays in order after Redis returns. Public chat is live only. Track Node RSS, `detachChunkBytes`, and `WorkerChunkPool` separately in [capacity tests](../../docs/05-validation/03-bingo-performance-validation.md).

## Source layout

`WorldWorkerPlugin` starts the plugin. Packages below belong to `ink.ziip.championshipscore.worker`.

| Packages | Responsibility |
| --- | --- |
| `config`, `command` | Local upgrades, reload, stop, and leave commands |
| `session`, `storage` | Index, roster, clocks, handoff, claims, and outbox |
| `world`, `seed` | Dimensions, rotation, safe spawns, seeds, and biome filters |
| `routing`, `spectator`, `presentation` | Arrival, recovery, visibility, menus, sidebars, team colors, and placeholders. `WorkerRespawnFallback` handles asynchronous death and End returns. |
| `preparation`, `runtime.bingo`, `runtime.minehunt` | Preparation, recipe tools, and game integration through `WorkerGameRuntime` |

Follow the [package layout](../../docs/04-development/01-development.md#world-game-packages) and [visibility contract](../../docs/04-development/03-spectator-visibility-contract.md). Deploy shared changes on Core and Worker together.
