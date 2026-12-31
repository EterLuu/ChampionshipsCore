# Test match startup and arena allocation

Startup selects a published map, reserves arenas, assigns registered seats and hands them to the next round only after recovery. Use [start commands](../02-games/02-game-start.md) and the [integration table](../04-development/06-game-integration.md#game-integration-table) to exercise every entry point.

Use an isolated database and Paper server. Keep 16 teams of four registered UUIDs throughout the full test. Prepare a published 64-seat map, a smaller published map and an unpublished draft. Add a WorldGuard lobby region that sets game mode. Record the selected revision, physical IDs and any retained player or venue claims after each command.

## Capacity and selection

1. Start with an empty roster. Run `/cc admin reload --confirm` with a small roster and again with all 16 teams. `FormalMapAudit` simulates 16 teams of four only when empty. With teams present it uses actual registrations. The three finals use two teams. Expect capacity warnings without blocking unrelated games.
2. Try automatic selection, voting and explicit `auto`. Repeat after disconnecting several players. Every path must exclude drafts and undersized maps. Disconnects never reduce registered capacity.
3. Name a small published map as administrator. Require an override warning. Reject missing or unpublished maps, occupied copies, repeated zone IDs, empty zones, duplicate teams and game-specific hard limits.
4. With four teams and one paired copy, require automatic rejection. Explicit selection must run two batches. Fail restoration in the first and require the second to stop. Repeat with two positions in CraftingFeast and IAmNotARobot. Explicit selection must cycle four teams in input order over the original physical IDs.
5. Start eight LaserBox tutorial pairs together. Balance four lanes and share spawn occupancy across pairs. Keep damage and cooldowns local to each pair. End one early and require the other seven to continue.
6. Remount and inspect [arena geometry](../02-games/03-map-editing.md#arena-geometry). Require intact mechanisms in all four basins, 64 distinct safe spawns and clean removal and landing for four-player glass cages.
7. Enter and reconnect during the introduction. Require teleport before mode change and tutorial gear. Cancel teleport and make sure that the lobby receives neither mode nor gear.

## Startup cases

| Case | Pass condition |
| --- | --- |
| Parsing | `GameStartArguments`, `GameStartRules` and `GameStartService` cover 22 manual and official games. MineHunt accepts daily play only. |
| Admission | `GameAdmission` evaluates registration, state, preparation, edit locks and reservations. `ParticipantRegistry` owns participants and between-round holds. |
| Concurrent copies | Start idle copies on one map. Reject reserved, running and out-of-range numbers with distinct reasons. Automatic selection preserves accepted plans. |
| Finals | Dodgebolt, DragonEggCarnival and SulfurSoccer require two teams. Official finals default to the top two. Require all online at acceptance and countdown end. Only Dodgebolt `--force` permits one or more online per team. |
| Paired games | BattleBox, ParkourTag and LaserBox reject odd manual counts. Five official teams play five rounds with one bye each and no repeat opponents. Keep bye players spectating across reconnect and camera changes. Size ParkourTag by actual rounds and members. |
| Ordinary games | All 19 allocate seats even with everyone offline. Include the three paired games, remote Bingo and four seats per IAmNotARobot team. |
| Rotation | Exercise `EventStartSelection` with two, four, fixed and empty map pools. Freeze teams, members, maps and copies on acceptance. Inspect sequential, first-map three-round, cyclic three-round and pairing plans. |
| Handoff | Wait for countdown and score registration before first entry. Collect settlement and restoration from every parallel copy before advancing. Stop on any recovery failure. On immediate restart clear countdowns, weapon choices and hunter counts. |
| Failure and stop | Fail warmup and release only the current batch. `/cc event stop` settles started targets and preserves manual and daily matches on the same map. `/cc event undo` removes only the latest official registration after all releases. |
| Scoring | Manual scores stay in-match. Official, daily and test scores use their own records and test markers. Finals write no ordinary points. |
| Shared results | Keep fish holders and transfers local to each HotyCodyDusky zone but settle survival and tied team bonuses across the instance. Compare frozen Bingo manifest ownership on Core and Worker. |
| Cleanup | Count overlapping chunk tickets by reference. Unload only after the last release. After reset or disposal, reject old restoration, fish, supply and respawn callbacks. |

## Zones and seats

Give LaserShowdown, FrostbiteShowdown, HotyCodyDusky and TNTRun four valid zones and four registered players per team. Compare `PartitionedGridFixture` with omitted selection, `--arena auto`, `--arena all` and `--arena 2,4`. Record team and physical zone per registered player, including offline seats.

| Teams | Automatic zones | Seats by zone |
| --- | --- | --- |
| 2 | 1 | 8 |
| 4 | 1 | 16 |
| 5 | 1, 2 | 10 + 10 |
| 8 | 1, 2 | 16 + 16 |
| 12 | 1, 2, 3 | 16 + 16 + 16 |
| 16 | 1, 2, 3, 4 | 16 + 16 + 16 + 16 |

1. Require equal totals and each team in every active zone with at most one seat difference. `all` enables four. Explicit 2 and 4 keep their numbers. Compare `LaserShowdownGridTest`, `FrostbiteGridTest`, `HotyCodyDuskyGridTest` and `TNTRunGridTest`. Include four round indices across three frost zones, two solo teams in one basin and random single-zone daily LaserShowdown.
2. Empty one LaserShowdown zone of spawns. Require automatic recalculation over remaining IDs and rejection for `all` or explicit empty selection. `SpectateMenu`, warmup, items, mechanisms and boundaries must include only active zones.
3. Follow `ArenaSlotSessionLifecycleTest` for settlement, abort and immediate restart. Before reusing `ArenaSlot`, require empty `activeSession`, closed `MatchSession` and revoked `EventScope`. Old movement, warmup, respawn and timing callbacks must have no effect.

## Evidence

Run single, partial, full, paired and final cases on isolated Paper. Record spawns, instance counts, timers, tickets, fish or collision boundaries and final scores. Use [lifecycle tests](06-lifecycle-regression.md) for command contention, substitutes and database differences. Use real clients and full shared presentation for [Tab and mode packets](02-spectator-visibility-validation.md).

For migrations compare each map's boundaries, orientation, rules, overrides, publication, zone counts and coordinates. Move historical names only through explicit rename transactions. Run from the repository root.

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am clean package
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
```

Record build, map configuration, cases, failures and skips. Distinguish build, isolated runtime and official event evidence.
