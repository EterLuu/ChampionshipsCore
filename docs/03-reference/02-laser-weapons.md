# Laser weapons

Laser Box and Laser Showdown share weapons, ammunition, spread, hit detection, reloads, melee, and selection menus. Each game owns its arena, teams, scores, spectator scope, and item markers. The shared code runs on the Paper main thread. World Worker does not run these games.

## Weapon values

Full health is 100. `LaserHealth` mirrors combat health on the hearts and experience bar. Only the game decides eliminations. Players normally see other players within 48 blocks. Each weapon has a useful range inside that distance. The shotgun fires eight independent pellets. Its damage values apply to one pellet.

| Weapon | Body | Head | Legs | Shots per second | Magazine | Reload in seconds |
| --- | --- | --- | --- | --- | --- | --- |
| Sniper | 85 | 150 | 55 | 1.5 | 3 | 3 |
| Rifle | 40 | 75 | 25 | 5.25 | 12 | 2.5 |
| SMG | 18 | 30 | 11 | 15 | 25 | 2 |
| Machine gun | 20 | 32 | 14 | 10 | 60 | 3.5 |
| Shotgun | 17 | 21 | 12 | 2.5 | 6 | 2.5 |

Damage decreases with distance. All distances below use blocks.

| Weapon | Falloff starts | Maximum range | Damage left at maximum | Best range |
| --- | ---: | ---: | ---: | --- |
| Sniper | 0 | 80 | 96% | Beyond 30 |
| Rifle | 20 | 80 | 55% | 16 to 34 |
| SMG | 10 | 80 | 30% | 7 to 16 |
| Machine gun | 20 | 80 | 70% | 16 to 34, especially while crouched |
| Shotgun | 6 | 20 | 30% | Within 7 |

Only a sniper can eliminate a full-health player with one direct hit to the head. Through 42 blocks, a rifle needs three body hits or two headshots. Against full health without a shield, the SMG needs six body hits through 16 blocks and the machine gun needs five through 20. Both need four headshots in these ranges.

## Equipment and selection

| Hotbar slot | Item and use |
| --- | --- |
| 1 | Current gun. Its material identifies the weapon. |
| 2 | A stack of poppies counts remaining rounds. One wither rose marks an empty magazine. |
| 3 | Left-click with the diamond sword for melee. |
| 4 to 8 | Game items. The Laser Box tutorial places the other four guns in slots 4 to 7. |
| 9 | Compass to open weapon selection |

Use upright names for ammunition, empty magazines, and swords. The sword hides lore even if an old template includes it.

Both games open selection during the first 15-second countdown. Later rounds keep the previous choice and count down for five seconds. Players can move inside the arena and change guns throughout preparation.

At combat start and each respawn, the player has 160 ticks (eight seconds) to change guns. Firing, landing a melee hit, or taking actual enemy damage locks the selection. Fully blocked attacks do not count as damage. At timeout, an open menu stays usable until it closes. The compass cannot reset a lock. Each menu belongs to one connection, match, and life. Ignore old clicks after death, exit, or settlement.

Melee deals 34 damage with at least 12 ticks between valid hits. Three hits defeat a full-health opponent. A shield absorbs one strike and respawn protection blocks damage. Melee causes no knockback or laser slowdown. Cancel vanilla melee before damage and set the sword attack attribute to zero. Otherwise client hit prediction can interrupt the attacker's sprint.

## Shot processing

Each match creates a `LaserWeaponState` keyed by player UUID. The game tests whether the player can act before calling `shoot`. A shot can fire, wait for cooldown, reload, or report an unready weapon. Fractional tick deadlines maintain the average fire rate at 20 ticks per second.

After a successful shot, `LaserShotEngine.fire` calculates spread, obstruction, and hits. It combines damage per target before the game applies shields, protection, health, and scoring. Supply these rules through `LaserShotEngine.Context`.

| Callback | Responsibility |
| --- | --- |
| `current` | Confirm the arena, round, and shooter are still active. |
| `collidable` | Identify entities that block a ray. |
| `intercept` | Handle special objects such as smoke in Laser Box. |
| `enemy` | Identify targets that can take damage. |
| `beam` | Select viewers for the trail. |
| `pelletHit` | Count individual pellet hits. |
| `damage` | Apply combined damage with hit location and body region. |

The engine calls `current` before each pellet and damage application. An earlier hit can end a round. Friendly players stop rays without taking damage or counting as hits.

## Reload rules

An empty magazine reloads automatically. With ammunition left, press F to start a reload. Firing stays disabled during reload. Switching away from a partly full gun cancels the reload and allows immediate fire on return. Switching away from an empty gun pauses the reload and preserves progress until the player returns.

Call `hold` every tick, before a hotbar change, and before firing. Pass `null` without a gun. `LaserReloadFeedback` sends cooldown packets only at start, pause, cancellation, and completion. Each packet restarts the client animation. Use the action bar for remaining time.

| Transition | Method | Effect |
| --- | --- | --- |
| Change weapon in the same life | `equip` | Replace the magazine and clear reload progress. Keep the firing cooldown to prevent rapid swaps from bypassing it. |
| Start a life | `forget` | Clear ammunition, reload, burst, and melee state. |
| Reconnect alive | `setAmmo` | Restore remaining rounds after equipment. |
| End, abort, or release | `close` | Reject further actions. Create a fresh instance for the next match. |

Cancel game tasks and clear zoom, cooldown, and movement effects on death, exit, and match end. See [clocks and tasks](../04-development/07-match-lifecycle.md#clocks-and-tasks).

## Spread and movement

Spread reaches its maximum over the next three shots after the first. Eight ticks without firing restore initial accuracy. First, maximum, moving, and airborne values are angles in degrees.

| Weapon | First | Maximum | Crouch multiplier | Moving penalty | Airborne penalty |
| --- | ---: | ---: | ---: | ---: | ---: |
| Sniper | 0 | 0.1 | 0.70 | 2.0 | 10 |
| Rifle | 0 | 0.9 | 0.70 | 1.8 | 8 |
| SMG | 0.45 | 1.8 | 0.70 | 0.9 | 6 |
| Machine gun | 0.6 | 2.2 | 0.55 | 3.0 | 10 |
| Shotgun | 4.5 | 4.5 | 0.70 | 1.0 | 18 |

A scoped sniper multiplies base spread by 0.25. Without the scope, add six degrees even on a crouched first shot. Reloading closes the scope until completion or cancellation. The last shot uses the scope state at fire time. Zoom changes the client field of view and leaves movement attributes alone.

Movement penalties apply after base spread even with a scope. Crouching halves the grounded movement penalty only. Airborne spread fades over six ticks after landing. Use the larger remaining penalty.

`LaserStance` samples position each tick and averages three ticks of displacement to smooth jitter. A rise above 0.1 blocks or drop over 0.6 counts as airborne. Stairs and slabs count as movement. A step over four blocks resets sampling as a teleport. Avoid `Player.getVelocity()`. Paper often reports zero for walking and can keep a stale sprint-jump value for seconds.

| Held item | Effect |
| --- | --- |
| Rifle | None |
| Shotgun | Speed I |
| SMG, ammunition, sword, or empty hand | Speed II |
| Machine gun or sniper | Slowness I |
| Scoped sniper | Slowness III |

Hotbar changes update effects immediately. An unblocked laser hit reduces movement by one level for one second.

## Hits and trails

General ray tests expand the hitbox by 0.15 blocks. A headshot requires intersection with the actual head area, 0.4 blocks wide in the top 20% of the current hitbox. Crouching changes its height. The bottom 35% counts as legs. The rest, including shoulder and neck grazes, counts as body. A shotgun uses each pellet's hit region for damage. More than half the pellets that hit must strike the head to count the shot as a headshot.

- Laser Box uses team-colored trails within a copy. Laser Showdown uses pale neutral trails within a zone. Select viewers once per shot. Spectators can see trails within 64 blocks.
- Draw a particle every 1.25 blocks for the first 24 blocks, then every 2.25. Density does not affect ray accuracy.
- A damaging hit shows one dark red particle per target within 32 blocks, even for multiple pellets. Ordinary hits add no sound or crosshair marker. Kills add team particles, gold for a headshot, and a sound for the attacker.
- A bullet hit gives only the victim a 50% frost border. It fades linearly over 20 ticks (one second). Each new hit restarts at 50%. Server freeze values stay unchanged and the camera does not shake. Fully blocked shots trigger neither frost nor hit particles.

Respawn protection lasts 80 ticks, even after firing or using an item. The action bar shows remaining time. Laser Showdown excludes pellets blocked by this protection from accuracy and headshot rates. Kill messages use `games.LaserBox.hit` and `games.LaserBox.headshot`. Team-colored names alone avoid wrapping. Custom templates can include `%game%` and `%gun%`.

## Team visibility

Laser Box uses team leather for helmets and leggings. The chestplate is team leather normally, iron with a shield, and diamond during respawn protection. Do not issue leather boots. They let players stand on powder snow and defeat smoke cover.

Living teammates see each other's outlines through walls. Enemies appear only during tracking pulses. `LaserBoxOutlines` resends every ten ticks because client entity reloads lose glow. Clear outlines on exit and settlement.

`LaserNameTags` hides names in both games. For existing scoreboard teams, change only name visibility. Preserve membership, colors, prefixes, suffixes, and collision. Create a temporary team only when necessary. Restore only this match's changes so cleanup cannot affect later matches. Entity and Tab visibility stay independent.

## Respawn and scoring

Laser Showdown starts a new life with full health, ammunition, and protection on first entry or after the death countdown. A live reconnect keeps health, ammunition, and remaining protection. The match clock continues a pending death countdown during disconnects. Returning from outside the boundary resets only position, velocity, and fall distance.

Choose a spawn in the active zone. Avoid enemies within 12 blocks, enemy sight lines within 80, points used in the last five seconds, and locations within 16 blocks of the last death.

Each kill earns four points. At round end, team kills determine each member's bonus. The top tier earns 60 points. Each lower tier loses five down to ten. Equal totals share a tier and teams with zero kills still rank.

Laser Box pairs can share a tutorial map. Assign each new group to the least occupied of four lanes across all sessions. Keep weapon state, reloads, damage, and cooldowns separate. In tutorials and matches, restore players in this order to prevent visible gaps in equipment or position.

1. Keep the player hidden after respawn and clear velocity.
2. Teleport to a valid spawn.
3. Restore the weapon and team equipment.
4. Exit spectator state before restoring visibility.

## Source and tests

The [laser package](../../core/core-games/src/main/java/ink/ziip/championshipscore/games/laser) contains `LaserGun` for values and materials, `LaserGunMechanics` for spread and body regions, and `LaserGunItems` and `LaserEquipmentItems` for inventory. `LaserWeaponSelection` and `LaserGunMenu` handle choices. `LaserBeam`, `LaserZoom`, and `LaserKillFeedback` handle display effects.

Edit `laser.menus.gun-selection`, `buttons.laser-gun`, `laser.equipment.ammo`, and `laser.equipment.melee` in `config/gui.yml`. Gun text and announcements use `games.LaserBox` and `games.common.laser` in `config/message.yml`. See [item text](../04-development/09-presentation-resources.md#world-text-and-items).

After balance changes, compare [unit tests](../../core/core-games/src/test/java/ink/ziip/championshipscore/games/laser), especially `LaserGunTest`, with weapon descriptions and the range and magazine values in `harness/protocol-client/src/profiles/combat.js`. Follow the [visibility](../04-development/03-spectator-visibility-contract.md) and [UUID](../04-development/04-player-uuid-contract.md) contracts. Run [visibility tests](../05-validation/02-spectator-visibility-validation.md).
