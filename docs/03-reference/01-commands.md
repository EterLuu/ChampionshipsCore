# Command reference

Run `/cc` or `/cc help` to list commands you can use. A partial command such as `/cc event` shows help at that level. Angle brackets mark required arguments and square brackets mark optional ones. Replace sample names with existing teams, players, and maps.

| Permission | Default | Access |
| --- | --- | --- |
| `cc.player` | None | Lobby, voting, spectators, standings, rules, daily play, parties |
| `cc.admin` | Operators | Player features plus teams, matches, events, maps, worlds, and mutes |
| `cc.test` | None | Rebuild teams with online test bots. Administrators also have this action. |
| `cc.test.automation` | None | Test sessions and `--json` control |
| `cc.refuge` | None | Let referees or substitutes on a team watch under strict spectator rules. |

Grant `cc.player` to competitors and `cc.admin` to event staff. Assign `cc.refuge` separately as needed. Automation requires its own permission even for administrators and the console. Neither permissions nor operator status bypass `test.enabled`. Core and Worker disable tests by default.

## Command arguments

Use [game tokens](../02-games/01-games.md) or configuration names. Core ignores case, hyphens, and underscores, so `tntrun` and `TNTRun` match. Use internal team names. Prefer lowercase letters, digits, and underscores for teams, maps, and blueprints. Quote arguments that contain spaces with double quotes.

Only a player can supply a location, facing, or WorldEdit selection. Before a `--confirm` command, inspect the target. These commands can stop matches, change data, or replace rosters. Never put them in an automatic retry loop.

## Player commands

| Command | Action |
| --- | --- |
| `/cc spawn` | Return to the lobby. |
| `/cc rules [game]` | Show rules. Without a game, try the current match, spectator target, then daily queue. The console must name a game. |
| `/cc vote [game]` | Open the ballot or vote directly. |
| `/cc spectate` | Open the match list or current spectator controls. |
| `/cc spectate <game> <arena> [instance]` | Watch an instance. The default is the first available copy. |
| `/cc spectate leave` | Stop watching and return to the lobby, including remote Bingo and MineHunt. |
| `/cc rank playerboard` | Show the top ten players by total points. |
| `/cc rank teamboard` | Show team totals. |
| `/cc rank info` | Show current game weights. |
| `/cc rank recap` | Replay the last results and standings. |
| `/cc play` | Open daily play. |
| `/cc play join <game>` | Join a queue. |
| `/cc play leave` | Leave a daily queue, match, or spectator session. |
| `/cc play leaderboard` | View daily rankings. |
| `/cc party <invite\|accept\|leave\|disband\|info> [player]` | Manage a temporary party. |
| `/cc daily <leave\|stats> [game]` | Leave daily play or display personal statistics. |

Voting opens when staff start it. Only unplayed scoring games in the [pool](../02-games/05-presentation.md#voting-and-scoring) qualify. MineHunt, finals, and voters with `cc.admin` are excluded.

`/cc play leave` applies only to [daily play](../02-games/04-daily-mode.md). Competitors cannot leave a match with `/cc spectate leave`. Worker offers Tab completion for both leave commands. Spectators can also right-click the exit item (red dye in hotbar slot six by default) or click it in inventory. Return to Core for other player commands.

## Teams

With `cc.admin`, run `/cc team` to manage teams, online status, offline and online members, and group teleports. To move a player, select the online player and then a team. Confirm any transfer from an existing team. Core moves the player in one transaction and preserves substitute status.

| Command | Action |
| --- | --- |
| `/cc team add <team> <color> <rgb>` | Create a team. |
| `/cc team delete <team>` | Delete the team and its memberships. |
| `/cc team member add <team> <player>` | Add one member. |
| `/cc team member delete <team> <player>` | Remove one member. |
| `/cc team list` | List teams. |
| `/cc team info <team>` | Show members. |
| `/cc team tphere <team\|all>` | Bring online members to you. Players only. |
| `/cc team test --confirm` | Replace all teams and erase old scores in an isolated test. |

Choose a unique team name, an unused wool color, and a six-digit RGB code for chat and team displays.

```text
/cc team add red_rabbits red #ff5555
/cc team add aqua_axolotls light_blue #55ffff
/cc team member add red_rabbits Steve
/cc team member add red_rabbits Alex
```

The wool colors are listed below.

```text
white orange magenta light_blue yellow lime pink gray
light_gray cyan purple blue brown green red black
```

One player can join one team, up to `team.max-members`. Online players use their connection UUID. For offline members, `identity.mode` selects `OFFLINE` (derive from name) or `PROFILE_UUID` (query `identity.profile-api-base-url`). If a profile is missing, invalid, unreachable, or conflicts with an existing UUID, the operation fails without fallback. See [player identity](../04-development/04-player-uuid-contract.md). Inspect `/cc team info <team>`, colors, chat, and sidebars after setup.

From acceptance through release, an event locks the participating teams and members. This covers countdowns, breaks, and disconnects. You cannot delete those teams or add, remove, or transfer their members. Other teams remain editable.

Never rebuild test teams on an event server. In isolation, connect `autobot00` through `autobot63` before `/cc team test --confirm`. It creates `test01` through `test16` with four members each. You can then run a manual match.

## Start a match

```text
/cc game start <game> <map|auto> [all|teams...] [--arena auto|all|ids]
/cc event start <game> [map|auto] [all|teams...] [--arena auto|all|ids]
```

The first starts a manual match outside event standings. The second registers rounds and scores. The 22 eligible games share these entry points. [MineHunt](../02-games/04-daily-mode.md#minehunt) runs only in daily play.

- `auto` skips maps without capacity. An omitted event map uses `games.<PascalCase>.formal-maps`. An explicit map can exceed capacity but cannot take an occupied instance.
- `all` uses registered teams. This is the event default except for finals, which take the top two teams. Regular matches use the roster even with offline members. [Finals](#finals) have attendance requirements.
- Manual paired games require an even team count and pair in input order. Events can give an odd team a bye each round.
- Starting a match does not add the administrator to the roster. Use `/cc spectate` to watch.

`--arena` defaults to `auto`. IDs start at one and use comma separators. Ace Race and Battle Box select independent copies. TNT Run, Hoty Cody Dusky, Frostbite Showdown, and Laser Showdown select zones with one clock and one result.

| Selection | Teams of four | Active zones on a four-zone map |
| --- | --- | --- |
| `auto` | 1 to 4 | 1 |
| `auto` | 5 to 8 | 1, 2 |
| `auto` | 9 to 12 | 1, 2, 3 |
| `auto` | 13 to 16 | All four |
| `all` | 8 | All four. An unavailable zone blocks the start. |
| `2,4` | 8 | 2 and 4 |

Hoty Cody Dusky can reduce the count so that each basin has players from at least two teams. Crafting Feast and I am not a ROBOT assign one restaurant or lane per team in order. See [match starts](../02-games/02-game-start.md).

## Control a match

| Command | Action |
| --- | --- |
| `/cc game stop <game> <arena> <instance> --confirm` | Settle a running instance at current progress or withdraw a pending one. |
| `/cc admin match skip-intro` | Skip the current event introduction. |
| `/cc admin match skip-countdown` | Skip the event countdown. Schedule countdowns take priority. |
| `/cc admin match timer set <seconds>` | Set remaining phase time, including zero. |
| `/cc admin match end-round --confirm` | End the current event round now. |
| `/cc switch [championship\|daily]` | Select a lobby mode or toggle between them. |

Core logs `/cc admin match` actions. They affect only the running event. Core blocks `/tick rate` and `/tick sprint` during events, voting, or while competition bots are online.

Use Tab to select a local copy number starting at one or the first eight characters of a remote match UUID. You cannot stop a single zone of a shared match.

On Worker, administrators can complete `/cc world reload`, game names, and `--confirm` with Tab. Use `/cc game stop bingo --confirm` or `/cc game stop minehunt --confirm`. Omit the game only if one match runs or you are in the target match. With both slots active, the console must specify one.

## Server administration

| Command | Action |
| --- | --- |
| `/cc admin reload --confirm` | Stop active schedules and reload while idle. |
| `/cc admin reload minehunt` | Refresh borders and generation radii for later worlds. |
| `/cc admin set-max-player <count>` | Set the online limit. |
| `/cc admin teleport <team\|gameplayers\|spectators>` | Bring one team, online roster members, or spectators to you. |
| `/cc admin visibility [player]` | Inspect visibility and exit reason. The console must name a player. |
| `/cc admin sudo <team\|all> <command...>` | Run a command as online team members or everyone online, including staff and spectators. |
| `/cc admin mute <player> [reason...]` | Block public chat indefinitely. |
| `/cc admin tempmute <player> <duration> [reason...]` | Use `s`, `m`, `h`, `d`, `w`, or combinations such as `1h30m`. |
| `/cc admin unmute <player>` | Restore public chat. |

Database, Redis, remote modes, and some copy counts need a [restart](../04-development/07-match-lifecycle.md#reload-and-shutdown). After reload, resolve missing, unpublished, and undersized map warnings.

Mutes apply to offline players too. Each new mute replaces the previous one. UUID records survive restarts and expire even while the player is offline. Mutes block local and remote public chat but leave `/teammsg` available.

### Voting pool

| Command | Action |
| --- | --- |
| `/cc admin vote start` | Open voting for `voting.duration-seconds`, normally 90 seconds. |
| `/cc admin vote end` | End early and announce results. |
| `/cc admin vote pool [list]` | Inspect eligibility, played games, capacity issues, and the selected final. |
| `/cc admin vote pool set <game> [games...]` | Replace the pool in order and remove duplicates. |
| `/cc admin vote pool add <game> [games...]` | Append games. |
| `/cc admin vote pool remove <game> [games...]` | Remove games and votes. Keep at least one game. |
| `/cc admin vote pool sync` | Restore the loaded unarchived event pool without changing rosters. |
| `/cc admin vote pool all` | Allow all enabled scoring games. |

For example, run `/cc admin vote pool set tntrun laserbox riptide`. Removing from an open pool saves the remaining games as an explicit list.

### Worlds

| Command | Action |
| --- | --- |
| `/cc admin world list` | List loaded worlds and unloaded directories. |
| `/cc admin world create <world> [normal\|nether\|the_end]` | Create or load a world. The default is the Overworld. |
| `/cc admin world rename <old> <new> [normal\|nether\|the_end]` | Rename a standalone world. Specify the original environment for unloaded worlds. |
| `/cc admin world delete <world> confirm` | Permanently delete a standalone world without map references. |
| `/cc admin world teleport <world>` | Load and teleport. Alias `/cc world tp <world>`. |
| `/cc admin world unload <world>` | Save and unload without deleting files. |
| `/cc admin world border <bingo\|minehunt> <overworld> [nether] [end] [overworld-radius] [nether-radius] [end-radius]` | Set future diameters and generation radii in blocks. |

Use letters, digits, underscores, and hyphens. Core protects the lobby, managed worlds, and map references from deletion even if Tab lists them. Rename a map with `/cc map rename`. See [world game tuning](../03-operations/01-configuration-reference.md#world-game-tuning). After changing Worker configuration, use `/cc world reload`.

Only the Core console can run `/cc admin map-install <game> <map> <directory> [--publish] [--replace-draft]`. Read the [directory and draft rules](../02-games/03-map-editing.md#agent-workflow) first.

### Automated sessions

Use only an isolated environment. Sessions write to the current database, Redis, worlds, and event logs. Competition bots use [cc-botctl](../../harness/protocol-client/README.md#competition-supervisor) without test mode.

| Command | Action |
| --- | --- |
| `/cc game test single start <game> <map> [profile] [difficulty] [remix]` | Open one match. Only Bingo uses difficulty and remix. |
| `/cc game test event start <event-profile> [difficulty] [remix]` | Open a schedule. Overrides apply across rounds. |
| `/cc game test observe start [count] [prefix] [start-index]` | Authenticate connections without teams or matches. Defaults are 64, `autobot`, and 0. |
| `/cc game test lease <signed-token\|web>` | Register a lease or request missing bot leases from cc-web. |
| `/cc game test status` | Inspect session, roster, temporary teams, and round. |
| `/cc game test run` | Start after every seat is ready. |
| `/cc game test join <team-number>` | Replace a bot during preparation. |
| `/cc game test leave` | Return your seat during preparation. |
| `/cc game test spectate [leave]` | Watch or stop watching without taking a seat. |
| `/cc game test stop --confirm` | Stop play and wait for arena recovery before clearing temporary identities and teams. |
| `/cc game test --json <operation>` | Use the [automation protocol](../06-unattended-testing/01-game-test-research.md#managed-commands). |

Core matches a [signed lease](../03-operations/01-configuration-reference.md#signing-keys) against the connection UUID, AuthMe login, and proxy profile. A disconnect during preparation clears readiness. Reauthenticate after reconnect and renew the lease when an administrator returns a seat. Used leases persist under `plugins/ChampionshipsCore/state/test/` across reloads, restarts, and stops. They cannot run twice.

The roster freezes at start. Session points stay outside event standings, undo, and archives. For remote Bingo, wait for world release. A failed cleanup keeps ownership. Resolve the fault and repeat the stop for the same session.

## Map Studio

All commands require `cc.admin`. The editor holds the map lock. The console can use rows marked “Either.” Use the [sandbox](../02-games/03-map-editing.md) and leave published directories untouched.

| Command | Caller | Action |
| --- | --- | --- |
| `/cc map` | Player | Open the 21-game list or the owner's inspector. Visiting staff can join or observe. |
| `/cc map edit <game> [map]` | Player | List maps or resume the target draft in a sandbox. |
| `/cc map create <game> <map> [--clone <source> \| --from-world <directory>]` | Either | Register a map, clone within the game, or copy unloaded terrain. |
| `/cc map save` | Editor | Save and stay. Alias `/cc map draft save`. |
| `/cc map publish [--stay]` | Editor | Validate and publish. Leave unless `--stay` applies. |
| `/cc map exit` | Sandbox staff | The owner saves and ends the session. Others return to the lobby. |
| `/cc map tool` | Editor | Restore missing tools. |
| `/cc map discard` | Editor | Delete the draft immediately and exit. |
| `/cc map discard <game> <map>` | Either | Delete the draft. Alias `/cc map draft discard <game> <map>`. |
| `/cc map rollback <game> <map>` | Either | [Restore the previous revision](../02-games/03-map-editing.md#import-rollback-and-rename). |
| `/cc map import <game> <map> <directory>` | Either | Overwrite draft terrain from an unloaded world. |
| `/cc map rename <game> <old> <new>` | Either | Move templates, configuration, and historical results. |
| `/cc map upgrade-world <game> <map> [--dry-run]` | Either | Inspect or convert one map. |
| `/cc map upgrade-world --all [--dry-run]` | Either | Process all published maps in sequence, including tutorials. |

New matches see changes only after publication. You cannot discard another editor's active draft. Discarding an unpublished map removes its registration. To [rename a map](../04-development/05-world-templates-and-virtualization.md#map-renames), close all edits, free the map, and finish events for that game. Bingo and MineHunt use `config/games.yml` outside Studio.

After a Paper change, run `/cc map upgrade-world --all --dry-run`. For each `NEEDS_UPGRADE` map, resolve drafts and close edits and matches. Preview the single map with `--dry-run` last, then remove that flag to publish the conversion. Never combine `--all` with a map name. Repeat the scan for `UP_TO_DATE`. Older supported worlds use slower full copies. Use `/cc map rollback` to revert. See [world upgrades](../03-operations/01-deployment-and-migration.md#upgrade-paper-worlds).

### BuildMart blueprints

Use `blueprints` or `blueprint`. Without a map, Core selects the first BuildMart map by name. For all-map reports, you can supply just a page number.

| Command | Action |
| --- | --- |
| `/cc map blueprints create <name> [stars]` | Save a WorldEdit selection. Specify one to five stars or let Core rate it. |
| `/cc map blueprints audit <name> [map]` | Test material availability and write a report. |
| `/cc map blueprints audit all [map] [page]` | Audit all blueprints and display ten per page. |
| `/cc map blueprints preview <name> [map]` | Display a summary without writing the report. |
| `/cc map blueprints preview all [map] [page]` | Page through summaries. |

Find the report at `state/audits/buildmart/latest.json` in the plugin data directory. In the [small-build workbench](../02-games/03-map-editing.md#buildmart-blueprints), `/cc map save` commits the build. Cancel discards only that build. `/cc map exit` cancels construction, saves the draft, and exits.

## Run an event

For a manual rehearsal, confirm publication, free instances, team names, and available members. Run `/cc game start <game> <map> [teams...]` and use `/cc spectate` once open. Inspect countdowns, spawns, equipment, scoring, and settlement. After completion or `/cc game stop`, make sure that players return and the arena is free.

For cc-web, set `leaderboard-sync.base-url` and `leaderboard-sync.hmac-secret` in `config.yml`. Use at least 32 UTF-8 bytes. Prefer HTTPS. On a trusted private HTTP network, set `leaderboard-sync.allow-insecure-private-http: true`. The `enabled` switch controls only daily uploads. With existing local teams, skip the first two steps.

1. Confirm teams, registered members, scoring pool, multipliers, and final in cc-web. Generate the import link. Each multiplier defines one scoring round in play order.
2. Import the roster. For substitutions, run `/cc event sync` while idle.
3. Run `/cc admin vote start` and then `/cc admin vote end` after voting.
4. Run `/cc event start <game>`. The first countdown lasts ten seconds. Later rounds follow automatically.
5. After release, compare `/cc rank playerboard` and `/cc rank teamboard`. Repeat steps 3 to 5 through the scoring pool.
6. Start the final with `/cc event start <game>` or a [final command](#finals).
7. Preview with `/cc event export`. Review the file before exporting with the champion.

## Event commands

Do not repeat `/cc event start` to inspect a running game. A second start of the same game triggers an emergency stop. Use the spectator menu instead.

| Command | Action |
| --- | --- |
| `/cc event teams import <link-or-token> --confirm` | Load teams, members, pool, and multipliers. |
| `/cc event sync` | [Refresh](../04-development/08-data-and-delivery.md#event-sync) the idle event roster, substitutes, and pool. |
| `/cc event start <game> [map\|auto] [all\|teams...] [--arena auto\|all\|ids]` | Start the schedule. |
| `/cc event stop <game>` | Settle active copies and withdraw pending ones. |
| `/cc event undo --confirm` | Stop if necessary and undo all rounds of the latest registration only. |
| `/cc event reset --confirm` | Reset idle round and game order. Old database scores leave the standings. |
| `/cc event export [champion] [--resolution played\|force-win]` | Generate results and optionally upload and archive. |

Stopping preserves posted scores and leaves manual and daily play alone. To reverse points, wait for the stop to finish before undo.

### Import and export

Imports skip empty teams. A first or different event resets rounds, invalidates old standings, and rebuilds teams. Reimporting the same event preserves points and rounds. Core matches teams by wool color, updates names and RGB values, adds new colors, and removes missing teams without deleting score history. An out-of-pool start warns staff to add the game in cc-web before export. An archived event cannot start.

After at least one round and with the schedule idle, export to `plugins/ChampionshipsCore/state/exports/<event>-results.json`. Without a champion or signing key, only the local file changes. With both, a successful upload archives the event. Use `--resolution played|force-win` only with a champion. If the champion differs from the recorded winner and you omit the flag, Core warns and omits the resolution.

Retry the same command after an outage or after fixing a missing pool entry in cc-web. The local file survives an outage. For HTTP 409, review the published results in cc-web. A retry cannot replace them.

| Fields | Contents |
| --- | --- |
| `eventId`, `eventSlug`, `championTeamName` | Event identity and champion, or `null` in preview |
| `games` | Scoring games in start order from one, excluding finals |
| `teams` | Rank, total, and per-game points including replaced members |
| `players` | Participants, latest team, substitute flag, and individual game points |

Scores include multipliers. Event members online at start or settlement receive records even at zero points. Manual and daily play omit these zero records.

### Paired matches

Battle Box, Parkour Tag, and Laser Box need at least two teams and `floor(teams / 2)` free copies per round. Even counts play `min(9, teams - 1)` rounds. Odd counts play `min(9, teams)` with one bye each round. The opening draw covers half the rounds, rounded up. Later pairings use cumulative wins (one point) and draws (half a point) to match similar records and avoid repeats.

Automatic selection rejects insufficient copies. An explicit map can run [batches](../02-games/02-game-start.md#paired-copies). See the [integration table](../04-development/06-game-integration.md#game-integration-table) for other games.

### Finals

Use `dodgebolt`, `dragoneggcarnival`, or `sulfursoccer`. Both rosters must be online. Only Dodgebolt accepts `--force` on `start` and `start-direct`, with at least one online member per team.

| Command | Games | Action |
| --- | --- | --- |
| `/cc finale <game> start <arena> [team1 team2]` | All | Start the official final. Default to the two leaders. |
| `/cc finale <game> start-direct <arena> <team1> <team2>` | All | Start a manual final immediately outside the schedule. |
| `/cc finale <game> cancel` | All | Cancel preparation or abort an official final. |
| `/cc finale <game> stop <arena>` | All | Stop without a champion. |
| `/cc finale <game> force-win <arena> <team>` | All | Declare a winner. |
| `/cc finale <game> pause <arena>` | Dodgebolt, Sulfur Soccer | Pause play. |
| `/cc finale <game> resume <arena>` | Dodgebolt, Sulfur Soccer | Resume play. Dodgebolt needs all survivors online and restores their positions first. |
| `/cc finale <game> restart-round <arena>` | Dodgebolt, Sulfur Soccer | Restart the round. Sulfur Soccer blocks this during a shootout. |
| `/cc finale dodgebolt eliminate <arena> <player>` | Dodgebolt | Eliminate an online player. |
