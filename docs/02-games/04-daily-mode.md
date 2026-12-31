# Free play (DAILY)

Free play matches solos and parties to available arenas. It creates temporary teams and keeps records separate from championship standings. Tournament capacity targets and named map overrides do not apply. Set the default lobby in `config.yml` under `mode`.

## Lobby commands

| Command | Effect |
| --- | --- |
| `/cc switch daily` | Open free play without interrupting matches. |
| `/cc switch championship` | Stop matchmaking and clear queues. Active matches finish. |
| `/cc play` | Show supported games with both `enabled` and `daily.enabled` on. Stale buttons for closed queues leave your selection unchanged. |
| `/cc play leave` | Leave a queue, match or spectator session with your party. Empty instances end immediately. Worker notifies Core of the group exit. |
| `/cc play leaderboard` | Show leaders, top three, personal ranks and map times. |
| `/cc daily leave` and `/cc daily stats [game]` | Leave or view personal records through compatibility commands. |
| `/cc party invite`, `accept`, `leave`, `disband`, `info` | Manage an in-memory party. The creator leads it. |

Both lobbies support `/cc event ...` and `/cc game start ...`. Championship players and copies stay reserved through countdowns and round breaks. Matchmaking skips edits, preparation and restoration but can use other independent copies of the same map.

Any party member can switch the group's queue. One offline member pauses it. If everyone goes offline, the party dissolves. Membership locks at match start. Temporary color teams never enter the championship cache or database.

## Queue defaults

Each solo or party counts as one group. A countdown requires enough groups, enough players and a free arena. Configure limits in `config/games.yml` under `games.<PascalCase>.daily`. The first six games and their web rankings default to enabled. CraftingFeast defaults to disabled for both.

| Game | Groups required | Players | Teams | Countdown | Concurrent matches |
| --- | ---: | --- | --- | --- | --- |
| [MineHunt](#minehunt) | 1 | 2 to 16 | Two sides | 15 s | 1 |
| [Bingo](#bingo) | 2 | 2 to 16 | Up to 4 × 4 | 60 s | 1 |
| [AceRace](#acerace) | 1 | 1 to 16 | Up to 4 × 4 | 60 s | 2 per map |
| [ParkourWarrior](#parkourwarrior) | 1 | 1 to 16 | Up to 4 × 4 | 60 s | 2 per map |
| [DragonEggCarnival](#dragoneggcarnival) | 2 | 2 to 8 | Two teams of up to 4 | 60 s | 1 per map |
| [LaserShowdown](#lasershowdown) | 1 | 2 to 16 | One per player | 60 s | 1 |
| [CraftingFeast](#craftingfeast) | 2 | 2 to 16 | Up to 4 × 4 | 30 s | 1 |

Team games place larger parties first and fill gaps randomly with solos. Solo-only groups draw random teams. MineHunt can split parties to fit sides. LaserShowdown always separates players. AceRace and ParkourWarrior share terrain across copies but isolate start gates per viewer, timing, progress and visibility. See [DAILY integration](../04-development/06-game-integration.md#daily-integration).

### MineHunt

After the queue countdown, choose speedrunner, hunter or random in a second 15-second window. Reopen the menu to change your choice. No choice means random. If fewer than two remain, Core cancels and alerts the queue. Core favors explicit choices and keeps parties together where possible. It assigns roughly three hunters per runner, with one runner for two to four players and two for five to eight. Hunters freeze for the first 30 seconds. Only roster members can rejoin as players. Others can spectate.

Use `/cc daily stats minehunt` or the leaderboard for overall and side wins, hunter eliminations, hunters killed by runners and fastest dragon kills. Only rostered runners who win by killing the dragon receive a time. Hunter forfeits never qualify. Local and remote records share millisecond ordering and display `mm:ss.SSS`.

### Bingo

Vote for mode, difficulty and target lines in sequence. Each page uses `daily-vote.seconds` (15 by default). Genesis adds `genesis-seconds` for item selection. Right-click the offhand card to see victory conditions.

| Mode | Win condition |
| --- | --- |
| Points | Highest team score |
| `DOMINATION` | Claim squares first and reach the line target. |
| `SPEEDRUN` | Complete squares independently and reach the line target. |
| `QUANTITY` | Fill the entire card first. |
| Cooperative modifier | Everyone shares progress on one card. |

Difficulty sets 15, 30, 45, 60 or 90 minutes. Card layout modifiers add 10 minutes. Cooperative play always lasts 60 minutes. Remaining teammates keep progress after departures. An all-zero game has no winner. Local and web rankings track wins, lines, completed tasks and single-match highs for completions, lines and first completions.

### AceRace

[Race rules](01-games.md#acerace) govern equipment, blocks and laps. Defaults are three laps, ten minutes and `concurrent-instances: 2`. The first finish caps remaining time at 90 seconds. Game and web leaderboards show `ACERACE_FASTEST_LAP` and `ACERACE_FASTEST_THREE_LAPS` by map, revision and rules.

### ParkourWarrior

The last 30 seconds of ten minutes are sudden death. [Route and branch stars](01-games.md#parkourwarrior) use individual multipliers of 1.5 for normal, 2.5 for hard, 1.0 for easy or early exit and 0.5 for timeout. Each checkpoint and finish refreshes stars, completion and shortest time in milliseconds for game and web rankings.

### DragonEggCarnival

Preparation requires the vanilla dragon and pillar crystals on a published End map. [Equipment, crystal upgrades and the 20% damage penalty effect](01-games.md#dragoneggcarnival) follow tournament rules. Win any two of Free the End, The Next Generation and Remote Getaway. Winners each get `round-win-team-points: 1`. Rankings also track maximum dragon damage per game and first completion rates for all three goals.

### LaserShowdown

Core picks one random nonempty zone on a published map. Play lasts 15 minutes (`daily-timer: 900`) or until someone reaches 40 kills. Tied leaders share victory. All five guns retain tournament spread and reload behavior.

Choose freely during preparation and countdown, then for eight seconds after each spawn. Firing even a miss, landing a melee hit or taking valid enemy damage locks the gun and removes the compass. An open menu at expiry allows one last selection. Respawn renews the window. Reconnects and boundary returns preserve it.

Records include wins, kills per match with combat, and head hits divided by enemy hits. Count pellets individually and exclude misses and friendly fire. Without hits, show no record. Gun preference counts the final locked gun per life without a numeric ranking.

### CraftingFeast

Enable `games.CraftingFeast.enabled` and `games.CraftingFeast.daily.enabled`. A party of four still needs another group. Core balances intact parties without requiring full teams. If the largest team has fewer than four players, every restaurant slows arrivals and caps delivery batches at that team's size. The sidebar tracks orders and points. Each player's average goes to `daily_match_results`. See [restaurant rules](01-games.md#craftingfeast).

## Disconnects

A queued player can pause or leave the queue without a match role. In local games, complete native respawn before restoring the [current role](../04-development/11-engineering-constraints-and-standards.md#reconnection-by-game). Timers continue and eliminated or finished players spectate. For remote games, match UUID, slot, match and world generation before restoring a Bingo card or MineHunt side within its grace period. Results and world release require separate acknowledgments. Exit or completion frees reservations and managed state immediately. Stale transfer callbacks cannot replace lobby or later match state.

## Records and PAPI

The [database resources](../../core/core-runtime/src/main/resources/database/) define five tables.

| Table | Data |
| --- | --- |
| `daily_player_stats` | Games and wins per player and game, plus Bingo line counts, completions and best completion count |
| `daily_match_results` | Points and progress per `(matchId, uuid)` |
| `daily_player_records` | Timings by game, map, revision, rules and record type, including each runner's three fastest dragon kills |
| `daily_map_player_stats` | Cumulative `metricsJson` per player, game and map. Renames and replays deduplicate by result. |
| `daily_pkw_records` | Stars and route finishes |

One transaction covers all five. Only new result rows increment totals. Rankings keep the old complete snapshot until commit and replacement. A transient failure retries once on a fresh connection. Free play lacks a durable write-ahead log. If writes keep failing, compare logs with result rows by `matchId`. See [daily records](../04-development/08-data-and-delivery.md#daily-records).

PlaceholderAPI reads memory only. Offline and missing contexts get stable defaults. Use game-specific statistics for totals and bests.

| Context | Placeholders |
| --- | --- |
| Lobby and party | `%cc_daily_mode%`, `%cc_daily_party_leader%`, `%cc_daily_party_size%`, `%cc_daily_games%` |
| Queue | `%cc_daily_selected_game%`, `%cc_daily_queue_state%`, `%cc_daily_queue_players%`, `%cc_daily_countdown%` |
| Match | `%cc_daily_active_game%`, `%cc_daily_active_map%`, `%cc_daily_match_id%` |
| Temporary team | `%cc_player_team_name%`, `%cc_player_team_name_no_color%`, `%cc_player_team_color%`, `%cc_player_team_color_code%` |
| Standings | `%cc_player_team_points%` returns `0` and `%cc_player_team_rank%` returns `-`. `%cc_player_points%` and `%cc_player_rank%` retain championship values or `-` for no rank. |

MineHunt uses green runners and red hunters. Other teams use color names. Without a team, use `papi.spectator` or `papi.none` from `config/message.yml`. See [Tab display](05-presentation.md#tab-display).

Use `%cc_daily_lb_<board>_<rank>%`. Append `_name` or `_value` before the closing percent for one field. Boards include `wins`, `bingo_wins`, `bingo_lines`, `bingo_completed_tasks`, `bingo_max_completed`, `acerace_fastest_lap_<map>` and `acerace_fastest_three_laps_<map>`. Map tokens use lowercase and underscores. PAPI skips collisions on the same board. Menus and cc-web keep exact registered names.

Set `games.<PascalCase>.leaderboard-sync` for web sync. `boards.daily-lobby` in `config/scoreboards.yml` falls back to the built-in template. Names and icons come from `catalog.games.<PascalCase>` in `config/message.yml`. Customize `buttons.daily-game-card` and `buttons.daily-record` through [menu overrides](../03-operations/01-configuration-reference.md#menus-and-overrides).
