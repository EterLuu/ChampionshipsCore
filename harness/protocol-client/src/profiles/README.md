# Game action profiles

Profiles turn a client's match phase and observed server state into inputs through `src/packets.js`. Until the first valid `cc:test_telemetry` frame, `src/phase.js` infers the phase from titles, action bars, system messages, and windows. Core and Worker decide rules, results, and scores. Profiles never invent coordinates or award points.

| Mode | What it exercises |
| --- | --- |
| `idle` | Login, AuthMe, keep-alive, and transfers without gameplay |
| `look` | Periodic view updates without movement |
| `walk` | Basic movement |
| `bingo-walk` | Legacy bounded movement with `onGround` |
| `game` | All 23 games by telemetry or start prompt. Set `CC_TEST_GAME` to select one. |
| `spectator-probe` | Visibility and blocked spectator interactions from an external observer |

## Input rules

1. Step physics at 20 Hz. Wait for login and teleport confirmation. Send no movement during transfers or from retired connections. Only the driver controls a two-seat vehicle.
2. Follow the allowed phases in `src/matrix.js`. Deduplicate votes by window ID and `window.revision`. After death, cooldown, or elimination, stop combat and world changes until the server confirms role and position.
3. During Blink-Cut, discard stale targets and read metadata and equipment again. An entity can disappear and return at a new location while the player stays online.
4. Release old chunks on world change. On lobby return, make sure that unreferenced caches shrink and clear. Stagger departures in batches. See the [competition supervisor](../../README.md#competition-supervisor).

The matrix combines each profile with `phaseActions` and `phaseMechanisms`. In `PROGRESS`, `actions` lists allowed inputs and `signatureActions` lists the evidence the report normally requires. The contract includes disconnect phases, preserved state, server evidence, scoring signals, and lifecycle checkpoints. Offline scenarios test each phase for every game.

## Game profiles

Use only targets from server packets. Track `spawn_entity`, `sync_entity_position`, `rel_entity_move`, `entity_move_look`, and `entity_teleport` for positions. Read block changes from `block_change` and inventory from `window_items`, `set_slot`, and `set_player_inventory`.

Approach targets beyond 4.5 blocks. Calculate `yaw` and `pitch` from the target position and send `look` before `attack` or `use_entity`. Select a sword, axe, bow, or trident from slots 36 through 44 with `held_item_slot`. Wait for inventory sync before combat. Use the profile's `stride` and `jumpEvery` for bounded movement. Pursuit follows the target in three dimensions.

| Game token | Actions and evidence |
| --- | --- |
| `battlebox` | Right-click the kit sign during preparation. Select a weapon, attack, and remove or place wool during play. |
| `lasershowdown`, `laserbox` | Choose a gun in preparation or play. Aim and shoot by weapon type or use melee. |
| `dodgebolt` | Find a dropped arrow, aim, draw, and release. |
| `skywars`, `skyblockle` | Open chests and confirm inventory space before melee or projectiles. For an unconfirmed slot, wait 12 ticks and retry at most once. |
| `buildmart` | Gather from the team list. Cache portal searches in batches of up to 384 candidate blocks per decision. Place and submit builds. Only noncompetitive synthetic fixtures alternate digging and placing at recent changes. |
| `sulfursoccer` | Target only `sulfur_cube` to kick or throw an ender pearl. |
| `dragoneggcarnival` | Approach and interact. After a pearl throw toward a gateway, wait for teleport or dimension change. |
| `parkourtag` | Select a role during preparation. Read the feather or eye of ender to decide whether to chase and tag or flee. |
| `tntrun` | Require chest-slot elytra before gliding. Stop resending once the server confirms flight. |
| `frostbite-conquest` | Rescue frozen teammates first. Choose supplies by distance, two-slot capacity, and replacement rules. Contest open points. |
| `hotycodydusky` | Read slot five, player and decoy helmets, item displays, and interaction entities. Spread out, flee carriers, or chase and use the slot-five skill while carrying. Count vest markers against the two available item slots. |
| `bingo` | Move and use items between interactions. Prefer reachable entities within 4.5 blocks. Dig only with permission, a reachable server block, and no suitable entity. |
| `craftingfeast` | Approach a waiting customer and right-click to take an order. With a menu and write permission, prepare ingredients, cook, serve, and deliver. |

For [Bingo regression](../../../../docs/05-validation/07-bingo-regression.md#managed-test-sessions), keep a teammate nearby throughout play. Require `move-ground`, `entity-interact`, and `use-item` in `PROGRESS` plus server inventory and scoreboard evidence.

[Crafting Feast](../../README.md#crafting-feast-and-live-commands) restores orders after reconnect to the same match, team, and venue. Compare each slot and cursor change during transfers. On timeout, close the window and sync again.

### I am not a ROBOT

Give each `iamnotarobot` connection its own [VerificationPickaxe](verification-pickaxe.js) for the warehouse pickaxe and square chisel. Call `start` with block coordinates and `WAREHOUSE` or `JOINT`. Each client tick, call `tick` with position and view before movement resolves. On exit, call `cancel()`.

For blocked or distant targets, use observed collision surfaces to reposition. The forklift's front stairs give access to higher blocks. With an active round on the display, a chisel, and permission to change blocks, select gray blocks that overlap the white pattern. Require the server to replace gray with air.

In the park, walk a patrol until the client has received a colored button, then approach and right-click it. The map file does not contain button positions.

Preserve continuous warehouse mining progress. Confirm material gains in inventory. For grouped deposits, compare the source slot and bucket total after each transfer. Return any excess to inventory.

### Frost Hunter

During peace, stay near spawn. Start hunting with a bow in hotbar slot 0 and a diamond pickaxe in slot 2. Identify prey from the target sidebar, scoreboard team, and dyed armor. Use `spawn_position` only for navigation. Lower the bow if a teammate or another team blocks the shot.

Use the pickaxe at close range to rescue or finish a target before aiming the bow. Continue shooting in overtime after the server removes the pickaxe. An `ice` display at a player indicates a freeze. `blue_ice` marks elimination. Stop immediately on an ice inventory or spectator mode.

Recompute the square border every tick from personal border packets. Keep four blocks of clearance. Assign separate destinations inside the next border. Group IDs in fours. Odd groups pause for 200 ticks every 400 ticks to let equally fast players meet.

Track `hunt-shot`, `ice-rescue`, `ice-finish`, and `border-retreat` under `mechanismPackets`. IDs with remainder 14 modulo 16 try one `wrong-shot` per round. Hidden hunter roles require a server warning or cooldown to prove a penalty. Remainder 15 waits just inside the wall until it passes for `border-linger`.

Under `serverEvidence`, count `freeze` from ice shells or inventory, `thaw` from the returning bow, `elimination` from residual ice or spectator mode, and `border` from border packets. Use server records for kills and points.

## Disconnect tests

Require observed block positions even during preparation. Restrict mining and placement by game, phase, and authorization. Waiting counts as no action. Keep client actions separate from per-phase `serverEvidence`.

Use `CC_TEST_DISCONNECT_PHASE` after a transition and `CC_TEST_RECONNECT_ATTEMPTS` for retries. Compare identity, team, mode, equipment, and round after reconnect. Inspect `phaseTransitions`, `mechanismPackets`, `injectedDisconnects`, deaths, and respawns.

```bash
CC_TEST_ACTION=game \
CC_TEST_GAME=buildmart \
CC_TEST_DISCONNECT_PHASE=PROGRESS \
npm run connect
```

After profile changes, update the [test matrix](../../../../docs/06-unattended-testing/02-game-test-matrix.md) and matching harness tests.
