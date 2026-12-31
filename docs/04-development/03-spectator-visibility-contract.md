# Spectators, visibility and Tab

Across all 23 games on Paper and Folia, the server roster determines participation. The protocol controls the displayed mode, the visibility manager evaluates each viewer and Tab lists every player online on that server. Hiding an entity leaves its Tab entry intact. A sidelined player can fly without triggering gameplay.

## Eligibility

Use `isGameplayParticipant` or the Worker equivalent at every gameplay entry. Team membership alone, spectator tools, client mode and cached `Player` objects cannot establish eligibility.

| Entry | Role |
| --- | --- |
| `/cc spectate` | Outside viewer without gameplay access |
| Elimination, finish or respawn delay | Roster member without gameplay access until restored |
| Reconnection or round break | Reassess the current connection, roster and round. |
| Manual `/gamemode spectator` | Vanilla spectator without match access. Preserve camera behavior and mode packets. Give no match controls. |

## Sideline reasons

Store `SidelineReason` and role together in immutable `ActorPresence` for roster members. Outside spectators have no reason.

| Reason | Use |
| --- | --- |
| `RESPAWNING` | Cooldown in LaserBox, LaserShowdown, DragonEggCarnival or FrostbiteConquest |
| `ELIMINATED` | Out for this round in TNTRun, SkyWars, RiptideRush, Dodgebolt and similar games |
| `FINISHED` | Goal complete in AceRace, TGTTOS or ParkourWarrior |
| `WAITING` | Decided match, introduction or round break |

FrostbiteShowdown normally marks death `ELIMINATED` and uses `RESPAWNING` only while retrying a failed return.

Use `RespawnAndSpectateTrait.sideline` for immediate transitions. In a death event, `deferSideline` records the role and reason now and handles respawn, teleport and UI next tick. Recheck connection, match, spectator session and request freshness. For existing viewers, update only the reason and destination. Preserve the original inventory snapshot.

Reasons explain status. Games own timers, ranks and finish order. Never branch on a reason for scoring, audio, protection or visibility. Reconstruct it from match records on reconnect and switch everyone to `WAITING` at round end. Core uses `SidelineLabels` for Tab, sidebars, menus and `/cc admin visibility`. `WorkerSeats.sideline` derives labels from the seat and [start snapshot](09-presentation-resources.md#remote-tasks-and-cards).

## Visibility

Viewers can see every tracked competitor in the same world regardless of team, invisibility, sprint or distance filters. Vanilla tracking still applies. Competitors never see spectator entities. Preserve game rules such as teammate-only ParkourWarrior, AceRace phase, proximity and sprint hiding, and RiptideRush invisibility. IAmNotARobot hides puzzle displays from their owners only. Teammates and viewers can see them.

Teleport menus change viewpoint. Neither preferences nor teleports can change roles, teams or cross-match access. Core uses roster and sideline records. Worker uses the current seat and revision.

### Spectator distance

Save the hotbar show/hide preference in player data per server. Hide suppresses all other spectators. For the default show mode, test match permission, world and vanilla tracking before measuring straight-line 3D distance.

| Distance in blocks | Other spectators |
| --- | --- |
| Below 2 | Hidden |
| 2 through 16 | Translucent model and gray role label |
| Above 16 through 32 | Translucent model only |
| Above 32 | Hidden |

Hide held items and equipment. Suppress particles, glow and hurt animations. Viewer-specific text displays identify outside spectators and all four sideline states.

### Client teams

Use PacketEvents to create a temporary team only on an authorized viewer connection when both parties are managed spectators and another viewer is visible. Include the viewer and visible spectators. Enable vanilla visibility of invisible teammates and suppress ordinary nameplates. Never mutate server teams. Other connections retain normal packets.

Every four ticks, sample position and tracking on the player's owning thread. Process server team packets and display changes in channel order. Track creation, reassignment, removal and dissolution per connection even during projection. If a real team claims the temporary name, remove and recreate the temporary team under another name before forwarding creation.

Remove membership and labels on tracking loss, world change, hiding, exit or return to play. When the last visible spectator leaves, restore the viewer's latest valid membership. Never replay dissolved teams. Switching back to show resends subdued snapshots. Returning players regain game equipment and glow. Retire all projections, entity IDs, labels and tasks on disconnect. A new connection requires fresh authorization. Restore remaining client state on plugin disable.

### Tab list

Order active players, pending respawns, eliminated or finished players, waiting players and outside spectators. Preserve portraits, names, teams, scores, latency and chat signatures. Remove entries only on disconnect. Reconnects must leave exactly one entry.

## Silent view

Coordinate sound packets lack a source player ID. RiptideRush enables `PlayerVisibilityState.discreetly()` to suppress `PLAYER` coordinate sounds such as footsteps, landings and splashes even for visible teammates. Send gameplay cues through an unaffected category such as `MASTER`.

Render both hands empty on other players but preserve armor. Vanilla normally sends only equipment changes, so resend visible equipment on entry and exit. Spectating takes precedence and immediately restores normal sounds and held items. Clear silent state on disconnect, release and shutdown.

Outside spectators, eliminated players and those awaiting respawn can emit one death sound at elimination but no world noises such as movement or equipment changes. Deliver ambient sounds, public countdowns, personal scores and respawn hints and followed-team cues. Exclude active-only alerts. Chat and titles continue. Real server spectator mode suppresses movement sounds. Flying invisibly in Adventure mode still produces them.

<a id="烫手鳕鱼与跑酷追击定位栏"></a>

## Locator bars

Only HotyCodyDusky during play and ParkourTag during active pursuit use `ScopedLocatorBar`. In the former, group entrants by assigned basin and external viewers by current active basin. In the latter, group each chaser with opposing runners. Spectators outside active basins and players outside the chase roster have no group. Normal visibility still hides spectator markers from competitors. Disable bars in the lobby, other 21 games and Worker.

Native locator calculations scan connections across a whole world, so disable them on Paper and Folia. Send only new, changed and removed markers every five ticks. Sample world, sneaking, invisibility, distance and headgear on Paper's main thread or the target entity thread on Folia. Send on the viewer thread. Clear markers immediately on arena, zone or world changes.

## Mode projection

`SpectatorStateService` saves and restores state. Managed spectators use server `GameMode.SPECTATOR`. They fly without collision, damage, pickups, spawning or sleep effects. Disable riding and camera attachment. Subtract elapsed viewing time from restored effects.

`SpectatorProtocolGateway` projects Adventure mode for controls and menus. Handle `PLAYER_INFO_UPDATE`, `CHANGE_GAME_STATE`, `JOIN_GAME` and `RESPAWN` together. Inspect new fields after Minecraft, Paper or PacketEvents upgrades. Editing Tab alone leaves controls and entities inconsistent. Clear participant invisibility flags for spectator clients only. Restore real data on exit.

## Blink-Cut and tracking

Clients interpolate remote moves over about three ticks, which can show players sliding through walls. For same-world teleports of at least three blocks (squared distance `9.0`), replace the tracked entity. Shorter moves use normal updates and world changes already rebuild entities.

1. Capture current viewers and destroy the old entity for them. Preserve Tab and the target's own entity.
2. Suppress stale position, rotation and velocity packets in transit.
3. After landing, capture `PlayerTrackingSnapshot` on the target thread. Recheck each viewer's connection, world, range, tracking and visibility.
4. Only for authorized viewers, send spawn, metadata, equipment and head direction in order.

On Folia use `SpectatorProtocolGateway.teleportAsync` for failures, cancellation and scheduling rejection. On disconnect, replacement teleport or visibility loss, an old request can clear only its own records. Destruction never guarantees a later reveal.

## Death, respawn and connection cleanup

In `PlayerDeathEvent`, synchronously record attribution, elimination and respawn deadline before a same-tick disconnect can lose them. Only movement, equipment and UI can wait. Never save corpse coordinates as a return point.

Use `RespawnAndSpectateTrait.restore` and `SpectatorManager.respawnParticipant` in order.

1. Keep the player hidden and clear velocity.
2. Teleport to a valid spawn.
3. Apply the game mode and equipment.
4. Release spectator state, reconcile visibility in both directions and restore glow.

A failure must never reveal the old position. `SpectatorSnapshot` distinguishes explicit invulnerability from transient Paper world-change protection.

On disconnect, save game and spectator state before gateway cleanup. Use PacketEvents disconnect as fallback. Match each cleanup to the connection object so old callbacks cannot delete a reconnect. Use one lock for connections and entity IDs. Never call Bukkit, send packets or wait for other threads under that lock.

On reconnect, use `PlayerStateService.needsRespawn` before [role recovery](11-engineering-constraints-and-standards.md#reconnection-by-game). If the match ended, use managed markers to return to the lobby. Preserve manual spectator mode.

## Owners and integration

| Owner | Responsibility |
| --- | --- |
| Core `SpectatorManager` | Identity, snapshots, controls, teleport and restoration |
| Core `SpectatorRouting` | Followed arena, switches and round breaks |
| Core `PlayerVisibilityManager` | Compute and apply per-viewer policy |
| Worker `WorkerRoster`, `WorkerMatchRegistry` | Membership, roles and request ordering |
| Worker `WorkerVisibilityManager` | Worker visibility |
| Shared `SpectatorStateService`, `SpectatorSnapshot` | Original state and restoration |
| Shared `SpectatorProtocolGateway` | Mode, entity, equipment and audio packets |

Games, commands and menus pass policies to managers. Never maintain additional hidden lists or call `hidePlayer`, `showPlayer`, `hideEntity` or `showEntity` directly.

Between rounds, spectators retain protection even after arena release. Query `SpectatorManager.areaOf` for the displayed arena and `GameManager.getPlayerSpectatorStatus` for retained identity. Expire old menus, viewers, sidebars, cards and teleport requests even when the next match reuses the arena object.

### Remote spectators

`RemoteWorldSpectators` sequences requests when viewers switch between Bingo and MineHunt. `WorkerRoster` accepts only the latest revision. Old removal requests cannot displace a newer seat.

The Worker exit button and `/cc spectate leave` use `WorkerSeats`. For right-click or inventory actions, validate slot and item marker. While reading the seat revision, recheck connection and spectator seat. Outside spectators send revisioned `spectator-leave`. Eliminated runners retain participant seats and leave as `voluntary`. Core coordinates return and roster changes. Old buttons cannot remove rejoined spectators. Temporary introduction spectators receive no button.

Before placing controls, move existing items into free slots. Without space, keep the original and skip the control. Restore only unchanged items to empty original slots. Restore remaining night vision duration. Exclude dead runners from compass tracking and prohibit targets across matches.

### Events and threads

`ScopedEventRouter` registers once per event and priority. Route by identity and recheck before each handler because an earlier one may eliminate in the same tick. `MatchProtectionTrait` handles drops, placement, breaking, interaction, pickups and damage. Lobby protection covers movement and falls between rounds.

Packet threads read prepared snapshots only. `SpectatorControlAction` switches to the player thread before checking connection and binding. Load teleport chunks asynchronously, then recheck player, match and request on Paper's main thread or Folia's owning entity thread. Never block on asynchronous results. Combine simultaneous role changes per viewer to avoid repeated full synchronization.

## Validation

```bash
python3 scripts/check-spectator-contract.py --strict
```

Inspect events, protection, periodic jobs and reconnect paths for every `GameTypeEnum` entry. For shared changes include Core, Worker, defaults and tests. For packets, reflection, Folia scheduling or dependency changes, run [multi-view validation](../05-validation/02-spectator-visibility-validation.md) on isolated servers. Resolve compatibility issues while preserving full Tab and real spectator mode.

| Transition | Required result |
| --- | --- |
| Join or reconnect | Correct roles and two-way visibility with no missing or duplicate entries |
| Introduction or countdown | Protection until actual return to play |
| Death and respawn | No spectator scoring or triggers. Restore equipment and visibility on return. |
| End, abort or reset | Clear tasks, controls and hidden relationships permanently for the old session. |
| Leave or transfer | Cancel pending teleports and retain UUID identity only. |
| Reload | No duplicate tasks or listeners |
| Disable or load mid-match | Invalidate callbacks and restore only confirmed members. |
