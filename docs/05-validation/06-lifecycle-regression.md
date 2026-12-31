# Test the match lifecycle

Start with five protocol clients to expose conflicts between copies, official rosters, daily play and reconnects. Then expand to [64 seats](01-game-start-validation.md) and two concurrent world slots. For each case record the baseline, trigger, settlement and full restoration. Keep an unrelated copy or lobby client as a control. Use the [Bingo tests](07-bingo-regression.md) for fixed cards and remote faults.

## Isolated setup

Never use production, a shared development database or live Redis. These tests alter player data, state and worlds.

1. Follow [quick start](../../README.md#quick-start) on isolated Paper with disposable MariaDB and Redis bound to loopback or a closed network. Separate data, worlds, accounts, instance IDs, Redis namespace and score logs. Disable external board sync and exclude production addresses, secrets and player data.
2. Connect `Racer01` through `Racer05`. Put the first two on `Red` with `Racer01` a substitute, the next two on `Blue` and `Racer05` on no team. Keep only those teams. Record UUIDs and membership rows. Require five Tab entries everywhere. Use ordinary `EVENT` identities for official points. Managed sessions write `testRun` scores.
3. Publish one `trial` map each for AceRace, ParkourWarrior and LaserShowdown. Give the races two copies. Let parkour players stop midway and at the finish. Give LaserShowdown four distinct zones with complete spawns. Record coordinates, timers and scoring.
4. Before each case record venue phases, roster, sessions, reservations and scores. Capture timestamps, positions, Tab, visibility and menu replies from logs, read-only probes and clients. When state is indirect, document restart, edit or queue attempts as evidence of release.
5. Use authorized administrators for controls and player accounts for queues. Wait for complete restoration to `WAITING` between cases. For same-tick races, dispatch consecutive commands in one fixture or server scheduling cycle. Hand entry only tests ordering.

## Reservations on one map

Run during the official countdown.

```text
/cc event start acerace trial Red --arena 2
/cc game start acerace trial Blue --arena 2
/cc game start acerace trial Blue --arena 3
/cc game start acerace auto Blue
```

Expect immediate reservation of Red, both members and copy 2. Reject Blue on reserved copy 2 and out-of-range copy 3. Keep Blue eligible for automatic copy 1. Require two competitors per copy, independent visibility, full Tab and an unaffected lobby client. Reject editing `trial`.

Before Red reaches `PROGRESS`, run `/cc event stop acerace`. Release copy 2 while Blue keeps its clock, players and match and finishes normally. A score registration can exist but neither match adds official points. Restart copy 2 to prove release.

## Roster protection and handoff

Start idle. Wait for each response.

```text
/cc team add Reserve green #55ff55
/cc team member add Reserve Racer05
/cc event start acerace trial Red --arena 2
/cc team member delete Red Racer01
/cc team member delete Reserve Racer05
```

Reject removal of `Racer01` and accept removal of `Racer05`. Stop the race. Once Reserve is empty, run `/cc team delete Reserve`. With only Red and Blue, send these commands in one tick.

```text
/cc event start lasershowdown trial all --arena 2,4
/cc game start acerace auto Red
```

1. Reject manual AceRace. Run three LaserShowdown rounds in zones 2 and 4 with four players, one schedule and one score registration. Leave `Racer05` in the lobby. Expect 10 seconds before round one. Between rounds show results for 10 seconds then count down five. Allow 12 seconds after entry with titles in the final five.
2. Move freely between rounds without correction. A same-world player at normal height gets one teleport at next entry. During a returnable phase disconnect `Racer01`. Tab falls to four. Reconnect and require the same seat, team, substitute flag and five Tab entries.
3. After release but before the next entry, try starting Red manually, adding `Racer05` to Blue and editing `trial`. Reject all three.
4. After the third settlement, recovery and persistence, compare admission and finish logs with [database evidence](#database-evidence). For a deterministic control, keep everyone online without kills. With four tied winners at 60 each per round and no bonuses expect 12 entries and 720 points. Otherwise apply configured rules.
5. Restart immediately. Restore the default opening preparation without old weapon selection or timer state.

## Daily and official games together

1. Run `/cc switch daily`. Queue `Racer02` and `Racer04` for ParkourWarrior with `/cc play`. With `Racer04` choose a disabled game from a stale menu or equivalent fixture. Reject it without losing the original choice or adding a queue.
2. Before countdown ends, run `/cc event start acerace trial Red --arena 2`. Reject `Racer01` from daily queues and exclude `Racer02` from daily parkour. Queue `Racer03` and `Racer05` for AceRace. Allow solo play in this fixture. Require two official racers in copy 2, two daily racers in copy 1 and one parkour player. Inspect isolated membership, visibility and timers.
3. Finish parkour with `Racer04`. Have both daily racers run `/cc play leave`. Stop the official introduction with `/cc event stop acerace`. Release both races. Expect one parkour detail, refreshed overall and map statistics and first or improved records only. Official totals stay unchanged.
4. Queue two independent parkour players together. Finish with one and withdraw the unfinished player. Require immediate settlement and only the finisher's record. Distinguish settlement start, results display, lobby return and readable records.
5. Run `/cc switch championship`. Require empty queues, released temporary teams and sessions and intact official teams and substitute flags. Repeat during active daily play and let that game finish normally.

## Controlled failures

Use [targeted JUnit tests](../04-development/02-testing.md) for deterministic delays and failures.

| Tests | Injection and expected result |
| --- | --- |
| `RoundScheduleTest` | Reorder the 10-second countdown and score registration, fail registration or restart after stop. Start once after both successes. Ignore stale callbacks. |
| `PairedGameStartTest` | Fail one warmup during another or throw during rollback. Cancel pending work, retain the first error and clean every copy. |
| `EventRoundSettlementTest` | Delay recovery after return, fail a copy or reuse a venue. Wait for every recovery, halt on failure and protect replacement sessions. |
| `ScheduleCleanupTest`, `EventUndoTest` | Change registration or release during stop, restart and undo. Release the original only. Recheck undo target and wait for release. |
| `DailyMatchWriterTest`, `DailyStatsManagerTest` | Fail the final table, replay partial details, delay commit or fail snapshot load. Roll back atomically, deduplicate and preserve old reads until commit and history after refresh. |
| `PlayerIdentityConcurrencyTest` | Exercise duplicate names across UUIDs, concurrent logins, case changes, renames and transfers. Preserve history ownership, membership and substitute flags. |

## Scaling and reconnect

Use a separate score baseline and roster. Follow [zones and seats](01-game-start-validation.md#zones-and-seats) and [grid tests](../04-development/02-testing.md#arena-and-session-tests) for all four games. With 2, 4, 5, 8, 12 and 16 four-person teams, `--arena auto` activates 1, 1, 2, 2, 3 and 4 zones respectively. Keep each team's seat spread within one and require 16 per zone at eight and twelve teams.

Reuse one `ArenaSlot` for `--arena all`, `--arena 2,4` and two-team automatic selection. Inspect `SpectateMenu`, destinations, boundaries and mechanics. Reject old clicks and warmup effects. Exercise normal settlement, abort during loading, reset during play and deregistration. Compare `ArenaSlotSessionLifecycleTest`. Require closed `GameRun`, `MatchSession` and `EventScope`, empty `activeSession` and canceled timers. Process movement once on reuse. Ignore old damage, fish and respawn callbacks. Remove deregistered copies from the manager.

Use target, teammate, opponent, external spectator and referee perspectives. Keep a vanilla manual spectator as an unmanaged control. Select one cooldown, elimination, continuous and world game from [reconnection by game](../04-development/11-engineering-constraints-and-standards.md#reconnection-by-game).

1. Disconnect before and after `PlayerDeathEvent` returns. Record kill and cooldown once. Reconnect after the deadline without restarting cooldown.
2. Leave while invisible, spectating and in introduction. Rejoin in the same round, next round and after finish. Require vanilla respawn before teleport and mode and equipment after arrival.
3. Delay prior quit, teleport and cleanup callbacks. Inspect replacement movement, collisions, interaction and [Blink-Cut](02-spectator-visibility-validation.md#blink-cut-and-respawn). Restore managed clients to a clean lobby without changing the control.

## MineHunt and slot rotation

Run MineHunt on Paper in `LOCAL` first. Use [isolated Folia and BungeeCord](../01-getting-started/02-world-remote-architecture.md) for concurrent `REMOTE` Bingo and MineHunt. Keep player sets disjoint and add spectators. Record Worker, slot, match, generation, three world UUIDs, arrivals, departures and warmup times.

| Case | Expected evidence |
| --- | --- |
| Preferences | Queue two and leave with one after menu opens. Notify the other and remove temporary teams. Queue five with a pair, reopen and change choices and leave one unset. At the default 15 seconds require two runners and three hunters. Keep the pair together. Ignore stale clicks. |
| Freeze and compass | Runners move immediately. Hunters cannot move, mine, attack or take damage for 30 seconds. After thaw, right-click to cycle. Allow one compass among inventory, hotbar and offhand. Try drops, crafting, number keys, swaps, quick move and dragging. Prevent duplication and container or crafting insertion. Isolate ender chests and preserve personal progress. |
| Dimensions | Visit Overworld, Nether and End in both slots. Inspect landing platforms, return portals, beds and anchors. Track runners across regions and target only the last exit portal across dimensions. Broadcast stronghold coordinates once per match even with prior progress and only to that slot. |
| Reconnect | Within 60 seconds restore faction and world. Afterward apply faction elimination or surrender. Dead runners spectate. Repeated hunter respawns retain one compass. Viewers and waiting players cannot interfere. Share Tab but isolate chats, entities and sidebars. |
| Outcomes | Test all runners eliminated, all hunters forfeiting, dragon kill and admin abort. Compare total and faction wins, eliminations and kills. Only dragon kills write fastest runner times. Keep the shorter in either order. Replay without doubling. Exclude official points and web sync. |
| Borders | Use [world tuning](../03-operations/01-configuration-reference.md#world-game-tuning) and `/cc admin world border` for both games. Minimum End diameter is 206. Reject 205, invalid radii and bad syntax without saving. Preserve omitted fields and current play. Apply changes to next manifest, dimension borders and new generation warmup. |
| Replacement | End and return one slot while the other runs. Replace all three UUIDs only there. Preserve other worlds, connections, entities, targets, clock and points without stalls. Reverse roles. Retire empty dimensions asynchronously without restarting the JVM. Test [abnormal restart](07-bingo-regression.md#supervisor-and-world-replacement) separately. |

## Database evidence

Use only the isolated regression database. Compare these reads before each case and after background writes. A replay can reuse `runId`. Count new rows and unique transactions. Exclude `valid = 0` and `testRun = 1` from official totals. `GameSettlement` stores `scc` in local `player_points.round`. Match logs and snapshots after each commit distinguish rounds.

```sql
SELECT id, game, runId, `order` FROM game_status ORDER BY id;

SELECT p.runId, p.game, p.area, p.uuid, COUNT(*) AS entries,
       COUNT(DISTINCT p.transactionId) AS transactions, SUM(p.points) AS points
FROM player_points p JOIN game_status s ON s.runId = p.runId AND s.game = p.game
WHERE p.valid = 1 AND p.testRun = 0
GROUP BY p.runId, p.game, p.area, p.uuid
ORDER BY p.runId, p.area, p.uuid;

SELECT m.id, m.uuid, m.username, t.name, m.isSubstitute
FROM team_members m JOIN teams t ON t.id = m.teamId ORDER BY m.id;

SELECT matchId, uuid, game, map, points, won, finishedAt
FROM daily_match_results ORDER BY finishedAt, matchId, uuid;
SELECT uuid, game, gamesPlayed, wins FROM daily_player_stats ORDER BY uuid, game;
SELECT uuid, game, map, gamesPlayed, wins FROM daily_map_player_stats ORDER BY uuid, game, map;
SELECT uuid, map, recordType, primaryValue, durationMs, matchId
FROM daily_pkw_records ORDER BY uuid, map, recordType;
```

For score lag inspect pending journal writes and registration first. For daily menus, web and PlaceholderAPI, distinguish rollback, pending publication and map alias conflicts. See [data delivery](../04-development/08-data-and-delivery.md).

## Close the run

1. Require `WAITING` everywhere. Clear roster claims, holds, active sessions, temporary teams, edit locks and timers. Inspect all five lobby clients, Tab and visibility. Reject unhandled errors, scheduling refusals and duplicate settlement.
2. Save a redacted temporary report with builds, proxy use, isolation, clients, maps, scoring, event order, round identities, database differences, failures and skips. Local evidence cannot establish cross-server or production readiness.
3. Stop test clients, servers and stores. Remove dedicated worlds, credentials and temporary logs. Follow [release criteria](../04-development/08-data-and-delivery.md#deployment-and-rollback).
