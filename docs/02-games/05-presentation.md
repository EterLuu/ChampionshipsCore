# Scores, spectators and displays

Use the voting pool to choose which games appear on the ballot. Score weights affect the championship standings. Menus, chat, Tab entries and sidebars display the player's role without granting eligibility.

## Voting and scoring

The ballot excludes disabled games, MineHunt and the three finals. Pool edits leave `games.<PascalCase>.enabled` in `config/games.yml`, free play, manual games and direct `/cc event start` commands unchanged.

1. Run `/cc event teams import <link-or-token> --confirm` or `/cc event sync` to replace the pool with scoring games from cc-web and record the final for last. The menu follows imported or configured order. Votes determine play order.
2. Use `/cc admin vote pool` with `set`, `add`, `remove`, `sync` or `all` to [edit candidates](../03-reference/01-commands.md#voting-pool). Saved changes refresh open menus and invalidate removed votes without reversing completed reveals. The database stores the pool and Redis syncs Core instances that share it.
3. Without a saved pool, Core uses the unarchived event list or all enabled scoring games. An explicit `all` persists even during an active event until the next edit, import or sync.

In `config/rules.yml`, `voting` defaults to 90 seconds with counts hidden behind question marks for the final 15 seconds. Players can still change votes and see participation and their choice. Played games and games without published maps of sufficient capacity remain visible but disabled. The result appears 50 ticks after closing. Core breaks first-place ties randomly. Tournament bots abstain if any human team competes.

Championship scores accumulate by registration. Core flushes the write-ahead log before asynchronous database writes and leaderboard updates. Manual scores stay in the match, free play and tests have separate records, and finals decide only the champion. See [scoring and undo](../04-development/08-data-and-delivery.md#scoring-and-undo).

Enable `weighted-score.enabled` in `config.yml` for normalized game weights. Imported round multipliers take precedence over `weighted-score.round-multipliers`. Actual round order indexes the list. Later rounds beyond the list use zero. Use `/cc rank info` for weights, `/cc rank playerboard` for the top ten and `/cc rank` for your rank.

With `strict-spectator-rule` in the championship lobby, rostered players cannot switch to spectating while competing or watch other regular games before six completed rounds. Finals, free play and players with `cc.admin` or `cc.refuge` are exempt.

## Theme and chat

In `config/message.yml`, `palette` and `prefixes` define nine semantic colors, the `<brand>` gradient and prefixes such as `<prefix:cc>`. `catalog.games.<PascalCase>` supplies game names, icons and colors across menus. In `config/gui.yml`, reference shared `buttons` with `use`. Templates expand `%...%` once. Player input stays plain text.

At remote Bingo start, Core snapshots the palette, player styles, task text, controls and player list templates for Worker. Reloads affect future matches. Worker sends team colors to all clients, including spectators and reconnects.

| Context | Format |
| --- | --- |
| Match chat | `player <team> » message` |
| Daily chat | `[tag] player » message` |
| Join, quit and Tab | `[tag] player` |

Public chat preserves colors, hex colors, bold and underline for `cc.admin` or `cc.refuge` across transfers. Each Core instance consumes the shared Redis namespace's chat stream for local players and console through a separate group. Give every instance a stable, unique `redis.instance-id`. Duplicate IDs share offsets and lose messages. During Redis outages local chat continues. Worker restricts regular chat to the current match and silences the waiting area. `/teammsg` (`/tm`) stays within the current team.

## PlaceholderAPI

Replace bracketed parameters with actual values when configuring external scoreboards, Tab or holograms.

| Placeholder | Value |
| --- | --- |
| `%cc_player_points%`, `%cc_player_rank%` | Championship points and rank, or `-` if unranked |
| `%cc_player_team_name%`, `%cc_player_team_name_no_color%` | Colored and plain team name, or spectator label without a team |
| `%cc_player_team_color%`, `%cc_player_team_color_code%` | Color name and code |
| `%cc_player_team_points%`, `%cc_player_team_rank%` | Official team points and rank. Free play returns `0` and `-`. Unranked teams return `-` for rank. |
| `%leaderboard_player_[rank]%`, `%leaderboard_team_[rank]%` | Player or team at the given rank |
| `%schedule_round_total%`, `%schedule_round_points%` | Completed scoring rounds and next multiplier |
| `%schedule_round_[game]%` | Rounds played for this game |
| `%vote_can_vote_[key]%`, `%vote_vote_nums_[key]%` | Voting availability and count by configuration name |
| `%vote_player_vote%` | Player's choice |
| `%bingo_current_time%`, `%bingo_current_time_[arena]%` | Remaining time in the current or named arena |
| `%bingo_current_tasks_team%`, `%bingo_current_tasks_team_[arena]%` | Team completions |
| `%bingo_area_rank_1_[arena]%` through `%bingo_area_rank_4_[arena]%` | Top four teams and scores |

Use `%<prefix>_area_status_[arena]%` and `%<prefix>_area_timer_[arena]%` with `acerace`, `battlebox`, `bingo`, `buildmart`, `craftingfeast`, `decarnival`, `dodgebolt`, `hotycodydusky`, `lasershowdown`, `parkourtag`, `parkourwarrior`, `skyblockle`, `skywars`, `tgttos` or `tntrun`. These extensions can also expose survivors, opponents, roles, kills, checkpoints or restaurant progress. The other eight games use built-in sidebars only.

Use literal `[areaName]` for the instance you play or watch, as in `%acerace_area_timer_[areaName]%`. A map name selects that map and resolves your own copy when several run.

## Spectators

Spectators use server spectator mode and see Adventure mode on clients. They see all competitors, even invisible ones. Competitors cannot see spectators. Team, distance and sprint rules remain in force. Only HotyCodyDusky and ParkourTag enable zone locator bars.

Other viewers appear translucent with gray names. Glass hides them and gray dye restores them. Below 2 or above 32 blocks they disappear. Above 16 blocks their names disappear. The compass defaults to active players. Switch to everyone, inactive players or spectators. Heads show status, team and zone. The sidebar separates your role and original team from the team you follow.

At same-world teleports of at least three blocks, Blink-Cut removes the tracked entity and recreates it after landing with its equipment and orientation. Timed respawns remain hidden through teleport and equipment setup. Both preserve Tab entries. See the [visibility contract](../04-development/03-spectator-visibility-contract.md).

## Tab display

| Placeholder | Value |
| --- | --- |
| `%cc_tab_prefix%` | Spectator tag for outside viewers, team or free-play game tag for players |
| `%cc_tab_name_color%` | Active team color, gray for spectators and inactive players, white in the lobby |
| `%cc_tab_suffix%` | Leading space and respawn, elimination, completion or waiting status for TAB `tabsuffix`. Empty for active players and outside spectators. Worker also marks eliminated runners and waiting players. |
| `%cc_tab_footer_status%` | Championship team points or free-play game and temporary team |

All four return empty strings for `papi parse --null` or unassigned Worker players. Suffixes stay off overhead names. Core and Worker keep [temporary teams](04-daily-mode.md#records-and-papi) separate. Sort active players first, then pending respawns, eliminated or finished players, waiting players and external spectators. Inactive players retain team information. Lobby return restores previous order.

Both servers keep everyone online locally in Tab across worlds, teams, roles, invisibility and entity hiding. Disconnect removes the entry. Reconnect restores portrait, name, latency and order. Disable TAB world filters and fixed slots on both servers. Java clients render at most 80 entries. Use `/minecraft:list` for the full list.

## Sidebars

`FastBoard` selects the first applicable sidebar.

1. Match participant or spectator
2. Map Studio editor
3. Free-play lobby
4. Administrator map status in a world with a map definition
5. Championship lobby, with `boards.voting` during voting and reveal

Worker renders remote Bingo from the start manifest. All 23 games supply live native fields to [scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml), up to 15 lines without external placeholders.

| Fields | Use |
| --- | --- |
| `{lobby.round-total}`, `{lobby.round-max}`, `{lobby.round-weight}` | Played rounds, total and next multiplier |
| `{lobby.player-points}`, `{lobby.player-rank}`, `{lobby.team-points}`, `{lobby.team-rank}` | Viewer standings with `-` for absent ranks |
| `{game.map}`, `{game.status}` | Common game data |
| `{skyisland.border-distance}`, `{skyisland.teams}`, `{skyisland.alive}` | Both island games |
| `{decarnival.team}`, `{decarnival.rival}` | Show the finalist's team first, otherwise the left team first. |

Edit titles, lines, semantic colors, game templates and map overrides in `config/scoreboards.yml`. `settings.papi-fallback` defaults on for external placeholders. Built-ins work with it off. Reload with `/cc admin reload --confirm`. Invalid changes preserve the last good snapshot.
