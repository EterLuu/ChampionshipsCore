# Protocol test matrix for all 23 games

The [protocol client](../../harness/protocol-client/README.md) sends player inputs and records packets. Core and Worker decide outcomes and scores. Use the action table to plan a run, then the recovery table to compare what happens after a disconnect, fall or death.

## Prepare the run

Use an isolated database and Redis. An `OBSERVE` session supplies signed leases and AuthMe confirmation. Create real teams and run ordinary `/cc game start`, `/cc event start` and `/cc spectate` commands. Stopping observation preserves the teams and scores.

Expect `WAITING`, `VOTING`, `PREPARATION`, `COUNTDOWN`, `PROGRESS` and `END` in order where applicable. Some games omit voting or preparation. Use [structured telemetry](01-game-test-research.md#structured-telemetry) for phase, round and role. Infer from titles, action bar, chat or windows only until the first valid frame. Record connection and world changes separately for death, respawn and transfer. Compare entities, scoreboards and team data.

1. Set `CC_TEST_DISCONNECT_PHASES`, `CC_TEST_VOID_PHASES` or `CC_TEST_DEATH_PHASES` to comma-separated stages. Choose `SCHEDULE_COUNTDOWN`, `LOADING`, `INTRODUCTION`, `PREPARATION`, `COUNTDOWN`, `PROGRESS`, `HELD_INTERMISSION` or `END`. Only `ruleIntroduction=true` matches `INTRODUCTION`. Ordinary preparation excludes introductions. For brief stages inspect injection receipts and server ticks.
2. Set `CC_TEST_VERIFY_UX_PROBES=true` for short movement attempts during countdown and held intermission. Do not run past the start. Compare `movementProbes` by phase and round. Spectators produce no player samples. Review `timerAnomalies` by server tick differences and record wall time separately under acceleration.
3. Inspect [matrix.js](../../harness/protocol-client/src/matrix.js) for legal `actions`, required `signatureActions`, disconnects, retained state, evidence and checkpoints. [Profiles](../../harness/protocol-client/src/profiles/index.js) drive [packets](../../harness/protocol-client/src/packets.js) against server-supplied entities, blocks and inventory. Require valid coordinates and reach and explicit permission for digging or placing. Bingo keeps moving and uses items between interactions. Dig only without a suitable nearby entity and with permission and a reachable block within 4.5 blocks.

## Single window and resident runs

Run from `harness/protocol-client`. With `CC_TEST_MODE=window` in CI, use `CC_TEST_DISCONNECT_PHASE` or `CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END` for one injection per player per phase.

```text
CC_TEST_MODE=window \
CC_TEST_ACTION=game \
CC_TEST_GAME=bingo \
CC_TEST_DISCONNECT_PHASE=PROGRESS \
CC_TEST_RECONNECT_ATTEMPTS=1 \
CC_TEST_EXPECT_RECONNECT_PHASES=PROGRESS \
CC_TEST_EXPECT_PHASES=WAITING,PROGRESS,END \
CC_TEST_EXPECT_SERVER_EVIDENCE=item,scoreboard \
npm run connect
```

Review `phaseTransitions`, `injectedDisconnects`, `deaths`, `respawnPackets`, `mechanismPackets` and `reconnectHistory`. Set `CC_TEST_EXPECT_RECONNECT_PHASES` to require the target phases. Make sure that each reconnect preserves the UUID and restores the world, team and mode. See [three-stage reconnect](../05-validation/07-bingo-regression.md#three-stage-reconnect).

Inspect each shard roster and terminal client state before evaluating `CC_TEST_EXPECT_*` across the run. A fixed game with `PROGRESS` requires positive mechanism and signature action counts. Set `CC_TEST_EXPECT_SERVER_EVIDENCE` manually for windows. [Managed runs](../../harness/protocol-client/README.md#core-managed-runs) supply phases, actions, mechanisms, feedback and at least one real `scoreboard_score` during `END`. Objective creation and removal alone fail. Inspect [each player and round](../../harness/protocol-client/README.md#assertions-and-review) and actual credits separately.

For administrator-led play, use `resident`. Replace `<token>` to lock a game or omit `CC_TEST_GAME` for automatic selection from telemetry and start messages. Administrators start matches and spectate normally.

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=<token> \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/<token>.finished \
npm run connect
```

## Actions and server evidence

At entry require online players, working votes where available, correct spawn and mode. During play compare real actions with packets and server events. Reconnect during late preparation, play and after death or elimination. Require the original identity, team, mode, gear and round under the rules below. At `END` inspect player and team points, broadcast and single settlement. Start again with clean maps, teams, inventory, scores and Worker slots.

| Game | Command token | Layout | Client input | Mechanism and packet evidence | Disconnect phases | Server outcome |
| --- | --- | --- | --- | --- | --- | --- |
| MineHunt | `minehunt` | Daily, local or remote | Walk and track with the bound compass | `hunter-tracking`, `item`, `scoreboard` | `PROGRESS` | Winner, time, combat statistics and release of all three dimensions |
| Bingo | `bingo` | Local or remote, 16×4 | Move, use items, interact and gather with permission | `task-progress`, `item`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Deduplication, lines, respawn, separate test scores, personal settlement, three new worlds and `RELEASED` |
| TNTRun | `tntrun` | Team zones | Run, jump periodically and swing | `floor-break`, `block-change`, `scoreboard` | `COUNTDOWN`, `PROGRESS`, `END` | Floor removal, falls, spectator state, elimination order, team ranks, single settlement and clean restart |
| ParkourTag | `parkourtag` | Paired copies | Sprint, jump, aim, chase, use items and right-click selection buttons | `tag-chase`, `entity-destroy`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Hunter assignment, touch elimination, survival and tag points, cumulative rounds and team restoration |
| BattleBox | `battlebox` | Paired copies | Right-click kit signs, select weapons, attack, break and place wool | `weapon-combat`, `entity-destroy`, `scoreboard` | `COUNTDOWN`, `PROGRESS`, `END` | Weapon damage, wool fill, round winner, kills, team points, kit cleanup and reset |
| LaserShowdown | `lasershowdown` | Team zones | Choose a gun, aim, left-click to fire and right-click to scope or use skills | `laser-shot`, `entity-destroy`, `scoreboard` | `PROGRESS`, `END` | Hits, death protection, elimination ranks and spectator recovery |
| SkyWars | `skywars` | Shared arena | Move, open chests, fight and throw projectiles | `resource-combat`, `item`, `entity-destroy`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Continuous shrink, pickups, elimination and survival points, map reset and next match |
| SkyBlockle | `skyblockle` | Shared arena | Move, open chests, fight and throw projectiles | `resource-combat`, `item`, `entity-destroy`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Staged shrink, happy ghast riding, elimination and survival points, entity cleanup and next match |
| TGTTOS | `tgttos` | Shared arena | Sprint, jump, navigate and hit the finish chicken | `parkour-finish`, `scoreboard` | `COUNTDOWN`, `PROGRESS`, `END` | Finish order and teleport, individual and team totals, cumulative rounds and map switches |
| DragonEggCarnival | `dragoneggcarnival` | Two finalists | Move, jump, approach objectives and use pearls | `egg-objective`, `entity-spawn`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Top-two admission, rejection of others, pickup and delivery, spectator restore, objective points and winner |
| ParkourWarrior | `parkourwarrior` | Partitioned copies | Sprint and jump toward checkpoints | `checkpoint`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Rooms, checkpoints, stars, finish order, rank points and room cleanup |
| IAmNotARobot | `iamnotarobot` | Team lanes | Mine in the warehouse, deposit in barrels, chisel gray blocks in the plaza and press the park buttons | `joint-excavation`, `item`, `block-change` | `PROGRESS` | Board rounds, chisel, gray block changes, three button finds, timed stage ranks and finish points |
| HotyCodyDusky | `hotycodydusky` | Team basins | Flee or chase by holder role, pass fish, collect two-slot items, use skills and hit decoys | `fish-pass`, `entity-spawn`, `entity-destroy`, `item`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Holder changes and reconnect, two-slot supplies, decoys, elimination, survival and tie awards |
| CraftingFeast | `craftingfeast` | Team restaurants | Find ordering guests by nameplate, right-click to take orders, plan menus, gather, cook, serve and deliver | `take-order`, `entity-spawn`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Guest state, orders, mining, serving, delivery shelf, sales points and reputation |
| BuildMart | `buildmart` | Shared arena | Search cached portals in batches, collect, place and submit | `collect-place-submit`, `block-change`, `item`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Blueprint match, independent restock without duplicates, order settlement, stars, partial credit and next-match cleanup |
| Dodgebolt | `dodgebolt` | Two finalists | Find and collect arrows, draw, aim and release | `arrow-round`, `entity-destroy`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Team eligibility, arrow rights, shrinkage, round results, first to three wins and arena and arrow reset |
| AceRace | `acerace` | Team copies | Sprint and jump through checkpoint laps | `checkpoint-race`, `scoreboard` | `COUNTDOWN`, `PROGRESS`, `END` | Checkpoints, lap ranks, respawn, split and finish points and route restoration |
| RiptideRush | `riptide` | Shared arena | Follow the raft, sprint and jump through five stages | `raft-stage`, `entity-destroy`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Transitions, raft, water and departure elimination, survival, top-three points and round restoration |
| FrostHunter | `frosthunter` | Shared arena | Walk during peace, hunt by sidebar and compass, rescue before finishing with the pickaxe, lead shots and retreat inside the border | `hunt-shot`, `item`, `scoreboard`, `freeze`, `thaw`, `elimination`, `border` | `PREPARATION`, `PROGRESS`, `END` | Freeze attribution, thaw, finishing hits, missed or mistaken shots, time outside, overtime pickaxe removal, survival, accuracy and tied ranks |
| FrostbiteConquest | `frostbite-conquest` | Shared arena | Path to open hotspots, split supply pickups, attack to rescue and use items | `capture-point`, `entity-spawn`, `item`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Capture, two team item slots, cold exposure, wave return, half-area points, highlight awards and phase respawn |
| FrostbiteShowdown | `frostbite-showdown` | Team zones | Aim, shoot, use items and observe freeze | `freeze-cycle`, `item`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Freeze, thaw, direct respawn, survival and kill ranks and gear reset |
| LaserBox | `laserbox` | Paired copies | Choose weapons, aim, shoot, resupply and fight at close range | `two-target-laser`, `entity-destroy`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Pairing, laser hits, two-target cap, kills, round wins and copy reset |
| SulfurSoccer | `sulfursoccer` | Final or pair | Move, kick, throw pearls and defend penalties | `kick-pearl-score`, `entity-spawn`, `scoreboard` | `PREPARATION`, `PROGRESS`, `END` | Practice, kickoff, goals, shootout result, pearl cooldowns and next-match cleanup |

Run `npm run test:scenarios` for all 23 synthetic cases before native tests. On real servers compare expected and actual rosters, unique UUIDs, online and alive terminal state and ready worlds. Require separate respawn evidence after death. Distinguish normal transfers, deliberate disconnects and unexpected losses. Compare Core and Worker events, transactions, world state and Redis streams. Finish all rounds before evaluating cumulative totals. After `stop --confirm`, poll `status` until `none` and inspect temporary teams, leases, claims and timers.

## Recovery by game

Test the 22 manual or official games separately from daily MineHunt. Follow [reconnection by game](../04-development/11-engineering-constraints-and-standards.md#reconnection-by-game). Record disconnection, void fall, death, quit on the death tick, invisible quit and boundary rescue separately.

- At `SCHEDULE_COUNTDOWN` retain the roster. At `LOADING` wait for world mount. During `INTRODUCTION` restore the introduction position and tutorial kit, then move to preparation. No early elimination applies. Ordinary games use registered rosters. Opening finals still require both teams online by default.
- During preparation and countdown restore participation on reconnect and automatic respawn. During play wait out remaining cooldowns. Elimination settles once and leaves a real spectator in the arena without interactions. FrostHunter still pays earned freeze and accuracy awards.
- At `END` preserve results and arena state. During `HELD_INTERMISSION` follow the schedule. Offline members cannot block registered teams between rounds. Clear previous participant spectator roles for online and offline members at next start. Inspect spawn, equipment, scoring eligibility and real input. Allow lobby return after final release.

| Game | `PREPARATION` | `COUNTDOWN` | `PROGRESS` reconnect | `PROGRESS` death or fall | Equipment and state |
| --- | --- | --- | --- | --- | --- |
| AceRace | Preparation point | Start | Current checkpoint | Checkpoint | Team armor and segment trident or elytra |
| BattleBox | Kit area | Team cage | Return to cage out of combat with health limit and remaining items. Eliminate in combat. | Return on boundary exit. Eliminate on death. | Sword, bow, team armor and kit. Inspect kill credit within 200 ticks of a hit or while injured. |
| Bingo | Waiting or preparation | Team landing | Registered match world | Valid bed or anchor, else match landing | Card, compass and tools in `LOCAL` and `REMOTE` |
| BuildMart | Team base | Base | Base or workspace | Resource hub portal | Tools, elytra and map. No flight in resource hub. |
| CraftingFeast | Kitchen | Kitchen | Team kitchen | Team kitchen | Unbreakable tools, recipes and team orders |
| Dodgebolt | Own half | Own half | Pause for living players and restore their position until referee resumes | Paused position during pause. Eliminate on live death. | Issued bow and arrow rights |
| DragonEggCarnival | Team platform | Team platform | Continue cooldown or return to platform | Five seconds first, add five each time up to 30 | Survival, sword, bow, pickaxe, armor and earned crystal buffs |
| FrostHunter | Team spawn | Team spawn | Return during peace. After hunt starts spectate for the round. | Eliminate on death or below lower bound. Inspect frozen attribution. | Bow, ice pickaxe, map, compass and team armor during hunt. Remove pickaxe in overtime and readmit next round. |
| FrostbiteConquest | Team spawn | Team spawn | Preserve wave cooldown and final return limits | Apply current returns and cooldown | Team armor and tactical map |
| FrostbiteShowdown | Team spawn | Team spawn | Resume in all modes | Award one freeze kill and retain heat | Helmet and leggings without renewing protection |
| HotyCodyDusky | Basin spawn | Original basin | Exclude offline players at start. Eliminate on live disconnect. | Rescue at boundary or eliminate on death | Team armor, holder eligibility and basin ID |
| IAmNotARobot | Team lane | Current room | Current room | Current room | Room items and rights without cross-team copies |
| LaserBox | Tutorial lane or team spawn | Team spawn | Keep separate match and tutorial cooldowns | 80 ticks in competition and independent tutorial cooldown | Laser, ammo and armor. No cross-pair tutorial hits. |
| MineHunt | Daily faction landing | Runners start, hunters wait | Same faction and world within 60 seconds | Hunter respawns, runner spectates | Hunter compass, freeze deadline and faction state |
| LaserShowdown | Zone spawn | Zone spawn | Retain original death deadline tick | Zone spawn after cooldown | Guns, ammo and selection |
| ParkourTag | Selection | Hunter or runner cage | Hunter resumes, runner eliminated | Hunter returns to start. Eliminate dead runners without inventing a hunter. | Feather or tracker and glow relations |
| ParkourWarrior | Start | Start | Current checkpoint | Checkpoint or spectator after finish | Team boots, branch return tool and visibility |
| RiptideRush | Tutorial or start | Course start | Eliminate and spectate | Rescue in tutorial or eliminate in competition | Stage items and raft state |
| SkyBlockle | Team island | Team cage | Eliminate and spectate | Eliminate and spectate | Survival, team boots and original items |
| SkyWars | Team island | Team cage | Eliminate and spectate | Eliminate and spectate | Survival, team boots and original items |
| SulfurSoccer | Team position | Team position | Field or pause position | Same as reconnect | Regular pearl cooldown and shootout goalkeeper role |
| TGTTOS | Preparation point | Course start | Return unfinished players to start | Return unfinished players to start. Finishers spectate. | Boat, pickaxe and blocks, elytra or team armor by mode |
| TNTRun | Preparation point | Round start | Eliminate and spectate | Eliminate and spectate | Elytra outside introduction, team boots and chestplate |

`faultRecoveries` distinguishes first safe landing, same-round spectating, same-round play and next-round play. Require life, finite coordinates at or above the world minimum, matching match and round. For resumed players require `PLAYER`, correct kit, at least one block of continuous horizontal movement and new actions. Reset the movement origin on correction or world change. Exempt only the injected `-70` void position and one immediate same-world rescue from repeated teleport warnings.

Resolve death synchronously. Complete vanilla respawn, then teleport, set mode and equip. Prevent gameplay until cooldown ends. Use Blink-Cut for same-world moves of at least three blocks. Keep respawns hidden through landing and equipment. Inspect Tab, invisibility and spectator views. After an invisible or spectating logout across finish require `dirtyLobby=0`. Separate temporary dimension protection from permanent invulnerability. Old callbacks cannot hide new connections.

## Team sizes and byes

Never run these suites on production. Reimporting teams clears scores. Follow [multi-match setup](../../harness/protocol-client/README.md#multi-match-suites) to build the observer and keep 68 signed connections online, with 64 participant seats and four external viewers.

| Suite | Votes | Rounds per paired game | Concurrent copies |
| --- | ---: | ---: | ---: |
| `four-teams` | 16 | 3 | 2 |
| `eight-teams` | 32 | 7 | 4 |
| `sixteen-teams` | 64 | 15 | 8 |

Require `-Dcc.test.suite=true` on isolated servers and valid leases and identities for all 64 before running 15 draw-order rounds. Require 120 unique pairings for each paired game. Ordinary official play retains a nine-round cap and later score-based pairing. Test lanes, restaurants, partitions and remote Bingo. Choose sufficient SkyWars capacity. Add LaserShowdown faults with eight teams. After the three top-two finals, run daily MineHunt with 16 players in each suite.

For `extreme-rosters` run five full teams, five of 4/3/2/1/4, then eight ParkourTag teams in two sets of 4/3/2/1. After manual odd-team rejection require idle copies immediately. Compare membership, bye spectating, points and opponents each official round. Test one against three in a short final and daily MineHunt with 2, 3, 5 and 7 players.

The observer injects IAmNotARobot stage inputs and assembly completion to test room progression and absent partners. Test physical behavior and control feel separately on native servers.

## Suite selection and spectators

Supply registered local names through `--maps` and matching read-only IAmNotARobot and FrostbiteConquest configuration per [suite options](../../harness/protocol-client/README.md#suite-commands-and-options). Include `{"frosthunter":"<published-map>"}` for optional FrostHunter in `all-games`, `faults` and all four size suites. Inspect full frames on the leased map channel. Count [FrostHunter inputs and server evidence](../../harness/protocol-client/src/profiles/README.md#game-profiles) separately.

With dedicated isolated Paper, an observer, an empty event database and signed identities, run from `harness/protocol-client`.

```bash
npm run suite -- --suite=spectator --maps=./maps.json --host=127.0.0.1 --port=35565 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)"
```

Other `--suite` choices include `ux`, `all-games`, `faults`, `championship` and the four size suites. `championship` resets and undoes official scores. Use isolation only.

| Selector | Evidence |
| --- | --- |
| `game-battlebox` | Strict rejection, menu and commands, night vision, speed, target teleport, copy switch, reconnect, departure, inventory cleanup and full Tab |
| `game-lasershowdown`, `game-buildmart` | Open the selector twice and inspect zone and team-base positions respectively. |
| `game-skyblockle` | Place outside viewers and eliminated players on the same happy ghast. Test mob targeting isolation, arrow, snowball and pearl passage, melee tracking and server damage isolation. |
| `game-laserbox`, `game-bingo` | Laser passage through viewers and no mob targeting of local Bingo spectators |
| `event-tntrun`, `event-tgttos`, `event-battlebox` | Single initial admission, between-round protection, automatic following, arena changes and final release. Include eliminated BattleBox compass and next-round return. |
| `game-dodgebolt` | Strict admission for eight finalists, 56 other players and external viewers, then complete cleanup after three rounds |

Use actual ordinary permissions. Viewers can join during preparation, countdown and play. Introductions use the preparation flag. During loading, settlement and held intermission test automatic continuation for existing viewers. Never elevate ordinary samples to administrator.
