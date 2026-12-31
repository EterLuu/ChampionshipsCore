# Test spectators and player visibility

Games decide when players become spectators and regain eligibility. Shared managers enforce the [visibility contract](../04-development/03-spectator-visibility-contract.md). Test direct calls, scans and delayed callbacks as well as Bukkit cancellation. Record whether each observation came from source, offline protocol tests, isolated servers or live review. Real packet behavior needs real clients.

## Eligibility by game

Extend this table with every new `GameTypeEnum` entry.

| Game | Test these paths |
| --- | --- |
| `Bingo` | Task scans, event signals, potions, fireworks, reconnect and read-only cards on both Core and Worker |
| `MineHunt` | Stop compass tracking after runner elimination. Keep spectators in their selected slot and preserve Tab through reconnect and other-slot replacement. |
| `IAmNotARobot` | Four seats, lane capacity, introduction, checkpoints, finish, warehouse collection and submission, rail partners, assembly, park buttons and item cleanup |
| `CraftingFeast` | Restaurant capacity, unscored tutorial, kitchen recovery, ingredients, customer delivery, stations, pickup shelves and cleanup |
| `BuildMart` | Submission, collection, bucket filling, placement, launch pads and delayed supplies |
| `BattleBox` | Damage, wool removal and placement, elimination, reconnect and round reset |
| `ParkourTag` | Hunter selection, touch capture, skills, elimination and return next round |
| `ParkourWarrior` | Direct checkpoint calls, finish, death recovery and teammate visibility |
| `SkyWars` | Continuous shrinkage, border damage, combat, void elimination and cleanup |
| `SkyBlockle` | Staged shrinkage, happy ghast access and riding, elimination and entity cleanup |
| `TGTTOS` | Direct finish chicken hits, collisions, damage and movement |
| `TNTRun` | Delayed block removal, fall boundary, elimination, reconnect and bounds |
| `LaserShowdown` | Hits, zone, death deadline and weapon choice. Reconnect after cooldown and respawn exactly once. |
| `DragonEggCarnival` | Quit on the death tick. Keep cooldown and crystal eligibility. Pay kill and finish rewards once. |
| `HotyCodyDusky` | Holder selection, periodic damage, cross-zone transfers and duplicate deaths |
| `Dodgebolt` | Elimination, round reset, arrow pickup, shooting and referee commands |
| `AceRace` | Checkpoints, finish, start visibility, distance and sprint outline |
| `RiptideRush` | Math, color pads, rhythm gates, collisions, falls, silent camera and phase bonuses |
| `FrostbiteShowdown` | Freeze, cold exposure, supplies, shooter eligibility and direct respawn |
| `FrostHunter` | Frozen action locks, thaw and finish attribution, individual bounds, ice gates, eliminated spectators and cleanup |
| `FrostbiteConquest` | Capture, contest, scoring, cold elimination, wave return, reconnect and cleanup |
| `LaserBox` | Separate tutorial and competition cooldowns. On four shared lanes inspect pair-specific hits, shared spawns, departure and readmission. |
| `SulfurSoccer` | Practice kicks, disconnect pause, delayed pearls, shootout goalkeeper rights and reconnect |

## Four client perspectives

On isolated Paper and Folia, connect an active player, an eliminated participant, an outside spectator and an invisible competitor. Record server and PacketEvents builds, mode packets, Tab, metadata and thread logs for each.

1. Use `/gamemode spectator` as administrator. Preserve vanilla camera, inventory, packets and Tab. Join managed viewing and leave. Require the client to switch to Adventure and back to Spectator even when server mode stays constant.
2. Start a match and a final and test login. Leave uncommitted lobby players in place. Carry existing viewers into the next official round.
3. Require spectators to see invisible competitors and subdued fellow viewers. Players must see no spectators. Apply game rules to others. Retain every online Tab entry with avatar, name, team or score, latency, ordering and signed profile until actual logout.
4. Keep server `GameMode.SPECTATOR` while login, mode, player info, respawn and dimension packets show Adventure to self and others. Restore metadata and prior state on exit. Never restart or extend timed effects.
5. Exercise join, quit, reconnect, hot loading, death, normal finish, abort, reload and plugin reinstall. Reject stale listeners or visibility.
6. Compare [locator bars](../04-development/03-spectator-visibility-contract.md#locator-bars). HotyCodyDusky targets must share match, basin and visibility session. Refresh immediately on spectator basin changes. ParkourTag enables only during `PROGRESS`. Group 0 pairs left hunter with right runners. Group 1 reverses this. Switch hunters, copies and outside viewers and leave without stale marks.
7. Include invisible, sneaking, headgear, stationary and spectator targets, game changes and full Tab. Disable locators in lobby, other 21 games and Worker. Inspect Paper packet filtering and Folia entity ownership for collection and delivery.

## Viewer preferences and commands

Set two viewers to opposite preferences. Test each direction at 1.99, 2, 16, 16.01, 32 and 32.01 blocks against the [distance rules](../04-development/03-spectator-visibility-contract.md#spectator-distance). Inspect model, equipment and nameplate. Toggle twice to restore translucent models without gear or held items. Reconnect to test persistence. First-time viewers default to visible. Competitors receive no spectator names or virtual teams.

Join a team before viewing, change teams, leave, disband, recreate the name and hand off across games. Test elimination, respawn, departure, same-UUID reconnect and disable. Preserve real teams and ordinary clients. Restore current membership and clear virtual names on exit. Eliminate a player after paging the menu. Old icons must never trigger another category. Inspect Tab order, zone counts, sidebar identity and team.

- On Worker, complete `/cc ` as an ordinary player. Expect only `play` and `spectate`, both with `leave`. Admins also get `world reload`, `game stop`, slot names and `--confirm`. Invalid parameters must omit player suggestions.
- In Bingo and MineHunt use the exit control by right-click and inventory click. Compare event, revision and return with `/cc spectate leave`. Delay a previous click through reentry and preserve the new seat.
- Have an eliminated runner exit. Treat the original seat as voluntary departure. Test hotbar conflict and full inventory without losing restored items.

## Blink-Cut and respawn

On both servers capture packets for self, teammate, policy-hidden opponent and outside viewer within tracking range in the same world. Tag packets with connection, entity ID, world and tick. Compare [tracking snapshots](../04-development/03-spectator-visibility-contract.md#blink-cut-and-tracking).

| Action | Required result |
| --- | --- |
| Teleport 2.99, 3.00 and 3.01 blocks and vertically | At three blocks or more destroy the entity for visible trackers first. After arrival rebuild position, metadata, equipment and head rotation. Block teleport, position sync, relative movement and velocity leaks and three-tick wall trails. |
| Change visibility, teleport again, switch dimension or quit mid-flight | Show only the last valid result. Preserve Tab and hidden opponents without flashes. |
| Cooldown expires | Hide, zero velocity and teleport. Apply mode and equipment after landing. Reveal and glow last. Reject corpse flashes, unequipped frames and duplicate rewards. |
| Quit on death tick | Record deadline or elimination synchronously. Complete vanilla respawn before restoring round state. Reject corpse destinations, skipped cooldowns, double scores and stuck death screens. |
| Leave invisible or viewing and reconnect after finish | Return to clean Adventure lobby without flight, collision defects, invisibility, permanent invulnerability or managed markers. Preserve manual vanilla spectator state. |
| Fast same-UUID reconnect and reused entity IDs | Retire old callbacks and packet fallbacks once per connection object. Preserve new visibility and profiles. |

On Folia, test scheduling refusal, retired entities and shutdown. Require correct entity threads without cross-region access, deadlock, ownership exceptions or pending reveals. Cancel in-flight requests on exit or disconnect. Rapid selection must replace earlier targets immediately. Old arena cleanup must leave new sessions intact.

## Settlement and handoff

Reconnect a player and outside viewer during settlement. Inspect server mode, teleport controls, full Tab and frozen results sidebar. After handoff keep sidebars only for the new roster. Late quits cannot clear new connections. Follow [entity and session ownership](../04-development/10-bingo-development.md#sessions-and-entity-threads) for remote transfer and results.

Run from the repository root. For shared changes, compare default resources and deployment configuration on Core and Worker. Follow the [development guide](../04-development/01-development.md) for packaging and restart order.

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test
```
