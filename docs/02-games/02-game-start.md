# Start a match

Use a manual match to rehearse. Players see scores in game. An event writes each round to the official standings, and a final decides the champion.

```text
/cc game start <game> <map|auto> [all|teams...] [--arena auto|all|numbers]
/cc event start <game> [map|auto] [all|teams...] [--arena auto|all|numbers]
```

Use the [game command](01-games.md), the map's registered name and internal team names or `#ID`. Quote names with spaces in double quotes. Replace the example names below with published maps and registered teams. For regular games, omit teams or use `all` for the whole roster. Never repeat a team or combine names with `all`. Busy teams keep their current match. [MineHunt](04-daily-mode.md#minehunt) accepts only free-play queues.

## Admission

Core requires a published map, valid capacity and team counts, nonempty rosters and no conflicting reservations. IAmNotARobot requires one to four registered players per team and one lane each. Regular local games use registered seats even if players are offline. Late arrivals follow the [reconnection rules](../04-development/11-engineering-constraints-and-standards.md#reconnection-by-game).

When Core accepts a regular event, it locks the teams, player UUIDs and required copies across the countdown and all rounds. You cannot delete teams, change membership or move players during this period. Other copies on the same map remain available for manual matches and free play. Players stay in the match world through scoring, resets and reconnects between rounds. They return to the lobby after the last round or an abort.

### Remote Bingo

For manual and official games, `FormalTransferGate` groups transfers by team. At world readiness, Core counts players already on Worker as present. Players offline at that point can still join later without holding up the start. Defaults under `world-games.formal-transfer` in `config.yml` allow eight concurrent transfers, three attempts per player and 35 seconds per attempt. The wait ends after 45 seconds without progress or 240 seconds total.

1. If every expected online player arrives, start immediately.
2. When the queue finishes or time runs out, start if at least 90% arrive and every team has at least one player. Core alerts administrators and continues to transfer missing players.
3. Otherwise Core aborts with `formal-arrival-shortfall`. Players can reconnect while time remains. See [remote world games](../01-getting-started/02-world-remote-architecture.md).

## Capacity and map selection

Local games load the current published revision. Drafts have no effect. Bingo uses names from `games.Bingo.presets` in `config/games.yml`. For manual games, `auto` takes the first available map in name order. For events, `auto` or an omitted map uses `games.<PascalCase>.formal-maps`. An empty list selects all published registrations in name order. A missing or unpublished entry in an explicit list raises an error. An administrator can still name another published map directly.

| When | Capacity rule |
| --- | --- |
| Startup or `/cc admin reload --confirm` | Audit the tournament pool against registered rosters. With no roster, simulate 16 teams of four or two finalists. Missing, unpublished or undersized maps generate warnings without blocking other games. |
| Automatic selection, voting or scheduling | Filter by registered teams, largest team, total seats and active zones before planning rounds. Reject the start if no map qualifies. |
| Administrator names a map | Log any excess and allow a capacity override only. Publication, conflicts, zone validity, safety and game limits still apply. Naming teams, `--arena all`, `auto` and `--force` grant no override. |

Test regular tournament maps separately at 64 seats. Two teams cannot prove that eight paired copies or 16 team positions exist.

| Event rotation | Games |
| --- | --- |
| Play each candidate once | Regular games without another rotation |
| First candidate for three rounds | TNTRun, LaserShowdown |
| Cycle through candidates for three rounds | FrostbiteShowdown, FrostbiteConquest, FrostHunter, HotyCodyDusky, RiptideRush |
| Pair by team count | BattleBox, ParkourTag, LaserBox |

If you specify one map, fixed multi-round games reuse it. See the [integration table](../04-development/06-game-integration.md#game-integration-table).

## Arena numbers

Physical numbers start at 1. Reservations keep their numbers. Omit `--arena` for `auto`. For independent copies, `auto` and `all` allocate free copies. AceRace and ParkourWarrior can run concurrently on a single map. Use `--arena 2` for the second copy. Single arenas have only number 1.

In one match with multiple zones, `--arena` selects zones that share a clock, scores and spectator state. You cannot start a second match in unused zones of a busy instance. Events carry the selection through all rounds. Core recalculates `auto` each round and keeps explicit numbers in input order.

For TNTRun, HotyCodyDusky, FrostbiteShowdown and LaserShowdown, `auto` takes the first `ceil(teams × available zones / 16)` usable zones, between one and all. On a four-zone map with four players per team, the allocation is as follows.

| Argument | Teams | Active zones |
| --- | --- | --- |
| `--arena auto` | 1 to 4 | 1 (16 seats) |
| `--arena auto` | 5 to 8 | 1 and 2 (32 seats) |
| `--arena auto` | 9 to 12 | 1 through 3 (48 seats) |
| `--arena auto` | 13 to 16 | All four (64 seats) |
| `--arena all` | 8 | Select and validate all four |
| `--arena 2,4` | 8 | Only 2 and 4 |

```text
/cc game start tntrun example_map all --arena 1
/cc game start frostbite-showdown example_map red blue --arena all
/cc game start lasershowdown example_map all --arena 2,4
/cc event start hotycodydusky example_map red blue --arena all
/cc event start craftingfeast example_map red blue --arena 2,5
/cc game start iamnotarobot example_map red blue --arena 2,5
```

Only active zones appear in spectator menus or run floor collapse, TNT rain, laser fire, respawns and ice or fire supplies. Kills and rankings span the instance. LaserShowdown skips zones without spawns in `auto` and rejects them in explicit selections or `all`.

HotyCodyDusky can reduce the basin count so each chase includes players from at least two teams. Fish stay in their basin. All basins share time, survival bonuses and rankings. Survive a handoff for 12 points, plus 8 for passing in the final 10 seconds. Survivors gain 12 per elimination and 15 more per team wipe. The first five dense ranks earn 40, 30, 22, 15 and 10.

CraftingFeast and IAmNotARobot allocate restaurants or lanes in team order. The last two examples give red position 2 and blue position 5. Automatic selection requires enough positions. Only a named map override can cycle through positions again. Shared positions cannot pass full-capacity acceptance.

## Paired copies

BattleBox, ParkourTag and LaserBox use one copy per pair. Manual games need an even number of teams, at least two. Core pairs adjacent entries.

```text
/cc game start battlebox example_map red blue green yellow
/cc game start parkourtag example_map all
/cc game start laserbox example_map red blue --arena 3
```

Tournament rounds need `floor(teams / 2)` concurrent copies. Even fields play `min(9, teams - 1)` rounds. Odd fields play `min(9, teams)` with one bye per round. With five teams, each team meets four opponents and sits out once over five rounds.

Core draws a rotation for the first half, rounded up. For each later round, it gives the bye to the lowest scorer among teams with the fewest byes. It pairs similar records (1 per win, 0.5 per draw) and avoids rematches where possible. Teams on a bye earn no points. Online members spectate the first match and can switch with hotbar slot 3. Reconnects stay in spectator mode until the next round.

If you name a map with one copy for four teams, Core runs the matches in two batches. It waits for complete restoration and never reuses a failed, replaced or busy copy. Automatic selection excludes undersized maps. Core warms up all destinations before admitting the batch and releases its resources on any failure.

ParkourTag allows each chaser the larger of `max-chaser-times` and `ceil(team appearances / registered players)`. A solo player chases. The opposing chaser immediately earns clear points for an empty field. If neither team has runners, scoring starts immediately.

## Finals

Dodgebolt, DragonEggCarnival and SulfurSoccer require two teams. If you omit teams for an official final, Core selects the top two in the standings.

```text
/cc game start dodgebolt example_map red blue
/cc game start dragoneggcarnival example_map red blue
/cc game start sulfursoccer example_map red blue
/cc event start sulfursoccer example_map red blue
```

Both rosters must be online on Core before admission and at the end of the countdown. On failure, Core lists actual and required counts per team without holding the arena. Only `/cc finale dodgebolt start` and `start-direct` accept `--force`, with at least one online player per side. SulfurSoccer requires one to four per team.

Spectators join voluntarily with `/cc spectate`. Referees use [finals commands](../03-reference/01-commands.md#finals) to pause, resume, replay a bout, eliminate a player or declare a winner.

## Stop and undo

- To stop one instance, run `/cc game stop <game> <map> <instance> --confirm`. Supply the local copy number or the first eight characters of a remote match UUID. This stops every zone.
- To stop an event, run `/cc event stop <game>`. Repeating `/cc event start` during the event also triggers an emergency stop. Use the spectator menu to view progress. Unstarted games restore their arenas. Active games score current progress. Manual matches and free play continue.
- To remove recorded results, wait for shutdown and restoration, then run `/cc event undo --confirm`. This reverses every round and copy of the latest official registration only. Stopping alone preserves scores. See [event commands](../03-reference/01-commands.md#event-commands).
