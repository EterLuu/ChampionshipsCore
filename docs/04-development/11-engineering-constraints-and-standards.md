# Engineering standards

Keep reproducible evidence for code review, map acceptance and release. Static checks, isolated server regressions and production acceptance answer different questions. A successful start with the current roster proves only that roster fits. Qualify regular tournament maps separately at 64 seats.

## Dependencies and ownership

The root POM and 13 modules form 14 Maven projects. Install, test and run the Node.js client in `harness/protocol-client` separately.

| Layer | Allowed dependencies and constraints |
| --- | --- |
| `shared/*` | `common` owns values and protocol, `redis` connections and streams, `platform-bukkit` shared Bukkit utilities. Keep Core runtime, games and Worker dependencies out. |
| `core/*` | Dependencies flow from `core-plugin` through `core-games` and `core-runtime` to `core-spi`. Assembly can access lower layers directly. Never refer to concrete games from runtime or SPI through qualified names, static imports, `instanceof` or patterns. |
| `world/*` | Share `bingo-rules` and `minehunt-rules`. Keep only `WorldWorkerPlugin` at the `world-worker` package root. Avoid separate scoring or objective logic. Use `world-loadtest` only in isolation. |
| `auth/*` | `auth-bridge` uses Paper and Core SPI. `auth-proxy` uses BungeeCord and shared identity. Separate authentication from match eligibility. Never infer account type from names. |

Follow the [module map](01-development.md#modules) and `DOMAIN_ROOTS` in `scripts/check-source-layout.py`. Put only registration managers at game roots. Split configuration, models, geometry, mechanics, runtime and presentation into subpackages. Keep each package and its tests in one module. Put JUnit and fixtures under `src/test/java`, never `@Test` under `src/main/java`. Cross-module assembly tests belong in the `core/core-plugin` root or `integration` package. Move imports, tests, resources and packaging paths together and clean the build.

Inject `RuntimePlugin` and constructor dependencies. Avoid internal `ChampionshipsCore.getInstance()` calls but preserve the [external binary contract](01-development.md#external-binary-compatibility) for CCAntiCheat, managers, team lookups and `getPrepareSessionManager()`. Keep packages, static declarations, parameters and return types stable. Restrict SQL, DAOs and pools to `database`.

Keep Chinese characters out of production Java, including comments, log messages and text blocks. Store messages and logs in YAML. Never hardcode legacy section-sign or ampersand colors in Java or YAML. Convert only at `LegacyText` and `RichMessageFormat` boundaries. Use semantic colors and one interpolation pass. Format Java with the pinned Google Java Format AOSP style and four spaces. Run Ruff on Python.

### Sessions and timers

Only `ArenaSlotManager` registers or removes physical copies. Persistent `ArenaSlot` creates a new `MatchSession` per admission. `VenueLayout` owns space and `BoutFlow` controls bouts. Register through `EventScope` with `onMove` for movement and `phaseEvents` for phase-scoped listeners. Sidebars read only the current match. Unbind and clear references on release.

Never call `BukkitScheduler.runTask*` directly in slots or sessions. Use `PhaseGraph`, `RoundTasks`, `SlotLifecycle`, `GameMapLifecycle` and `PlatformScheduler`. Before asynchronous writes, recheck plugin, connection, slot, match, generation and latest request. Reuse requires the original `GameRun.restoration()` to return `true`. Reaching `WAITING` alone is insufficient. See [match lifecycle](07-match-lifecycle.md).

## Configuration, coordinates and revisions

Keep the two-line `dont-edit-this` mapping with integer `version` at the top of all managed YAML. This includes Core's six files, local maps and tutorials, template and material manifests and each AuthBridge, AuthProxy and Worker configuration.

1. `ConfigUpgrade` advances one step at a time in memory. Reject missing, noninteger, too old or unsupported future headers. Increment only after success. Preserve custom values and secrets. After all steps, atomically replace from a same-directory temporary file. Failure preserves the original. A second load must leave it unchanged. Never put credentials in examples or logs. See [configuration](../03-operations/01-configuration-reference.md) and [presentation](09-presentation-resources.md).
2. Use `PluginPaths` to separate resources and runtime paths. Read and write ordered mappings through `ConfiguredLocation` and `LocationConfig`. Use `{x, y, z, yaw, pitch}` for positions and `{x, y, z}` for vectors with at most four coordinate and two angle decimals. Avoid strings, custom parsers and Bukkit serialization. Only `lobby.location` in `config.yml` includes `world`. `LobbyReturnLocations` owns personal PDC returns.
3. Omit world names and grid offsets from every local draft, introduction and published asset. Bind the editor with zero offset. At runtime `BaseGameConfig.runtimeView` binds the target and translates X/Z once. Bingo presets and daily-only MineHunt manage separate generated dimensions.
4. Keep all of `templates/<game>/<map>/revisions/rev_<N>/` immutable. Never edit `map.yml`, `.mca` or `.schem` directly or through links. `current-revision` atomically selects matching configuration, world and assets. Use [Map Studio](../02-games/03-map-editing.md).
5. Lock the map and inspect occupancy and base revision before publication. Finish generation and geometry tests. Flush terrain and `world/entities/*.mca` or unload cleanly before `MapTemplateStore.stageRevision()`. Remount an independent copy and inspect critical blocks, entity trees and spawns. Missing chunks, failed writes or expired leases must abort without moving the pointer. See [world templates](05-world-templates-and-virtualization.md).

## Capacity and geometry

Regular tournament maps need 16 teams of four, eight paired copies or 16 exclusive lanes or restaurants. Finals need both teams at capacity. MineHunt stays outside the tournament pool.

| Gate | Required behavior |
| --- | --- |
| Startup roster or `/cc admin reload --confirm` | `FormalMapAudit` scans `games.<PascalCase>.formal-maps` with registered rosters. When empty, simulate 16 × 4 or two maximum-size finalists. Warn on missing, unpublished, invalid or small maps without blocking unrelated games. |
| Automatic selection or voting | `FormalCapacityCheck` evaluates team count, largest team, total seats and enabled physical zones. Skip insufficient maps or reject the request. Keep offline players on the roster. |
| Named map | Only an explicit registration name can override capacity. Log `WARNING explicit map override`. `auto`, team selection, `--arena` and finals `--force` grant no exception. Enforce publication, conflicts, safety, roster and game limits. |

Overflow pairs run in batches only after complete restoration. `TeamLaneVenue` can cycle through selected lanes or kitchens in team order. Emergency reuse cannot satisfy acceptance.

Each round, `SubArenaScalingPolicy` takes the first `ceil(teams × usable zones / 16)` grid zones, from one to all. Assign exclusive positions in team order. Validate every zone for `all`. Keep explicit one-based IDs in input order without renumbering. Limit preload, boundaries, mechanisms and spectator destinations to `activeSubArenas`. On resolution or admission failure, free the batch immediately.

[Admission tests](../05-validation/01-game-start-validation.md) must cover three geometries.

- HotyCodyDusky uses explicit `ceiling-offset` or the greatest relative height among basin spawns, items and meteors. For positive values round up and add 16, otherwise use 12. `HotyCodyDuskyPrepareFlow` requires `spawn.y < origin.y + effectiveCeilingOffset` and strictly above configured `safe-floor-offset`. `BasinMechanisms` copies only persistent `MARKER`, `BLOCK_DISPLAY`, `ITEM_DISPLAY`, `TEXT_DISPLAY` and `INTERACTION` trees for `elevator`, `elevator.*`, `trap.quicksand.*`, `item_spawner`, `meteor_spawner` and `furniture.lost_artifact`. Generate fresh UUIDs, retain passengers and prevent duplicates across syncs.
- TGTTOS `StartCells` requires solid support and clear feet and head space in Studio. Shuffle each bout and assign one cell per UUID. Count unique safe cells without modulo overflow.
- Test SkyWars and SkyBlockle separately. Four-player `Material.GLASS` cages need a 3 × 3 floor, a 5 × 5 outer wall three high and a solid 3 × 3 landing below. Keep glass within `clearGlassCage()` ±5. On radius 90 maps, keep walkable edges at R ≤ 87.

## Entry and tutorials

`GamePreparation.startIntroduction()` teleports before `introduce()`. `ParticipantRecovery.beforeStart()` and `WorkerPlayerRecovery` confirm arrival and ownership before `applyMode()`. If an asynchronous teleport fails, never change mode or issue gear in the lobby.

Apply the same order to initial and reconnected `FeastLesson`, `RiptideIntroductionRun` and `LaserBoxIntroductionRun` players. During `PREPARATION`, `SpectatorManager.protectViewerMode()` guards managed introduction spectators against WorldGuard lobby `game-mode` exit rules.

Multiple pairs can lease a `NON_CONSUMABLE` tutorial world. Each `LaserBoxIntroductionSession` owns admission, events and execution. Balance four lanes and share spawn occupancy. Limit damage, pickups, movement, death and cooldowns to each session's `participants()`. Releasing one pair must leave others and the shared world intact.

## Spectators, teleports and respawns

Core `SpectatorManager` and Worker roster and registry own roles. `SpectatorStateService` applies real `GameMode.SPECTATOR`. `SpectatorProtocolGateway` projects `ADVENTURE` to all clients including the viewer. Keep manual spectator mode packets and free camera intact without match access. Recheck `isGameplayParticipant` or its Worker equivalent for all actions and delayed work.

`PlayerVisibilityManager` and `WorkerVisibilityManager` recompute each direction. Viewers see invisible entrants and other viewers by preference and distance. Entrants cannot see viewers. `PlayerVisibilityPolicy` preserves team, enemy, proximity and sprint rules. Only HotyCodyDusky and ParkourTag use `ScopedLocatorBar`. Retain all online Tab entries, signed skins, names, scores, latency and order until actual disconnect.

For tracked same-world teleports of three or more blocks (`BLINK_DISTANCE_SQUARED = 9.0`), use `SpectatorProtocolGateway.teleportAsync` on Folia. Blink-Cut avoids three ticks of `lerpTo` through walls.

1. Record `Reveal` per viewer. Suppress `ENTITY_TELEPORT`, `ENTITY_POSITION_SYNC`, relative movement and velocity. Send `WrapperPlayServerDestroyEntities` at origin.
2. Capture `PlayerTrackingSnapshot` on the target thread after landing. Recheck visibility and tracking on the viewer thread before `WrapperPlayServerSpawnEntity`, metadata, equipment and head direction.
3. Release obsolete requests on replacement, dimension change, cancellation or disconnect. Never reveal hidden targets.

Use `RespawnAndSpectateTrait.restore` and `SpectatorManager.respawnParticipant` for timed returns. Keep hidden, clear velocity, teleport, then apply mode and equipment. Release spectator identity, reconcile visibility and apply `TimedPlayerGlow` last. Failed or stale callbacks must never show a player at the death site.

Clear gameplay and spectator state before gateway retirement at `EventPriority.MONITOR` with PacketEvents disconnect fallback. Match the actual connection object. Under one lock, handle replacement, entity ID recycling, `VisibilityMatrix` and pending reveals. Never call Bukkit, send packets or wait for region threads under lock. Cover scheduling refusal, retired entities, shutdown and reentry. See [spectator visibility](03-spectator-visibility-contract.md).

## Death and reconnect

Record attribution, elimination or respawn deadline exactly once before `PlayerDeathEvent` returns. Waiting until next tick loses simultaneous disconnects. Never save corpse positions for return.

Before role recovery, test `player.isDead() || player.getHealth() <= 0` in Core `GameManagerHandler.initializeOnlinePlayer` and `ParticipantRecovery` and Worker `WorkerListener`, `WorkerArrivals` and `WorkerPlayerRecovery`. Use `PlayerStateService.revive` or equivalent native respawn. Confirm the current connection is alive before teleport, mode or gear. If Folia placement is pending, retain recovery state and retry on the entity thread.

`PlayerStateService` and `SpectatorStateService` mark managed state in PDC. After match end or lost ownership, clear abnormal flight, invisibility, collision, invulnerability, effects and controls. Return to an `ADVENTURE` lobby and clear markers. Preserve unmanaged administrator `/gamemode spectator`. `SpectatorSnapshot` saves explicit persistent immunity only. Exclude Paper's temporary transfer protection. Restore only remaining effect durations.

<a id="逐游戏重连表"></a>

## Reconnection by game

The current round ledger governs reconnects. Native respawn preserves eliminations, finishes, points and deadlines. Return once after expiry. Reassess eligibility for a new round.

| Game | Category | Same-round behavior |
| --- | --- | --- |
| `DragonEggCarnival` | Timed | Preserve the deadline. Start at five seconds and add five per death up to 30. Return to the team platform and reconcile crystal rewards. |
| `LaserShowdown` | Timed | Keep the deadline tick. Restore gun and ammo in an active zone. |
| `LaserBox` | Timed | Consult separate lesson and match waits. Resume cooldown and return to the correct spawn or lane without cross-session grants. |
| `FrostbiteConquest` | Timed | Preserve wave, returns and end limits. Restore team armor and map. |
| `SkyWars` | Elimination | Death or departure after roster lock means spectating. |
| `SkyBlockle` | Elimination | Never repeat island entry, refill inventory or regain survival points. |
| `BattleBox` | Elimination | Death or combat disconnect eliminates. Otherwise return to the cage with retained state. |
| `Dodgebolt` | Elimination | Eliminated players spectate. Pause on survivor disconnect. Return to pause location and await referee arrow and game restoration. |
| `TNTRun` | Elimination | Departed or eliminated entrants spectate without triggering floors. |
| `HotyCodyDusky` | Elimination | Departure eliminates. Never restore a fish or update an old basin. |
| `ParkourTag` | Elimination | Chasers resume. Runners leave play without an invented captor. |
| `RiptideRush` | Elimination | Disconnected and eliminated entrants spectate until the next round. |
| `FrostHunter` | Elimination | During peace, resume at team spawn. After hunting begins, departure eliminates. Credit the freezer on a frozen disconnect. |
| `TGTTOS` | Continuous | Restore unfinished players and gear at the start. Finishers spectate. |
| `AceRace` | Continuous | Restore lap, checkpoint and segment gear without duplicate crossings. |
| `ParkourWarrior` | Continuous | Restore checkpoint and branch tools. Finishers spectate. |
| `CraftingFeast` | Continuous | Resume team kitchen orders and crafting. Practice stays unscored. |
| `BuildMart` | Continuous | Restore tools and flight limits for base, workspace or death hub. |
| `IAmNotARobot` | Continuous | Restore stage controls and items in the team's current room. |
| `SulfurSoccer` | Continuous | Restore positions, pearls and keeper rights for warmup, pause or penalties. |
| `FrostbiteShowdown` | Continuous | Preserve heat and round state. Credit each freeze kill once without renewing protection. |
| `Bingo` | World | Match roster and generation. Restore valid placement, card and compass without resubmitting progress. |
| `MineHunt` | World | Restore the side within DAILY grace. Hunters use valid beds or anchors. Dead runners spectate. |

## Bots and performance

Register, assign and confirm competition bot teams in cc-web. `fleet-supervisor` fetches the roster on the bot host. Use `cc-botctl` to inspect, compare, hibernate, wake or drain. Eligible idle teams can enter `HIBERNATED` between rounds. Protect finalists. Stagger disconnects after play and revoke temporary credentials by team. Test leases and commands cannot replace registration.

Run deterministic physics at 20 Hz. Send movement only after login and server teleport acknowledgment. In two-seat vehicles only the driver sends controls. Recheck after seat changes. Deduplicate votes by window and `window.revision`. Require zero `moved too quickly` events and vehicle control resets.

`VulcanBotExemptionBridge` and external CCAntiCheat trust only server-confirmed competition bots. Keep regular player checks intact. Test spectator sprint compatibility at deployment. This repository contains no such bridge. Optional plugin or hook failure must leave gameplay available.

`VoteManager` combines same-tick refreshes. `VoteMenu` redraws only open windows to avoid quadratic inventory work for 64 voters. Node clients use `detachChunkBytes` to detach large buffer slices. Reclaim unused chunks through `WorkerChunkPool` on world changes and lobby return. Track Folia JVM tickets and generations separately.

`RedisConsumerLoop` defaults to five seconds for control commands and `max(10s, block + cmd)` for blocking reads. Use jittered backoff, rate-limited warnings and reset on recovery. See [data and delivery](08-data-and-delivery.md) for team type, finals, dynamic pool and FrostbiteShowdown migrations.

<a id="八提交与发布检查清单"></a>

## Release checklist

Install Python, PyYAML, Ruff, the JDK, Maven, Node.js and [client dependencies](../../harness/protocol-client/README.md#setup-and-offline-tests). Use the toolchain in [CI](../../.github/workflows/maven.yml). Run from the root. Surefire permits upstream modules without matches. Confirm the expected test classes actually ran.

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts && ruff check scripts
git diff --check
mvn test -Dsurefire.failIfNoSpecifiedTests=false -Dtest=GameTypeEnumTest,FormalEventMapResolverTest,GamesConfigTest,ConfigUpgradeTest,LanguageResourcesTest
(cd harness/protocol-client && npm test)
```

- [ ] Test dependency direction, external compatibility, configuration ownership, untouched files on failed upgrades, repeat reloads, display catalog, documentation index, all three parsed tables and affected JUnit modules. Keep one-off scripts and sanitized evidence in `/tmp`.
- [ ] Before code delivery run `mvn -B clean verify` or target affected modules with `-pl ... -am package`. Test shared changes on Core and Worker. For packets, reflection or Folia scheduling, run isolated [visibility tests](../05-validation/02-spectator-visibility-validation.md), death-tick and hidden disconnects, stale connections, round transitions and 64-seat regression. Documentation or static checks alone require no packaging, deployment or restart.
- [ ] Close admission. Drain matches, score writes and world returns. Before every restart run `list` on Paper and Folia and `glist` on BungeeCord. Stop on missing or nonzero counts or pending work.
- [ ] Follow the [rolling upgrade](../03-operations/01-deployment-and-migration.md#rolling-upgrade) for affected servers in proxy, Worker, Core order. Replace matching AuthProxy in `plugins/`. Stage exact installed names in each Folia or Paper `plugins/update/`. Never overwrite live plugins, touch unrelated pending files or keep backup JARs in plugin directories. Confirm proxy listener, both ready slots, migrations and return routing server by server before reopening.
