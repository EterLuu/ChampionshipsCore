# Match lifecycle

A physical arena can host many matches. A map name can identify a new registration after deletion, and a UUID can identify a new connection after reconnect. Before a delayed action writes state or releases a resource, compare the original `GameRun`, request generation, and connection object. A lookup by name or UUID alone cannot establish ownership.

Use the [integration table](06-game-integration.md#game-integration-table) for topology and round rules. See [data delivery](08-data-and-delivery.md) for transactions and the score write-ahead log (WAL).

## State owners

| Owner | State and decisions |
| --- | --- |
| `GameManager` | Enabled games, typed managers, shared services, participant lookup, and spectator entry |
| `ArenaSlotManager<C, S>` | Registered maps for one game, editing rights, representative and physical copies, deregistration |
| `ScheduleManager` | Events, final requests, score registration, reservations, settlement between rounds, and undo |
| `RoundSchedule`, `PairedSchedule` | Round number, countdown, starts, progression, pairings, and opponent history |
| `EventStartSelection` | One event plan. `EventRoster` freezes team order and membership. `RoundMap` stores map, copies, and original zone selection per round. |
| `GameAdmission`, `ParticipantRegistry` | Admission tokens, rosters, and snapshots of held players for transfer or rollback |
| `ActorPresenceRegistry` | One current role and assignment per UUID |
| `ArenaSlot<C>`, `SlotLifecycle` | Persistent physical identity, projected configuration, world leases, stage, `activeSession`, and recovery |
| `SessionContext<C>` | Immutable arena, runtime configuration, execution context, roster snapshots, resolved zones, and introduction switch |
| `MatchSession<C>` | One local game, its shrinking roster, `VenueLayout`, `BoutFlow`, progress, events, and sidebar delegate |
| `ScopedEventRouter`, `EventScope` | Shared arena and world subscriptions, session handlers, `MatchProtectionTrait`, and child scopes that close on phase exit |
| `GameRun` | One admission, preparation, clock, tasks, scores, `GameSettlement`, one terminal result, and separate restoration signal |
| `RemoteBingoSlot` | Remote match identity, epoch, roster, and receipts. Worker owns gameplay and worlds. |
| `DailySession`, `TestSessionManager` | Queues, temporary teams, leases, invalidation, and separate settlement policies |
| `SpectatorManager`, `PlayerVisibilityManager` | Eligibility, managed spectators, and which players can see each other |

At start, Core selects `games.<PascalCase>.formal-maps` in `config/games.yml`, projects the published `map.yml` into the running world, and reads introductions and announcements from `config/rules.yml`. Sidebars use `config/scoreboards.yml` and the current session. Remote Bingo freezes presentation and parameters in preparation. A later reload leaves the manifest intact.

## Presence and execution mode

Read an immutable snapshot from `GameManager.presence().presenceOf(id)`.

| Presence | Disconnect behavior |
| --- | --- |
| `LOBBY_IDLE` | No match cleanup. |
| `DAILY_QUEUED` | Remove according to the individual or party rule. |
| `EDITOR` | Exit the sandbox immediately and restore the previous snapshot. |
| `COMPETITOR_ALIVE` | Apply the game's retention or elimination rule. Do not clear the seat automatically. |
| `COMPETITOR_SPECTATING` | Keep the roster and arena for an eliminated or finished competitor. Record the [sideline reason](03-spectator-visibility-contract.md#sideline-reasons). |
| `EXTERNAL_SPECTATOR` | Release ordinary viewers. Keep those eligible for reconnect, intermission, or settlement. |
| `HELD_INTERMISSION` | `SpectatorManager` protects the competitor in the previous world. `activeMatchOf` returns empty. |

Before editing, also inspect scheduled reservations and test rosters that have yet to enter an arena. Only the matching admission token can take or restore a held seat. An old callback cannot release a seat that the next round owns.

Read `flow()`, `settlement()`, and `writesSettlement()` from `GameExecutionContext`. Team presence, introductions, world, and lobby mode do not determine match type.

| `GameRunMode` | Entry and settlement |
| --- | --- |
| `GAME` | `/cc game start` computes and shows scores outside event standings. |
| `EVENT` | `/cc event start` uses score registration and the WAL. Finals decide a winner without regular points. |
| `DAILY` | `/cc play` uses temporary teams and separate daily records. |
| `TEST` | A managed test owns its results outside event standings. |
| `TEST_EVENT` | A test schedule has its own roster, registrations, history, and prepared arenas. |

Each event start gets a new `ownerSessionId`. Replaying a scoring game can reuse `scoringRunId`, but this cannot revive timers. `ScheduleManager.Registration` ties asynchronous score registration to the schedule. `formalRound(game)` returns a context only for a valid registration with a known round. Use typed `roundHistory` with that context for weapon choices and chase limits. Withdrawal or a new schedule invalidates old contexts.

For tests, match the session ID, generation, and round. For remote games, match the ID, epoch, and consecutive message sequence.

## Event progression

The schedule advances only after every copy in the same round of the same schedule reports the required signals. Each arena reports its own result and restoration. On failure, follow [stop and undo](#stop-and-undo).

```mermaid
flowchart TD
    A[Reserve roster and arenas] --> B[Countdown and score registration complete]
    B --> C[Resolve and validate zones]
    C --> D[Acquire leases and project configuration]
    D --> E[Create session and attach protection]
    E --> F[Load and open]
    F --> G[Wait for worlds, build venue, warm chunks]
    G --> H[Prepare arena and optional introduction]
    H --> I[Prepare first bout]
    I --> J[COUNTDOWN]
    J --> K[PROGRESS]
    K --> L{Last bout?}
    L -->|Restart| M[STOPPING and next bout setup]
    M --> J
    L -->|Continuous| N[Prepare next segment in PROGRESS]
    N --> L
    L -->|Yes| O[END and score journal confirmation]
    O --> P[Publish result and collect every terminal signal]
    P --> Q[Display for 200 ticks and transfer roster]
    Q --> R[Reset and release. Wait for every restoration]
    R --> S{Another round?}
    S -->|Yes| T[Wait for countdown and preparation]
    T --> C
    S -->|No| U[Close schedule and release held players]
```

If the first countdown ends without a start, inspect asynchronous registration. For a later countdown, inspect `prepareNextRound()`. If rankings appear but the schedule stalls, inspect each original `restoration()`. A visible ranking does not prove a database commit.

## Admission

1. `GameStartArguments` parses quoted arguments, `auto`, `all`, explicit teams, and `--arena`. `GameStartService` resolves names or `#ID`. Sort `all` by ascending ID and keep explicit input order. Reject duplicates, overlapping members, empty teams, busy teams, and teams under modification.
2. `GameStartRules` applies topology to the registered roster, including offline members. `TeamLimits` requires 2 to 16 teams of up to four for `FrostHunter`, `FrostbiteConquest`, and `FrostbiteShowdown`. `SulfurSoccer` and `IAmNotARobot` also cap teams at four members. Finals need two full teams online on Core. Only explicit Dodgebolt `--force` allows a reduced registered roster with at least one online member per side. Daily and test sessions also require queue or authentication readiness.
3. Manual `auto` searches by registered name without regard to case. `FormalEventMapResolver` filters undersized maps before expanding event rounds. Without a pool, paired games, Crafting Feast, and the robot course can try eligible maps in order. Hoty Cody Dusky needs an explicit pool. If an administrator names a map, inspect only that map.
4. `StartTargets` tests copy numbers, availability, reservations, and capacity. Automatic selection skips unavailable copies. Reject explicit IDs outside the range, busy, or reserved. Save physical IDs in `RoundMap.copies` and zones in `RoundMap.arenas`. Apply [`SubArenaScalingPolicy`](06-game-integration.md#copies-and-zone-scaling) during preflight and actual admission, then store resolved zones in `SessionContext`. Never switch an accepted plan to a lower copy number that later becomes free.
5. From acceptance through countdowns and intermissions, reserve teams, UUIDs, maps, and target copies. Use `hasParticipantAssignment` when arena lookup is empty. Other teams can use free, unreserved copies. Editing needs every copy idle.
6. `FinaleStart` reserves named teams immediately or takes the top two from the latest standings. Confirm venue, presence, and availability. At countdown end, compare the current final request, original venue, and players again. A late query must never replace a newer request.
7. `GameAdmission.LocalStart` rechecks registration, phase, reservations, preparation eligibility, and occupancy before applying mode, zones, and context. Register actual UUIDs with `ParticipantRegistry`, transfer held seats, and refresh spectators, visibility, and displays together. On failure, restore previous ownership and undo all provisional changes.
8. `PairedGameStart` releases a complete batch on the main thread under one score registration. Require unique complete pairs after any event bye. If one copy fails or registration changes, cancel every attempted copy, warmup, and start condition. Continue cleanup after exceptions and report both the initiating and cleanup errors.

For a named undersized map, `GameStartService` waits for the previous manual batch to restore. The event plan expands its own batches. For terrain consumed across rounds, `ScheduleWorlds` prepares a [round grid](05-world-templates-and-virtualization.md#round-grids), waits for mounting, retains the lease, and warms the next round. `StartReadiness` fails on the first preparation error. Compare the lease and generation before acting on a late warmup.

## Arena stages

Call `transitionTo` for every change. `GameStageEnum.allows` permits the edges below plus staying in the same stage. Callers control reentry. Never assign the stage field directly.

| Stage | Other permitted destinations | Work |
| --- | --- | --- |
| `WAITING` | `LOADING`, `PREPARATION`, `END` | Confirm publication, edit locks, reservations, pending preparation, and registration. |
| `LOADING` | `PREPARATION`, `END`, `WAITING` | Lease worlds, open the session, build geometry, and preload chunks. |
| `PREPARATION` | `COUNTDOWN`, `END` | Set up the venue, introductions, tutorials, roles, and spawns. |
| `COUNTDOWN` | `PROGRESS`, `STOPPING`, `END` | Distinguish first entry from a bout restart. |
| `PROGRESS` | `COUNTDOWN`, `STOPPING`, `END` | Run mechanics, timing, scoring, eligibility, and bout changes. |
| `STOPPING` | `COUNTDOWN`, `END` | Pause between bouts or settle the match. |
| `END` | `LOADING`, `WAITING` | Seal scores, show ranks, release the session, and restore the arena. |

### From lease to countdown

1. `ArenaSlot.tryStartGame` validates the factory, idle slot, context, unique teams and members, and paired constraints. `SubArenaSupport.resolve` and `validateSubArenas` run before session creation.
2. `SlotLifecycle.beginLoading` requests primary and auxiliary leases. Once configuration projection completes, `newSessionResources()` supplies the phase graph and related resources. `SessionContext` copies the roster. `SessionFactory.create` builds the session. Confirm the arena, run, open state, and paired type again. Assign `activeSession = session` and call `session.attach()`. `onAttach` installs passive `MatchProtectionTrait` protection.
3. In `LOADING`, `startGamePreparationAfterPreload()` calls `onLoading()`, `session.open()`, then `onOpen()`. The target world can still be unavailable. Never read blocks or entities in `onOpen()`. Stop if a synchronous callback aborts the match.
4. `GamePreload.begin()` waits for `worldReadiness()`. Recheck the request, run, and phase before `prepareMountedRun()` calls `session.worldsReady()`. `onWorldsReady()` and `createVenue()` fix the geometry. `ArenaChunkPreloader` warms `session.preloadLocations()` and counts references to overlapping tickets. Paired starts also wait for the batch.
5. `prepareAfterPreload()` restores online competitors from managed spectator state, disables flight, and resets basic state. `startGamePreparation()` enters `PREPARATION` and calls `session.prepareArena()`. Recheck stage and generation before the optional introduction. `GamePreparation` controls skips and calls `onIntroductionStarted()` and `onIntroductionStopped()`. `LaserBoxIntroductionSession`, `RiptideIntroductionSession`, and `FeastLesson` teach within the same match.
6. `startFormalPreparation()` calls `session.prepare()`, `flow.prepare(session)`, then `prepareBout(0)`. Standard games call `countdownToBout(index, seconds)` through `startFinalCountdown`. At zero, enter `PROGRESS` and call `onProgress(index)`. Custom games can finish selection, setup, or travel before handing over the start callback. Preparation failure aborts without scores.

At first entry without an introduction, separate preparation timer, or warmup, `GamePreparation` extends a positive countdown to at least `schedule.arena-preparation-seconds + 5` seconds (normally 17). Show only the preparation bar at first. With five seconds left, remove it, start disappearing blocks such as TGTTOS starting pads, and show one title per second. Play equal pitches for the final three seconds and a tone one octave higher at start. Later bouts use game timing. Dragon Egg Carnival waits for the dragon before its next 15-second countdown.

### Teleport before mode changes

A WorldGuard lobby `game-mode` rule can undo a mode change when a player leaves the region. Teleport first, confirm arrival on the same connection, then set mode and equipment. Apply this order to entry, recovery, and all three [tutorials](06-game-integration.md#concurrent-tutorials).

`GamePreparation.startIntroduction()` calls `teleportIntroductionParticipants` before `introduce()`. `SpectatorManager.protectViewerMode()` protects managed viewers in `PREPARATION`. `ParticipantRecovery.beforeStart()` and `WorkerPlayerRecovery` apply mode or role only at the destination.

### Bouts

Call `finishBout()` to pass control to `BoutFlow`. Single bouts and regular pairs settle directly from `PROGRESS`. `MultiBoutMatchFlow` guards session, phase, and reentry. At the end it calls `settle()`, after the winning-point display in Dodgebolt. Otherwise it increments the bout number.

Dodgebolt and Sulfur Soccer enter `STOPPING` through `intermission()`. Confirm the original run before `prepareBout(nextIndex)`. A fixed interval instead resets and calls `countdownToBout` directly. Riptide Rush stays in `PROGRESS` and calls `prepareBout(nextIndex)` with the same clock.

Keep the same session without a new admission or match-end event. `GameRun.hasStarted()` stays true once play begins, even during a later countdown. Use it to decide whether a stop withdraws or settles the match.

## Clocks and tasks

`GameRun` owns `RoundClock` and `RoundTasks`. Bind each task to the run, generation, and allowed phases. Reentering a phase cannot revive canceled work. Remove one-shot tasks before invoking them and repeating tasks on exceptions. `ParticipantCallbacks` owns respawns across stages and rechecks connection, roster, and generation. `GamePreparation` owns the final countdown.

1. Wait for both the initial `RoundPresentation` countdown (normally ten seconds) and asynchronous registration. In later rounds wait for both the intermission countdown (normally five seconds) and `prepareNextRound()`. Stop on failure or schedule replacement.
2. Use `ServerTickClock` for lap times, respawns, disappearing blocks, and potion durations. Twenty ticks equal one game second. Paper reads main-thread ticks. Folia uses a global task across regions. Use system time for network deadlines, frame budgets, and world leases.
3. Call `roundClock().start(seconds, display, end)` only in `PREPARATION` or `PROGRESS`. It displays immediately and decrements every 20 ticks. The first display can end play, zero expires immediately, and another clock can replace it. Register dependent tasks only if it returns `true`. `getTimer()` keeps the last reading after cancellation for settlement.
4. In `PROGRESS` use `eachGameTick` and `laterInGame`. For other phases or periods use `roundTasks().later` or `roundTasks().repeat` with an explicit phase set. Save the `Handle` for early cancellation. Route recovery across phases through `ParticipantRecovery`.
5. Before asynchronous work, capture immutable inputs, request identity, and `currentRunGuard()` on the original thread. Back on the target thread, confirm plugin validity, request, run, and phase. Before teleport and again on completion, confirm the original connection, arena, role, and eligibility. External calls can synchronously advance the phase. Recheck before writing and release only the current request's handles.
6. Change Paper worlds and players on the main thread. On Folia, sample position on the target entity thread and send visibility changes and packets on the viewer's thread. Finish the original request on scheduling rejection, entity retirement, or shutdown. Never block a tick or entity thread on I/O or future ticks. Combine refreshes to avoid all-player pair scans.

| Case | Timing and cleanup |
| --- | --- |
| Preparation | Dragon spawn, Laser Box lessons, and soccer warmup belong to `PREPARATION`. Soccer goal displays and restarts consume regulation time. Cancel pending kickoffs at shootout. Parkour Tag displays the full 20-second selection immediately. |
| Death and supplies | `DragonRespawns` starts at five seconds and adds five up to 30. Keep the original deadline offline. Recheck delayed crystal rewards. `LaserBoxSupplies` clears drops, displays, spawn points, and pools together. |
| Phase exit | Cancel Bingo protection and replacements, Battle Box wool tests, Parkour Tag outlines, and scans. Dodgebolt freezes the opening roster. Release platforms, colors, and victory effects independently. Register restarts and champion effects in their own phases. |
| Departure | Restore the viewer's blocks through `CountdownBlockDisappearance.releaseViewer`. Call `MovementAuthority.clear` on lobby return and Worker role release. Clear remaining exemptions on exit and shutdown. |

## Movement and frequent events

`ScopedEventRouter` binds the active run to the arena. `ActorPresenceRegistry` resolves a player's match by UUID in constant time. World-only events visit active bindings in that world. Unbind immediately on waiting, reset, or release.

`GameManagerHandler.onLobbyFall` handles lobby and intermission falls at `LOWEST`. Subscribe through `EventScope.onMove`. The router skips missing destinations and rotation-only changes. One Bukkit listener per event and priority dispatches by session. Confirm scope and binding before dispatch and participation before gameplay. Keep eliminated competitors under `MatchProtectionTrait`. Use `phaseEvents(stage)` for listeners that expire on phase exit.

Return early for unrelated matches, worlds, stages, or roles. Compare block positions only for mechanics that need block changes. Finish lines require continuous movement. Visit relevant participants only. Deduplicate delayed actions and clear the index between matches.

Cache immutable recipes, keys, and templates for the life of their configuration. Copy mutable items and locations as needed. Refresh rankings from one snapshot. Use immutable snapshots or concurrent structures in `AsyncChatEvent`, prelogin, and asynchronous callbacks. Confirm the thread at every `thenApply`, `thenCompose`, and `whenComplete`.

- `SkyIslandBorder` sends particles by distance on the server thread.
- `TNTRunFloorTracker` uses `TNTRunBlockProbe` only on loaded chunks.
- `TNTRunRain` keeps one asynchronous sampler and one main-thread tracker per batch. Sample only position and boundary snapshots. Compare arena, generation, and batch on the main thread before spawning. Release old entities at batch changes.

After changes, compare tick costs, queued tasks, and game behavior over multiple rounds with 64 players or equivalent load.

## Login and recovery

`PlayerListener` consumes a single-use `PendingLogins` entry for the exact connection. After `PlayerManager.acceptIdentity`, regular players enter `GameManager.initializeOnlinePlayer(Player)`. Test bots wait for AuthBridge to confirm AuthMe before temporary identity setup. Reject missing, expired, revoked, superseded, or conflicting records. Startup uses the same player entry point for existing connections.

`GameManagerHandler` resolves held players, external spectators, competitors, then lobby players in that order. Preserve the return policy of unmanaged administrator spectators. `ArenaSlot.handlePlayerJoin(Player)` and `handleSpectatorJoin(Player)` accept only the admitted current connection. Avoid independent game join listeners and synthetic reconnect events. Delayed recipes and state updates must confirm arena ownership again.

On quit, preserve any newer prelogin for the same UUID. Before asynchronous callbacks, compare plugin, listener, connection, and match. See [managed authentication](10-bingo-development.md#managed-sessions-and-rounds).

### Death on disconnect

1. Before `PlayerDeathEvent` returns, record attribution, elimination, or the respawn deadline synchronously and only once. Never defer first accounting to the next tick.
2. On exit, save a valid return point away from the death coordinates. Retire the old connection through the visibility gateway last.
3. On Core login or Worker arrival, test `player.isDead() || player.getHealth() <= 0`. Finish native respawn first. Confirm life, connection, and ownership again.
4. If the round continues, keep its [deadline and elimination decision](11-engineering-constraints-and-standards.md#reconnection-by-game). Stay hidden, clear velocity, teleport, apply mode and equipment, then restore visibility.
5. If the round ended, look for a new assignment first. Without one, clear flight, invisibility, invulnerability, and managed flags before lobby return. Preserve manual administrator spectating.

`ParticipantRecovery` handles introductions, reconnects, respawn, settlement waits, and departures. `GameAudience` chooses message and sound recipients. `GameTimerBar` follows the current connection. Preserve permitted roster and recovery state on disconnect. Only a permanent voluntary departure from a multi-team instance calls `removeRuntimePlayers`. Release personal progress and visual resources in `onRuntimePlayerRemoved` before deciding whether the remaining roster can finish.

Use `isGameplayParticipant` at every gameplay entry. Health, items, client mode, and team cannot establish eligibility. Server spectators use `GameMode.SPECTATOR` and clients see `ADVENTURE`. Competitors cannot see spectator entities. Spectators see invisible competitors and other viewers according to preference and distance. Keep all online profiles and signed skins in Tab until actual disconnect. Manual `/gamemode spectator` does not join a session. `PlayerVisibilityManager` recomputes both directions on reconnect, spectator changes, handoff, respawn, and exit. See [visibility](03-spectator-visibility-contract.md).

## Settlement and release

`GameRun.result()` reports a single terminal result. `GameRun.restoration()` reports roster release and physical recovery. Late subscribers can read both. Before reuse or progression, require `true` from the original restoration. A slot can reach `WAITING` before it is safe to reuse.

| Result | Event behavior |
| --- | --- |
| `FINISHED` | Accept only current results and record completed copies and pair outcomes. |
| `WITHDRAWN` | Skip points and draws for a pre-start withdrawal. Wait for restoration and fail the round if it fails. |
| `ABORTED` | Stop round progression and release the remaining schedule resources. |
| `FAILED` | Preserve the cause, stop progression, and clean up. |

### Publish results

1. `MatchSession.settle()` rejects stale, reentrant, and duplicate calls. Calculate final points in `beforeSettlement()` while active. Recheck before `slot.settle(this, result(), this::publishResult)`. `GameSettlement.begin` enters `END` and unregisters participant callbacks. The arena runs `onSettlementStarted()` and `settleLocalGame`.
2. `GameSettlement.submit` seals `RunScores`. Regular event scoring enters `JOURNALING` until `FileChannel.force(true)` flushes the full WAL batch. A rejected flush fails and releases the run. After success, return to the main thread and recheck run, generation, and stage. Nonpersistent games go to display directly. Remote Bingo uses its persisted result.
3. Call `publishResult()` before `SingleGameEndEvent` or `TeamGameEndEvent`. Both expose `getArenaSlot()`. Only then report `FINISHED`. Confirm database completion separately.
4. `RoundSchedule` collects results by `GameRun` for every admitted copy in the batch. Empty batches, duplicates, stale results, and invalid registrations cannot pass. `PairedSchedule` records winners. Any failed, aborted, or withdrawn test copy ends its managed round.
5. `EventRoundSettlement` retains the run and generation. Show results for 200 ticks in each regular event round, including Riptide Rush. Eliminated players stay managed spectators. Survivors fly in adventure mode. Release every copy even if one throws synchronously, then wait for all restorations.

During intermission, local competitors become managed spectators and can move in the original world. Keep their position above the minimum height. After cross-world reconnect or a void fall, use the waiting point. Retain occupied worlds. Frost games remove temporary entities and state. Sky games restore terrain snapshots. On completion or abort, release held players, routes, clocks, plans, and registration.

### Restore the slot

1. `GameSettlement.release` enters `RELEASING`, stops presentation, and calls `onPostGameSettlement(nextEventRound)` while the roster remains readable. `releaseRun` releases players or hands them to intermission before `resetGame()`.
2. Unbind events, invalidate player callbacks, restore default zones, and cancel introductions and countdowns. Only after world readiness can `ArenaSlot.resetArea()` call `session.resetArena()`. Skip terrain reset during a pending mount. In `finally`, clear timer bars and call `releaseSession()` even after a reset error.
3. Save the previous session. Assign `activeSession = null`, call `detachGraph()`, then `previous.close()`. `ResourceCleanup` closes events, phases, clock, and timer bar before `onClose()`. Closing twice has no effect. Closing an attached session requests abort and reset. Drop old references from menus, tasks, and caches.
4. `GameMapLifecycle` tracks recovery. `finishRelease` installs a fresh idle run. Release only matching original leases after recovery completes. Other leases or intermission can keep a world loaded. Retry a failed restoration only on the idle run left by that release.

## Stop and undo

Capture the original runs before removing schedule ownership. Before each release, compare the run, game, event mode, and phase.

Use `/cc game stop <game> <map> <instance> --confirm` for one stoppable, unique instance. Use a one-based local copy or the first eight characters of a remote UUID. A zone within a match cannot stop separately.

On the server thread, `GameManager.stopGameInstance` rechecks the original target. Before first play, `withdrawBeforeStart()` withdraws without points. After play starts, `endGame()` settles and sends end events even during a restart countdown. Keep `endGameFinally()` for emergencies. Remote stops wait for their target result. The schedule decides whether other rounds can continue.

| Operation | Required outcome |
| --- | --- |
| Cancel before start or fail preparation | Release reservations, tickets, zones, and provisional modes. Ignore late warmups. Award no points. |
| `/cc event stop <game>` | `FormalArenas.stop()` settles started copies and restores pending ones. Track asynchronous recovery after command return. Preserve unrelated manual and daily matches. |
| Failed round or forced abort | `FormalArenas.abort()` blocks further scoring and progression. Use undo for committed points. |
| Reset or roster import | `ScheduleManager` excludes concurrent edits, starts, and undo. Distinguish reset, substitutions, new events, and score reversal. |

`/cc event undo --confirm` reverses every round and copy under the latest event registration. `EventUndo` finds that registration, stops play on the main thread, and waits for release. Stop if restoration fails or the plugin unloads before authorization. In one locked transaction, match game, status row ID, and `scoringRunId`. Invalidate pending transaction IDs and event points. After commit, clear the local WAL and report the result. Replay after a crash between commit and cleanup cannot restore reversed scores. See [scoring and undo](08-data-and-delivery.md#scoring-and-undo).

## Reload and shutdown

Only run `/cc admin reload --confirm` while idle. `AdminReloadSubCommand` rejects active map editors and overlapping reloads. It waits for managed test cleanup. Reload stops the schedule and aborts active arenas without event points or completion events. Parse errors keep the previous configuration snapshot. Stopped matches stay stopped.

`GameManager.hotReload` compares loaded and enabled games. Reuse idle slots, mounted worlds, and shared routing where possible. Never reuse a closed session or its bindings. `GameHotReload` deduplicates by configuration object identity to avoid rereading a configuration shared with an active copy. Preserve disabled games that the editor loaded separately.

Invalidate the previous generation before ending requests. Wait for local restoration and all remote stops before unloading disabled games. Keep recovery tasks alive. Roll back partial registration on load failure. If cleanup also fails, preserve traceable ownership and report both errors. Inspect counts for reuse, reset, load, unload, and failure.

Restart for [startup-only configuration](../03-operations/01-configuration-reference.md#apply-changes), including database, Redis, remote execution, Worker routing, and daily copy counts for Ace Race and Parkour Warrior. For each new key, document reload behavior and test change detection.

Trace listeners, timers, menus, connections, Redis consumers, pools, and caches through creation, completion, exit, reload, and shutdown. Make registration safe to repeat. Unregister before replacement. Closing an old window releases only its callbacks. Remove strong `Player` references after disconnect, window close, and disable. After repeated reloads, one event must trigger one action. Shutdown must leave no callbacks.

## Remote matches

`RemoteWorldManager` tracks admission and recovery by Worker and game slot. One slot can start while another releases. For shared changes, compare Core, Worker, common modules, and both sets of defaults. See [world architecture](../01-getting-started/02-world-remote-architecture.md).

### Ordering and scores

Register a unique Bingo run before asynchronous persistence. Send the manifest and `PREPARE` in order. Cancel a reservation directly only if `PREPARE` definitely never left Core. Otherwise track it through release. Core subscribes by namespace and matches source, owner, match, epoch, and consecutive sequence.

Worker journals events in order to the local outbox before delivery. Retry temporary disk failures up to four times with the same ID and sequence. On persistent failure stop only that match and record the failed sequence. Once the final release event is reserved, reject new events and wait for earlier writes. `RemoteWorldInbox` retries SQL acknowledgment independently from applied gameplay.

Local `BingoRound`, Worker, and Core replay use `BingoScoringEngine`. `BingoTeamAdapter` maps negative daily team IDs to match scoring IDs. [Awards](10-bingo-development.md#scoring-and-records) depend on the frozen roster, logical square, and completion tick. In `SETTLING` compare the result digest and final completion sequence and await the same WAL batch. Heartbeat deadlines apply only during countdown and play.

### Arrival and play

On `READY`, enter `ROUTING` and start the required arrival timer. Both sides use `MatchManifest.requiresArrival`. For daily departures, write removal to the ordered command stream before confirming remaining seats. A transfer request alone cannot establish arrival.

| Worker component | Responsibility |
| --- | --- |
| `WorkerManifestValidation`, `WorkerWorldController` | Validate the snapshot and manage dimensions, borders, and world rules by phase. |
| `WorkerMatchSession`, `WorkerRoster` | Coordinate state and recovery. Keep admitted role snapshots. |
| `WorkerArrivals`, `WorkerPlayerRecovery` | Register arrival after placement. Manage offline return points, respawn, and reconnect. Clear them on role release. |
| `WorkerPreparation`, `WorkerPreparationEffects` | Own the current introduction, preparation clock, spread continuation, countdown, scheduling, and player operations. Invalidate global and entity callbacks on phase change or close. Recheck the request before submitting a teleport on the entity thread. |
| `WorkerMatchClock` | Handle play time, PvP protection, task changes, and countdown bars. |
| `WorkerTeamProjection` | Send colors through PacketEvents on each viewer's thread. Folia cannot directly update the main scoreboard teams. Resend on reconnect and withdraw on exit. Authorize team chat from the roster. |
| `WorkerTravel`, `WorkerSpectatorTeleports` | Bind spectator teleports to original connections and role snapshots. |
| `WorkerBoard.finish`, `WorkerEvents` | Freeze results, assign sequence numbers through the session, and enqueue in order. Protect spectators during display and stop scoring. |

`WorkerProgress` samples on the entity thread. Match connection, role snapshot, real game mode, and task. Serialize counters and task changes under the session lock so completions and messages precede settlement. Rebuild `BingoRound.LayoutProgress` and Worker task state after replacements. Retain cumulative event counts. Both sides use `BingoBlockActions` for short-lived brush and campfire interactions by player and world. Clear them on exit.

`WorkerCards` owns team, spectator summary, and personal map views and their item bindings. Publish only after all views succeed. On failure unload new renderers and retry every missing view. `WorkerSidebar` builds immutable frames per viewer and sends them through `SharedSidebar`. Both read frozen inputs and results without keeping independent score or eligibility state.

### Return and release

`WorkerDeparture` clears state, routes returns, and handles intermission. `WorkerRelease` keeps one release identity across retries in every mode. Clear state and wait for actual departure. Once Core accepts logins, `RemoteWorldLobby` renews the heartbeat. `WorkerReturnRouter` reads readiness in batches and confirms the current connection before each transfer.

`WorkerRoundHandoff` joins adjacent event rounds. A matching abort on either side interrupts it. The previous release receipt identifies the successor and epoch. On cleanup failure, use full departure to protect the reservation. `WorkerMatchJournal` saves claims before world changes. After restart, replay pending events before recovering claims.

For routine rotation, compare all three new dimension UUIDs with the old set. Send `RELEASED` only when the sets are disjoint. `FINISHED` and `ABORTED` indicate a terminal match. Only `RELEASED` frees the slot. See [Bingo release](10-bingo-development.md#remote-commit-and-release) and the [failure matrix](../05-validation/07-bingo-regression.md#failure-matrix).

## Diagnose a stalled match

1. Identify game, map, physical copy, mode, round, and schedule generation. For scoring, include registration UUID. For reconnects, identify the connection. Omit secrets and session tokens.
2. Trace plan acceptance, admission, current run, terminal result, and restoration. Record WAL confirmation, cache publication, and database commit separately.
3. In isolation, keep an unrelated team or copy active. Deliver an old callback after a new start. Compare roster, clock, world, visibility, and scores for both matches.
4. For packet, reflection, or Folia region changes, test on the target native server. Record [lifecycle](../05-validation/06-lifecycle-regression.md) and [visibility](../05-validation/02-spectator-visibility-validation.md) coverage.
