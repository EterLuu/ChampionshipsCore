# Game guide

Use the command token when [starting a match](02-game-start.md) or [editing a map](03-map-editing.md). The configuration name identifies the game under `games` in `config/games.yml` and `config/rules.yml`. The first column uses the English names from `catalog.games.<PascalCase>.english-name` in `config/message.yml`.

| Game | Command | Configuration name |
| --- | --- | --- |
| [Bingo](#bingo) | `bingo` | `Bingo` |
| [MineHunt](#minehunt) | `minehunt` | `MineHunt` |
| [I am not a ROBOT](#iamnotarobot) | `iamnotarobot` | `IAmNotARobot` |
| [Crafting Feast](#craftingfeast) | `craftingfeast` | `CraftingFeast` |
| [Build Mart](#buildmart) | `buildmart` | `BuildMart` |
| [Battle Box](#battlebox) | `battlebox` | `BattleBox` |
| [Parkour Tag](#parkourtag) | `parkourtag` | `ParkourTag` |
| [Parkour Warrior](#parkourwarrior) | `parkourwarrior` | `ParkourWarrior` |
| [Sky Wars](#skywars) | `skywars` | `SkyWars` |
| [Sky Blockle](#skyblockle) | `skyblockle` | `SkyBlockle` |
| [TGTTOS](#tgttos) | `tgttos` | `TGTTOS` |
| [TNT Run](#tntrun) | `tntrun` | `TNTRun` |
| [Laser Showdown](#lasershowdown) | `lasershowdown` | `LaserShowdown` |
| [Dragon Egg Carnival](#dragoneggcarnival) | `dragoneggcarnival` | `DragonEggCarnival` |
| [Hoty Cody Dusky](#hotycodydusky) | `hotycodydusky` | `HotyCodyDusky` |
| [Dodgebolt](#dodgebolt) | `dodgebolt` | `Dodgebolt` |
| [Ace Race](#acerace) | `acerace` | `AceRace` |
| [Riptide Rush](#riptiderush) | `riptide` | `RiptideRush` |
| [Frostbite Showdown](#frostbiteshowdown) | `frostbite-showdown` | `FrostbiteShowdown` |
| [Frost Hunter](#frosthunter) | `frosthunter` | `FrostHunter` |
| [Frostbite Conquest](#frostbiteconquest) | `frostbite-conquest` | `FrostbiteConquest` |
| [Laser Box](#laserbox) | `laserbox` | `LaserBox` |
| [Sulfur Soccer](#sulfursoccer) | `sulfursoccer` | `SulfurSoccer` |

## Shared rules

Unless a game specifies a rotation, official play runs one round per selected map or preset. See the [integration table](../04-development/06-game-integration.md#game-integration-table) and [configuration reference](../03-operations/01-configuration-reference.md). Test regular tournament maps with 16 teams of four. Automatic admission counts registered players even when offline. For official introductions, Core teleports before applying the game mode to avoid lobby rules. Manual matches skip introductions.

On reconnect after death, native respawn precedes [role recovery](../04-development/11-engineering-constraints-and-standards.md#reconnection-by-game). Eliminations stand, cooldowns continue and progress persists. Spectators see invisible competitors and dimmed viewers. Competitors cannot see spectators. Tab retains every online player on the server. After play, Core restores lobby position and facing or uses lobby spawn if the record is missing or the world changed.

## Bingo

Teams share a task card in a fresh Overworld, Nether and End. Core and Folia Worker use identical rules. After ten seconds of preparation, start at a safe Overworld location with tools, elytra, recurring fireworks, permanent night vision and 180 seconds of PvP protection. The default limit is 15 minutes (`default-timer: 900`). Right-click the offhand card for details or left-click the compass to teleport to teammates.

The default 5 × 5 card also supports 3 × 3 and 4 × 4 layouts. Daily modifiers can change size or assign individual cards. Tasks cover items, sets, potions, advancements, statistics and events. Riding tasks count one unit per ten blocks of 3D travel without changing vanilla statistics. Mounts include horses, donkeys, mules, camels, pigs, striders, happy ghasts, both nautilus variants, boats and minecarts.

Manual and official matches credit each square once per team. Completion order pays 60, 50, 40, 30, 20 and 10 points by default. Each horizontal, vertical or diagonal line gives each teammate 50 for the first four and 25 thereafter. End early once every square has at least one completion.

All three generated borders default to 16,000 blocks. Set filters, difficulty weights, modifiers and presets under `games.Bingo`. On Worker, use `/cc game stop bingo --confirm` to end safely. See [free-play voting](04-daily-mode.md#bingo) and [Bingo development](../04-development/10-bingo-development.md).

## MineHunt

Queue through `/cc play` in [free play](04-daily-mode.md#minehunt) with 2 to 16 players. After 15 seconds, take another 15 seconds to prefer runner, hunter or random (default). Assign one runner per four players, rounded up, preserving parties where possible. There is no time limit. Runners win by killing the dragon or if all hunters forfeit. Hunters win by eliminating every runner. Daily records track wins and dragon times.

Runners start on a ring of radius 180 ±24 blocks. After a 30-second freeze, hunters receive a bound compass. Move it among inventory, hotbar and offhand. It cannot drop, enter storage or serve as crafting material. Right-click to cycle targets. Within a dimension, five horizontal bands and an elevation hint (12-block threshold) guide pursuit. Across dimensions, follow the last exit portal. The first runner's stronghold arrival broadcasts coordinates.

Hunters respawn indefinitely at valid match beds or anchors first. Dead runners spectate. Disconnects allow 60 seconds by default. Ender chests are match-specific. Default border diameters are 6,000, 2,000 and 4,000 blocks for Overworld, Nether and End. Bed and anchor blasts deal 30% of vanilla damage and lava contact deals 70%. Piglin trades have a 15% chance to yield two to four pearls. See [MineHunt options](../03-operations/01-configuration-reference.md#minehunt-options).

## IAmNotARobot

Each team of one to four gets a separate lane with identical random puzzles and color codes. The map can override six minutes (`default-timer: 360`). Clearing a stage opens a gate and starts the next timer. The gate closes to begin play when at least one teammate is present, all eligible online teammates in the world cross and the doorway clears. Respawns and reconnects return to the team's current room. Items stay locked. Each stage clears its own entities and tools.

| Stage | Challenge |
| --- | --- |
| 0 | Cross skybridge obstacles, split rooftops, elevated rails and a blue ice or slime sprint. Falls reset the current section. The team must finish together. |
| 1 | Split clue readers into side corridors and gatherers into the warehouse. Chat supplies missing clues. Use an unbreakable iron pick on eight shelves rotating 24 blocks. Samples enter inventory without breaking shelves. Fill barrels 1 to 4 in order and quantity. |
| 2 | Guide a partner across rooms to align white pieces on four north/south 16 × 8 postcard screens. Right-click to submit three puzzles. The last two include decoy gaps. Errors reset position and lock movement for two seconds. A solo player gets direction and distance on the action bar. |
| 3 | Match white shapes by mining 20 to 32, 24 to 40 and 32 to 48 gray blocks in three rounds. Watch the first demonstration. Right-click red to move the piston by gap and joint depth. |
| 4 | Find three hidden buttons in a small park. Chat, a title and hotbar samples show the three colors, drawn from six button types. The game hides them in random spots on floors, walls and ceilings within reach. All teams get the same colors and spots. Right-click a button to find it. After 90 seconds without a find, one remaining button chimes and sparkles every five seconds. The third find opens the gate. Sprint across the final line together. |

Rank each stage by time. First earns 100, then subtract 10 per place down to 10. Double the scale for overall finish time. Same-tick finishes tie. Timeout preserves completed stages. Divide team points equally among entrants.

Provide 16 lanes for full capacity. [Configure](03-map-editing.md#iamnotarobot-maps) bounds, replication step and stage points in `map.yml`. Eight postcards draw from 22 scenes and four times of day. Reserve virtual map IDs 1,100,000 through 1,101,023. Tracking spans 64 blocks. Use at least four chunks of client view distance. Start with `/cc game start iamnotarobot <map> all` or select `--arena 2,5`.

## CraftingFeast

Run a restaurant with an open kitchen, dining room and delivery route. Four players can split duties, but smaller teams work too. The first official round includes a [180-second practice](09-crafting-feast-tutorial.md). Service defaults to eight minutes (`default-service-seconds: 480`) with map overrides. UUID order sets a 2 × 2 kitchen formation. The match unlocks recipes and suppresses advancement spam.

Mine the reusable resource wall with unbreakable tools. Seven supply barrel types provide unlimited ingredients. Left-click takes one, right-click four and Shift-click 16. Nonstackables cap at three. Shift-click empty iron buckets in inventory to recycle. Use crafting tables, stonecutters and fueled furnaces, smokers and blast furnaces. Composters provide 27 personal trash slots. Right-click seated guests with dishes or use delivery barrels. The left board shows dining time, the right delivery progress.

Guests order for eight seconds at the window. Right-click to accept early. Patience lasts 75 seconds after seating. About 5% are one of eight rare guests. Every fifth non-rare slot produces a VIP with 70% patience and 50% more base points. Arrivals average a 14-second base interval with pace rising from 80% to 150% and a three-second minimum.

| Revenue | Calculation |
| --- | --- |
| Dining | Reputation starts at three stars. One to five stars give 50% to 150%. Remaining patience yields tips up to 40. Each consecutive order adds 2.5% of base up to 25% at ten. Timeout lowers reputation and breaks the streak without deducting points. |
| Delivery | First order at 30 seconds, 90-second limit and 20-second intervals. First six gain 100%, 83%, 67%, 50%, 33% and 17% extra. Later teams get base points. Timeout preserves streaks. |
| Total | Multiply revenue by `order-point-multiplier` (0.15) and divide evenly among entrants. |

Set paths and seats, stations and supplies, and courier routes. `supplement-orders` defaults on. Search `plugins/ChampionshipsCore/logs/` with `grep 经营记录` to reconcile results. See [free play](04-daily-mode.md#craftingfeast).

## BuildMart

Travel through portals between a private base and a shared hall to reproduce blueprints in 12 minutes (`default-timer: 720`). Three regular plots refresh on completion. One gold design rotates globally every `golden-refresh-seconds` (180) and appears at hall center.

The hall has 24 material islands and snapshot zones that refill after 20 seconds without mining. Pads launch players up and slightly forward. Fall and elytra collision damage are off. Start with unbreakable Efficiency III shears. Every ten seconds during play, receive one flight-duration-three rocket, dropped at your feet if full. UUID order assigns four safe spots by the base portal. Death returns to the hall and reconnects to base.

Submission compares block type and orientation. Gold requires a second main-hand confirmation. Failure clears placed blocks without refunds. Each star earns 10 in the first five minutes, 15 in the next five and 20 thereafter. Two-star gold sources count as seven (`golden-score-stars: 7`). Timeout gives partial credit by completion ratio. Top three for total stars, completed builds and average rating earn 25, 15 and 5.

Base zero supplies chunk-aligned copies with a portal, three regular plots and references, a gold plot and four buttons. Set hall portal, gold display and materials separately. With `jump-pads`, set sibling `jump-pad-target-y` above every pad surface as absolute peak Y. See [blueprints](03-map-editing.md#buildmart-blueprints).

## BattleBox

Each [pair](02-game-start.md#paired-copies) gets a symmetric arena. Choose distinct kits on signs for 15 seconds. Core fills gaps before a five-second countdown and 60 seconds of combat (`default-timer: 60`). Everyone gets a stone sword, bow, eight arrows, shears, team wool and dyed leather cap and boots. Kits add gold leggings, a 30-second Speed II potion, two splash Healing III potions or eight arrows. Glowing splash Harming II potions appear during combat.

Fill the center 3 × 3 with team wool or wipe the opposition. On timeout compare occupied cells. Equal counts draw. Kills earn 15, winners get 40 each and draws give both teams 15 each. Dead players spectate. Disconnecting within ten seconds of damage or at low health counts as a kill. Safe disconnects preserve health and inventory.

In `battlebox/map.yml` define the neutral center, both spawns and preparation points, potion points and replication grid in arena zero. Neutral wool differs from both colors. Eight copies serve 16 teams by default.

## ParkourTag

Each pair runs mirrored chases. A hunts B on the right and B hunts A on the left. Glows and locator bars stay separate. During 20 seconds of preparation, right-click the wall button to chase. `max-chaser-times` defaults to four with [roster adjustments](02-game-start.md#paired-copies). Core assigns remaining quota if needed. After five seconds, chase for 60 (`default-timer: 60`).

Chasers ignore fall damage and tag with one bare-hand hit. Right-click a single-use feather for six seconds of Speed II. Runners can right-click an Eye of Ender to reveal their hunter through walls for three seconds with a shared ten-second cooldown. Disconnect counts as capture at that instant.

Runners earn 2 per ten seconds and 20 for surviving. Chasers earn 6 per catch plus `floor(60 × remaining seconds / duration)` for clearing the field. Higher cumulative runner survival awards 30 per teammate. Ties give no bonus.

Set both waiting points, buttons and `left-area` and `right-area` bounds, chaser and runner spawns in `parkourtag/map.yml`. Studio adds glowing birch signs below buttons. Default capacity is eight copies.

## ParkourWarrior

Choose main sections, starred branches and a finish difficulty within ten minutes (`default-timer: 600`). Players see only teammates and cannot collide. Checkpoints save automatically. Falls return to the latest one. On branches and finishes, right-click the barrier in slot 9 twice to return to the entrance. Reconnects preserve tools and progress. In the final 30 seconds (`sudden-death-seconds: 30`), falls or retreat eliminate. Finished and eliminated players spectate. End early when nobody remains.

Two-star main sections earn 2. Three-, four- and five-star branches start at 5, 10 and 15 respectively. The nth branch of a rating pays `base + (n - 1) × 5`. Each easy, normal or hard finish adds 0.15, 0.35 or 0.80 to the team's 1.0 multiplier. [Free play](04-daily-mode.md#parkourwarrior) uses individual multipliers and tracks stars and fastest finishes. Solo runs and two isolated copies per map are available.

Set bounds, starting spawns and `checkpoints` in `parkourwarrior/map.yml`. Register entrances, sections and fallback spawns under `main`, `sub` and `fin`.

## SkyWars

Loot outer islands and bridge to stronger supplies at center within four minutes (`default-timer: 240`). At the end of the five-second countdown, clear the four-player glass cages and lock entrants. Rejoin during countdown to play. Absentees count as one elimination batch without mutual points. Death or departure means spectating. When at most one team survives, settle next tick.

Light TNT manually. Death chests hold loot with overflow on the ground. Creeper and void knockback kills retain attribution. No happy ghasts spawn. After 30 seconds the border shrinks continuously until five seconds remain. Outside it, players take repeated damage and see red. Hunger drains over the last 20 seconds.

Enemy kills pay 40 and survival to the end pays 50. Survivors gain 8 per elimination including absentees and 4 more per team wipe after start. Friendly kills earn nothing.

Set center, 16 team spawns, cages, height, radius and shrink rows in `skywars/map.yml`. Rows use `start-remaining:end-remaining:radius:top-y`, default `210:5:0:142`. See [arena geometry](03-map-editing.md#arena-geometry).

## SkyBlockle

SkyBlockle shares SkyWars' cage lock, early finish and scoring but uses separate registration, votes, rules and maps. Mine, craft, brew and enchant without entering the Nether or End. TNT needs manual ignition. Death creates a loot chest. The ten-minute default (`default-timer: 600`) becomes 16 minutes in `skyblockle/map.yml` (`timer: 960`).

After four minutes, each surviving team gets a happy ghast with a matching harness on its starting island. Only teammates can ride it. Idle mounts drift and disappear after a team wipe. Fatal falls credit the attacker who knocked the rider down.

Set spawns, center and `shrink-time` for the default 240-block radius. Five minutes in, seven 30-second stages shrink radius and top height to closure with ten seconds left. Hunger drains for the last 20 seconds. Set `time.disable-health-regain` (last 20 seconds) and `time.spawn-happy-ghast` (720 seconds left).

## TGTTOS

Race to hit your own finish chicken in 90 seconds (`default-timer: 90`). Shuffle separate safe cells in one floor layer and face everyone the same way. Start after five seconds. Death or reconnect before completion restores tools at the start. Finishers spectate.

| `area-type` | Equipment and rules |
| --- | --- |
| `ROAD` | Survival with an unbreakable diamond pick and 64 team concrete blocks offhand |
| `BOAT` | Survival with an oak boat |
| `ELYTRA` | Adventure with unbreakable elytra. Landing outside safe start or finish areas or crashing resets you. |
| `NONE` | Adventure with only team hat and boots |

First place earns `individual-base: 64` minus one per later place. The first 15 add `top-bonus-base: 80` decreasing by `top-bonus-decrement: 5` per place. Each member of the first three complete teams adds 24, 18 or 12 (`team-bonus-base: 24`, `team-bonus-decrement: 6`).

In `tgttos/map.yml` set type, single-layer start and finish chicken regions, direction, optional `countdown-block-disappearance` regions and stray spawns.

## TNTRun

Keep moving across collapsing tower floors. Play three rounds on the first map, three minutes each (`default-timer: 180`). Core scales tower count by teams and shuffles teammates across towers each round. All share a clock and rankings. At zero or one survivors, scoring starts next tick.

During countdown, move freely. Falling four blocks below spawn resets you. Start resets anyone gliding, falling or off the top level. Rescue elytra last 60 seconds with a reminder at 30 and a final ten-second countdown. Removal ends gliding. Floors disappear after `floor-grace-ticks` (25). At 135, 90, 50 and 20 seconds left, each active tower receives ten seconds of TNT at six per second regardless of attendance. Dropping below `elimination-y` or disconnecting eliminates.

Survivors gain `survival-step: 4` per earlier elimination. Top bonuses are 100, 70 and 30. Tied survivors split occupied prizes rounded down. Two receive 85 each and six receive 33 each. The last eliminated player takes the next place. Logs record each outcome for balance analysis.

Save tower zero as `arena.schem`. In `tntrun/map.yml` set the replication grid, internal spawns and absolute elimination height.

## LaserShowdown

Play three five-minute rounds (`default-timer: 300`) on the first map. Individual maps can override time. Spread teammates across one to four active arenas. [Free play](04-daily-mode.md#lasershowdown) uses one random zone for solo combat until 40 kills or 15 minutes (`daily-timer: 900`). The first official round gives 15 seconds to choose a weapon. Choices persist across rounds.

Sniper rifles, rifles, submachine guns, machine guns and shotguns differ in magazines, reload, fire rate, spread, recoil and range loss. Rays distinguish head, torso and leg hits. See [reload rules](../03-reference/02-laser-weapons.md#reload-rules).

| Hotbar | Use |
| --- | --- |
| 1 | Fire the selected gun. |
| 2 | Count poppies for ammunition. A wither rose means empty. Press F to reload. |
| 3 | A diamond sword takes three hits without knockback. |
| 9 | Use the compass for eight seconds after spawn. Firing, a melee hit or valid enemy damage locks the choice. |

After death, spectate four seconds and respawn away from enemies with four seconds of protection and three seconds of enemy outlines in the arena. Laser kills earn `kill: 4`. Rank team kills across arenas including zero scores. First earns 60 per member, decreasing by 5 per place to a minimum of 10. Ties earn equal awards.

Maintain `area1` and `player-spawn-points.area1` in `lasershowdown/map.yml`. Studio generates and translates spawns for `area2` through `area4`.

## DragonEggCarnival

Two finalists or [free-play teams](04-daily-mode.md#dragoneggcarnival) start on opposite End platforms at X ±100, Y 48. Core prepares the dragon and crystals before a five-second countdown (15 for later bouts). Each round lasts two minutes (`default-round-timer: 120`). A tie extends play until one side leads.

Each player receives diamond armor, an unbreakable diamond sword, a Power I Infinity bow, diamond pick and axe, replenishing 64 team concrete, six pearls, water bucket, oak boat, 64 cooked chicken, an arrow and an unbreakable shield. Each crystal gives teammates two pearls and randomly adds one Sharpness level to swords and axes, Protection to armor or Power to bows. Every 20% of maximum dragon health dealt inflicts Slowness, Mining Fatigue, Weakness and Hunger on opponents for eight seconds.

Death preserves inventory. Cooldown increases by five seconds per death to 30. Platform respawn grants ten seconds of Strength, Haste, Speed, Resistance and Regeneration at level II.

Win two advancements (`advancements-to-win: 2`) or lead at timeout. The goals are `end/kill_dragon`, `end/dragon_egg` and `end/enter_end_gateway`. Finals decide the champion without leaderboard points. Free-play winners get one win point each. In `decarnival/map.yml` set bounds and spectator point. Core maintains platforms and the dragon respawn ritual.

## HotyCodyDusky

Play three rotating maps for up to four minutes each (`default-timer: 240`). Random holders tag opponents in their basin to pass the cod before expiry or face elimination. Use at most half as many basins as players. All share time, survival points and final ranks. Disconnects eliminate for the round.

Spread out with 15 seconds of speed. Waves start at 55 seconds and shorten by five down to 20 with five-second breaks. Initial immunity lasts three seconds. Return passes lock for three seconds with at least three players or 1.5 in duels. From wave five, return survivors to spawn before selection.

In slot 5 sneak to cycle a tail dash, invisibility, blindness, fish juice that marks after 1.5 seconds of contact, long reach and a chasing decoy. Right-click or press F to use the selected skill. All share a 15-second cooldown reset each wave.

Every five seconds each basin has a 75% chance to spawn an item at a free point, up to ten on the ground. Slots 1 and 2 hold a vest, escape honey, passing trident, powder snow smoke, shrinking mushroom, blink fruit, pearl, wind charge, reveal horn, compass, cage key, dummy, sticky ball or net. Three adapted maps also offer a pocket watch and totem. The locator bar normally stays off for three waves and on from the fourth and during the final ten seconds.

| Award | Points |
| --- | --- |
| Hold the fish and survive without it | `round-survive: 12` |
| Personally pass in the final ten seconds and survive | `frenzy-escape: 8` extra |
| Survive an elimination or team wipe | `wave-survive: 12` per player plus `team-wipe: 15` per team |
| First five dense ranks across basins | 40, 30, 22, 15, 10 |

Set item points, safe areas and mechanisms in each `map.yml`. Six seconds outside safety marks the player. Mechanisms draw on The Purple by Stuffy and nightlibra.

## Dodgebolt

The top two teams normally play best of five (`wins-to-champion: 3`). Each bout lasts three minutes (`default-timer: 180`) with ten seconds between bouts (`round-restart-delay: 10`). Eliminate everyone or lead on survivors at timeout. Equal counts extend play. If a survivor disconnects, freeze players and airborne arrows until everyone returns to their half and the referee resumes.

Stay on your half. Leaving the shooting zone temporarily removes held arrows. The higher seed gets both arrows first. Later bouts give each side one. Hits eliminate immediately. After impact or landing, arrows respawn opposite one tick later. Each elimination and every six shots (`shots-per-shrink: 6`) flash edge carpets for three seconds before removing a ring, up to eight (`max-shrink-levels: 8`). Falls eliminate too.

Three wins trigger the celebration. `champion-team-points: 0` leaves standings unchanged by default. Use `/cc finale dodgebolt` for pause, resume, replay, elimination or adjudication. Configure platform bounds, halves, shooting zones, spectator area, spawns and arrow points in `dodgebolt/map.yml`. Red concrete and carpets on the right and blue on the left take team colors at start.

## AceRace

Start in groups behind the line after five seconds. Complete three laps (`default-laps: 3`) in ten minutes (`default-timer: 600`). The first finish caps remaining time at `post-first-finish-seconds: 90`. Nearby players hide within eight blocks. [Free play](04-daily-mode.md#acerace) supports solo runs and two isolated copies with lap and three-lap records.

Pass every progress gate in order and cross forward to count a lap. Dropping below segment `fall-y` or leaving bounds restores the latest respawn. Gates switch between empty hands, unbreakable elytra or an unbreakable Riptide I trident.

| Block | Effect |
| --- | --- |
| Yellow glazed terracotta | Speed III for four seconds |
| Lime glazed terracotta | Jump Boost VII for two seconds |
| Within two blocks of red glazed terracotta | Brief Speed X and Dolphin's Grace. Water clears Speed III and keeps baseline Speed I. |
| Red or orange wool | Launch after 0.1 seconds walking or 0.2 landing. Orange is stronger. Jump during charge to cancel. |

Finishers earn 500 minus 10 per later place down to 80. Add 320, 260 and 200 for first through third, 140 for fourth through ninth, 80 for tenth through fourteenth and 35 for fifteenth through nineteenth. Unfinished runs earn nothing.

In `acerace/map.yml` use horizontal WorldEdit baselines for `start-line`, `finish-line` and ordered `progress-points` with `fall-y` and `equipment`. Unordered `respawn-points` save within three blocks.

## RiptideRush

Share a 7 × 9 raft across three rounds cycling the map pool. A fixed or random seed generates each course. The first round includes a [90-second lesson](08-riptide-introduction.md). The template sets 330 seconds over `games.yml` fallback `default-timer: 300`. Results last ten seconds and between-round spectating lasts five. Teammate collisions stay off as speed climbs in six steps from 2.2 to 5.2 blocks per second.

At ten blocks ahead, stages appear. Defaults are 14 walls, five puzzles with left red or right blue answers, eight stops for colors, dodges or sideways walls and five gates timed to lights and notes. One shield absorbs the first mistake and expires at 30% distance. After that, 20 consecutive ticks off deck (including more than half a block below it or in liquid), death or disconnect eliminate.

Survivors earn `elimination-step: 4` per earlier elimination, excluding simultaneous losses. The top three earn 100, 70 and 30 with shared ranks and skipped places.

In `riptiderush/map.yml` set `course.counts`, `stopped-allocation`, `movement`, `math`, `start-point` and `course.layout`. Variable lengths require both `course.finish-platform` snapshots. See [stage planning](06-riptide-stage-mechanics.md) and the [wall catalog](07-riptide-hitw-catalog.md).

## FrostbiteShowdown

Two to 16 teams of one to four play three rotating rounds. Reassign teammates across one to four zones each round to vary opponents. Collision stays off. Maps can override three minutes (`default-timer: 180`). Melee freezes enemies for five seconds (`freeze-seconds: 5`). Zero heat eliminates. Respawn immediately away from enemies with three seconds of warmth (`heat-seconds: 3`) and local enemy outlines. Water, lava and leaving bounds also trigger respawn.

Gold supplies refill every 30 seconds (`item-respawn-seconds: 30`). Approach to collect. Freezing clears items.

| Supply | Effect |
| --- | --- |
| Ice pick, sniper bow, frost snowball | Charged kill blocked by warmth, three freezing arrows or five-block area freeze |
| Avalanche, Siberian blast, frost trap, icicle | Slowing cloud, six-block freeze including self, six-second ice patch or melee freeze for two fresh items |
| Flame rod, beacon, return campfire, phoenix ember | 3.5 seconds of warmth, eight-second warm zone, automatic return and thaw if frozen within 30 seconds, or one prevented freeze that clears inventory without warmth |
| Tracker, invisibility, speed, mystery crate | Highlight nearest enemy for eight seconds, hide for ten until attacking, Speed III for 12 seconds or random supplies |

Only lethal freezes count (`kill: 6`), including disconnects while frozen. Rank team kills across zones. First through eleventh pay 60 down to 10 per teammate in steps of five. Ties share awards and skip places. Later ranks get zero. Set `spawn-points`, `item-points` and `replication` in arena zero of `frostbite-showdown/map.yml` with default spacing 256. See [coordinates](../04-development/01-development.md#coordinates).

## FrostHunter

Two to 16 teams form a ring. Hunt the next team and evade the hidden team behind you. When a target disappears, inherit its target. Play three rotating rounds of three minutes (`default-timer: 180`).

Explore unarmed for 30 seconds. Reconnects return to team spawn. When the hunt starts, outer ice gates open and each player receives a bow, ice pick, automatic floor plan and target compass. Central gates open with 90 seconds left. Teammates glow throughout and targets glow for the final 60 seconds. With multiple teams left at timeout, remove picks and keep shrinking for 20 seconds of overtime.

Arrows freeze targets or pursuers at 50 heat with five lost per second. Zero eliminates. Hitting unrelated teams wastes the shot and locks the bow for five seconds. A pick thaws teammates with two seconds of immunity or finishes frozen enemies. Both share 15 seconds of cooldown. Misses cost nothing. Optional `melee-rescue-heat` and `melee-chill-heat` adjust bare-hand effects.

Three border stages depend on time and surviving teams. Five seconds outside eliminates. On cold upper floors, ten seconds above after the shrink threshold causes natural freezing.

A frozen elimination, disconnect or frozen finish gives the freezer 28 and the finisher 12. One player can earn both. Natural cold awards only the finish. Survival gives 20. At least one freeze with no stray shots gives 16. Eliminated players keep accuracy and freeze points. Rank teams by survivors then later wipe. Average tied shares of 16 prizes from 320 to 16 and divide across the round roster. Entirely absent teams at hunt start are unranked.

Import and publish `frosthunter/map.yml` with `team-spawn-points`, `border.stages`, `gates` and optional `upper-floor`. Offhand plans render walls and paths at first spawn height. See [map overrides](03-map-editing.md#map-overrides).

## FrostbiteConquest

Fight for rotating objectives over three five-minute rounds (`round-limit-seconds: 300`) without overtime. Two to eight teams share one half. Nine to 16 split east and west. With 2 to 5 or 9 to 11 teams, open one hotspot per active half. Otherwise open two.

Collect supplies for ten seconds before contesting shore points. With five or nine to eleven teams, bridges open immediately. Otherwise they lower at 1:40. At 3:20 gangways drop, a double-value deck core replaces one shore point per half and supplies accelerate. Beams mark new points eight seconds early.

Players count after 0.5 seconds inside. Hold a unique numbers lead for three seconds to capture. Earn one energy per second or two on deck. Ties pause production and an empty point clears control. Basic attacks freeze enemies or rescue teammates. Freeze immobilizes for 1.2 seconds then slows for 2.8. Walk to cover or right-click to return to a team campfire. Four seconds without rescue, a charged pick shatter or falling into the sea sends players to the next five-second respawn wave with two seconds of protection. Rescue preserves items and grants 1.8 seconds of warmth. Nobody leaves permanently.

| Slot | Items |
| --- | --- |
| 1, attack | Sniper bow, frost snowball, five-shot avalanche, snowman worth one occupant with a teammate present, advanced charged pick |
| 2, support | Ice claws, jet boost, heat crossbow, advanced respawn campfire and phoenix ember |

Drop destroys an item. Sneak on a pad to swap. Regular pads refresh in 18 seconds or ten during overload. Advanced chests refresh in 30 or 16 with five seconds of warning.

Split `round-budget-points: 4800` by team count per half. Energy share gets 68% with a 50% denominator floor. Freezes, rescues and obstacle removal within 14 blocks earn 22%. Energy ranks in each half take 10%. Sum all three rounds.

Set spectator point, 16 `spawn-points`, 14 `objectives`, `supply-points` and tactical `item-points` in `map.yml`. List four `works.bridges` and eight `works.gangways` with inclusive `min` and `max` corners. Keep decks level, separate, traversable along Z and inside `bounds` with three clear blocks above. Set `works.water-y` within bounds below decks. Round down for the lowest claw layer and up for minimum campfire height.

## LaserBox

Each pair fights in its own enclosed arena for 90 seconds (`default-timer: 90`). An optional 90-second first lesson shares four lanes across pairs but isolates hits, cooldown and ammo. Choose guns for 15 seconds in round one. Preferences persist through opponent and copy changes.

Use [LaserShowdown](#lasershowdown) weapons, hotbar and eight-second spawn selection with the same locking conditions. Respawn after four seconds with four seconds of protection. Team helmets, chestplates and leggings omit boots so snow smoke works. Diamond chestplates show protection and iron shows shields. Teammates glow throughout. Supplies offer shields (`shield-hits: 1`), powder snow smoke, delayed blasts on up to two nearby active enemies and tracking pulses that reveal opponents for 3.5 seconds.

Each side starts at `initial-side-score: 50`. Kills transfer 5, 7 and 10 points across successive 30-second periods. Empty the opposing score or lead at timeout. A fully disconnected team forfeits. Kills pay 15 and wins add 40 each. Draws give everyone 15.

Set `left-spawn-point`, `right-spawn-point`, `supply-points` and `replication` in `laserbox/map.yml`. Optional `lesson` requires `spectator` and four nonoverlapping `lanes` with at least one entry in `spawns` inside inclusive `bounds.min` and `bounds.max`. All copies share these coordinates. Omit the section to skip practice. See [hits and trails](../03-reference/02-laser-weapons.md#hits-and-trails).

## SulfurSoccer

Two teams of one to four hit an adult sulfur cube carrying birch planks with bare hands. After rules, practice unscored for three minutes (`warmup-seconds: 180`). Reset scores for 12 minutes (`regulation-seconds: 720`) including goal restarts. Disconnection pauses until everyone returns. Skip practice with `/cc finale sulfursoccer start-direct <arena> <team1> <team2>` or cancel with `/cc finale sulfursoccer cancel`.

Never attack players, damage the field or use buckets or shears on the ball. A goal counts when the center enters goal air. Own goals benefit opponents. Reset invalid or out-of-bounds balls at center. Slot 9 supplies a reusable pearl with eight-second cooldown and no fall damage. Land inside bounds within two blocks above ground. Pearls disable during introductions, countdowns, pauses and penalties.

Reach `goals-to-win` (`default-goals-to-win: 5`) or lead at timeout. If tied, retain regulation scores and record penalties separately. Alternate four attempts each (`shootout-attempts: 4`), cycling smaller teams, then paired sudden death. Prepare for three seconds. Hit once within 15 seconds and allow eight for judgment. Shooters stay behind the line. Goalkeepers use slots 1 to 3 for left, center and right glass. Finals award `champion-team-points: 0` by default.

Set bounds, disjoint `left/right-area-pos1/2`, goal air `left/right-goal-pos1/2`, `ball-spawn-point` and `left/right-team-color-blocks` in `sulfursoccer/map.yml`. Goals need width three, height two, eight clear blocks ahead and one air block outside the opening. Supply four spawn references per team. Three spread automatically across midfield. Place the fourth outside goal on a separate quartz or white concrete marker with two clear blocks above.

## Virtual maps

PacketEvents reserves IDs 1,048,576 through 1,999,999 for Bingo cards including Worker, IAmNotARobot puzzles and the BuildMart, FrostbiteConquest and FrostHunter maps. Reconnects receive full images. Play updates only changed rectangles or icons.

- Bingo spectators left-click to cycle teams and return to the summary after the last. Right-click for task details.
- BuildMart uses the offhand for players and slot 5 for spectators. The 512 × 512 hall view marks unloaded terrain dark gray, self red and teammates green. The edge points toward you when outside.
- FrostbiteConquest offhand maps show the player's half with north up. Closed points show terrain only, upcoming points dashed cyan, empty points ice blue and contests amber hatching and crosses. Team discs and flags show control and production. Amber edge segments warn of challengers. Blue snowflakes mark frozen or slowed teammates.
