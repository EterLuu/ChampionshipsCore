# Map Studio

In the lobby, use `/cc map` with `cc.admin`. The overview lists the 21 local template games, their enabled state and counts of drafts and published maps. Select a game and left-click a map to edit. Browsing a disabled game leaves it disabled. Editing loads its manager on demand.

Every edit locks one map and runs in an isolated sandbox. Matches can still use its published revision. Keep `templates/<game>/<map>/revisions/rev_<N>/` read-only, including `map.yml`, `.mca` regions and `.schem` snapshots. Never write through a hard link. Back up the data directory and database during an idle period before major edits.

## Publish your first map

Leave matches, spectator mode and free-play queues first. Make sure that no official schedule reserves the map.

1. Run `/cc map create laserbox practice`. Core creates a draft and teleports you into its sandbox. You need no existing world.
2. Build source arena zero beside the platform. Select the whole structure with the WorldEdit axe. Sneak and press F. Under spatial tools, record bounds, both teams' spawns, spectator positions and supplies.
3. On the replication page, set the total copy count and sync all copies. Maintain only arena zero from now on.
4. Run `/cc map save`. Wait for success. Open validation, fix each error and inspect boundaries and views.
5. Run `/cc map publish` to publish and exit or add `--stay` to keep editing. [Start a match](02-game-start.md) to test spawning, spectators, reset and lobby return. Test official scoring in [isolation](../05-validation/06-lifecycle-regression.md).

Publishing syncs copies, validates configuration and confirms that modified chunks and `world/entities/*.mca` reach disk. Even after `--stay`, mount an independent copy from disk to inspect terrain, mechanism entities and passenger trees. See [editing and publication](../04-development/05-world-templates-and-virtualization.md#editing-and-publication).

## Open or create

Use the [command column](01-games.md) for `<game>`. Map names allow up to 32 characters. Reject leading underscores or dots, trailing dots, consecutive dots, path separators and control characters. Prefer lowercase names without spaces.

| Command | Result |
| --- | --- |
| `/cc map edit <game>` | List maps. Add `<map>` to enter directly. During editing, `/cc map` reopens the inspector. |
| `/cc map create <game> <map>` | Spawn above a 5 × 1 × 5 platform at the origin, Y=64. A sea lantern sits amid smooth stone or End stone bricks. |
| `/cc map create <game> <map> --clone <source>` | Copy the same game's saved draft world, configuration and assets. Without a draft world, use the published revision. Start a separate history. |
| `/cc map create <game> <map> --from-world <directory>` | Copy an unloaded, independent server world into a new map. Inspect points and layout afterward. |

Use only one creation flag. Players enter automatically. After console creation, enter with `/cc map edit`. Studio resumes the draft first. Otherwise it copies the current revision to `edit_<game>_<map>` with autosave off and isolated configuration and assets in `state/.edit-*`. Unpublished drafts cannot host matches.

## Collaborative building

The initiator owns the lock, inspector, point configuration and revisions. Saving or discarding affects everyone's work. Other idle administrators with `cc.admin` can teleport with `/tp <initiator>` and choose to join editing. Choosing a visit or closing the prompt gives read-only access. Both roles keep their inventory, mode and existing permission limits. Saving, course generation and BuildMart blueprint work pause collaborative writes.

Use `/cc map` to change roles. Visitors and builders can leave with `/cc map exit` without saving or closing the session. Reconfirm after a world change or disconnect. If the initiator leaves, disconnects, discards or publishes, everyone else returns to the lobby. Only the initiator stays with `--stay`. Others must rejoin.

## Inspector controls

Core saves the initiator's state, teleports them, then applies Creative mode and tools. The sandbox axe in slot 1 and compass in slot 9 can move, drop or be replaced. All nine slots remain usable.

| Action | Effect |
| --- | --- |
| Sneak + F | Open the four-page inspector or end point collection and return to the list. |
| Right-click a main-hand compass | Open the inspector. Sneak while clicking to save and stay. |
| `/cc map tool` | Restore missing tools to empty inventory slots. Make room first. |
| Enable the brush in a point list | Borrow the held slot. Right-click adds a point and left-click undoes the last. The action bar shows the count. Press Q or sneak + F to finish and restore the item. |

The top bar switches pages and shows game, map, revision, completeness and sync state. The bottom bar saves, discards, publishes with or without exit, or exits. Esc closes only the window.

### Positions and regions

Left-click to capture position and orientation, read a WorldEdit selection or open a list. Right-click a point to teleport or a region to restore the selection. Without a selection, Studio tries the region center and a particle outline. Shift-right-click clears the introduction point and restores the spectator fallback. Review list order before syncing. SulfurSoccer's team color block lists are optional. Stand on a target to record the block beneath you.

Use source coordinates relative to arena zero without world names or grid offsets. This includes BuildMart material manifests. Store positions as `{x, y, z, yaw, pitch}` with at most four decimal places for coordinates and two for angles. Blocks and corners use `{x, y, z}`.

### Replication

Single arenas need no replication. For multiple copies, define the source region first.

| Mode | Behavior |
| --- | --- |
| `PREBUILT` | Keep a fixed number of handmade arenas. Inspect each boundary, gap and spawn. |
| `GENERATED` | Keep arena zero, clear old copies and rebuild the rest. The first sync can read a missing source from the current WorldEdit selection. |

Only FrostbiteShowdown, LaserShowdown and HotyCodyDusky allow switching. Confirm with a second click within 15 seconds. Inspect the overwrite area before selecting generated mode. It can erase handmade structures. FrostbiteShowdown and LaserShowdown always use four arenas.

Source selection, count and source block edits mark copies pending. Sync to rebuild and preview. Publication syncs pending generated copies with a source before validation. After bulk external edits, sync manually because edits can bypass events.

### Map overrides

An empty `timer` inherits seconds from `config/games.yml`. Left-click adds 15 seconds and right-click removes 15 down to 10. Shift-left-click enters an exact value. Shift-right-click clears it. Left and right cycle enumerations. Changes apply to this map alone.

Other controls cover AceRace laps and fall height, TGTTOS countdown blocks, island borders, Dodgebolt shrinking, SulfurSoccer goals, BuildMart portal cooldowns, CraftingFeast arrivals and deliveries, TNTRun elimination height, HotyCodyDusky items and FrostHunter capacity.

For both island games, enter `shrink-time` rows in descending remaining seconds as `"start:end:target-radius:target-upper-height"`. The lower bound contracts in proportion to the upper bound's remaining distance from center height. Borders hold between intervals. Shift-right-click removes one row.

### Inspect, validate and publish

The bottom bar toggles the default spatial overlay. Every 15 ticks the editor alone receives up to 320 particles within 96 blocks without changing terrain. Green marks the source, purple other regions, cyan spectator points, gold introductions or single points and orange list entries. Move closer or teleport to inspect.

Click validation to rerun it or an error to open its page or list. Review current and previous revisions, consumption mode and draft status. If a previous revision exists, click twice within 15 seconds to save, exit and roll back.

| Command | Effect |
| --- | --- |
| `/cc map save` or `/cc map draft save` | Save the world, configuration and assets and keep editing. If blocks changed during saving, wait for success and save again as needed. |
| `/cc map publish` | Sync, validate, publish a read-only revision, clear the published draft and exit. Idle copies switch now. Active matches keep their revision until release. |
| `/cc map publish --stay` | Publish and stay. The next save bases a draft on the new revision. |
| `/cc map exit` | Save, restore location, inventory and mode, then release the sandbox and lock. Disconnect and shutdown also attempt cleanup. |
| `/cc map discard` | Delete unsaved changes and the saved local draft. Never-published maps also lose registration. The menu asks twice. The command takes effect immediately. |

See [Studio commands](../03-reference/01-commands.md#map-studio) for bulk maintenance.

## Bingo presets

Bingo and MineHunt generate all three dimensions outside Studio. Register Bingo names under `games.Bingo.presets` in `config/games.yml` and list event selections in `games.Bingo.formal-maps`. Presets own time limits, spawn spread and permanent effects. All presets share dimension borders and pregeneration radii. See [world game tuning](../03-operations/01-configuration-reference.md#world-game-tuning).

## Import, rollback and rename

- When no one edits the target, run `/cc map import <game> <map> <directory>` or Shift-left-click the list entry. Use an independent server directory with chunks, unloaded, unmounted and outside reserved worlds. Import creates a registration or replaces draft terrain while preserving configuration and assets. Inspect points before publishing.
- With editing closed, run `/cc map rollback <game> <map>` or Shift-right-click in the list. The previous revision must pass admission. The RiptideRush lesson needs valid configuration even if disabled. Success switches world, configuration and assets together. Failure changes nothing. Either result preserves the separate draft.
- Close all edits and free all copies and reservations. Wait for official play in this game to finish. Run `/cc map rename <game> <old> <new>` to migrate registration, templates, assets and database history [in one transaction](../04-development/05-world-templates-and-virtualization.md#map-renames).
- To remove only a draft, use `/cc map discard`. Right-clicking the same map twice within 30 seconds permanently deletes the registration, every published revision and the draft.

## Copy layouts

BattleBox, LaserBox, LaserShowdown, FrostbiteShowdown, ParkourTag, HotyCodyDusky, TNTRun, BuildMart, CraftingFeast and IAmNotARobot each save snapshots and layout per map.

| Game | Source and spacing |
| --- | --- |
| LaserBox | Include arena zero in the total. Copy along X by source width plus 128 blocks, rounded up to a chunk boundary. Maintain source spawns, spectator point, supplies and bounds. Allow half as many copies as teams per concurrent round. The optional shared `lesson` stays fixed. |
| FrostbiteShowdown and LaserShowdown | Generate a 2 × 2 grid. Add 128 to each X/Z dimension and align to chunks. Translate spawns and frost supplies. Inspect each prebuilt laser spawn. |
| ParkourTag | Provide A and B waiting points and mirrored tracks. On `right-area`, A chases B. Reverse on `left-area`. Each needs bounds, a chaser spawn and runner spawns. |
| TNTRun | The source defines paste origin, footprint and top height. Falling below `elimination-y` eliminates immediately. Negative and decimal heights work. |
| BuildMart | Keep the shared resource hall. Base zero supplies copies only. Assignable bases and command numbers start at 1. Set portal destinations in hall and base. |

## Agent workflow

Keep maps in the separate map repository. Record source arena coordinates and settings in each `map.yml`. Never edit server `templates/` directly.

1. Under Core data, stage a complete `world/` and `map.yml` in `state/incoming/<directory>/`. Include `assets/` if present. Omission means no assets. Use ASCII letters, digits, underscores and hyphens without a leading hyphen. Exclude symlinks throughout. Installation leaves input unchanged.
2. Wait for everyone to log off. Make sure that Studio has no sessions or jobs and that no match or reservation holds the map.
3. On Core's local console with `cc.admin`, run the install command.

```text
cc admin map-install <game> <map> <directory> [--publish] [--replace-draft]
```

The default saves a draft. Add `--publish` to make this revision the next Studio source. System maps require publication because they lack an editor. See [RiptideRush setup](08-riptide-introduction.md#setup).

Installation can replace earlier installer drafts. Studio saves, imports and clones count as manual drafts. The command stops and shows the base revision and server-local save time. Only after confirming replacement, add `--replace-draft`.

The console reports map, base or published revision and rollback target. New drafts show as unpublished. Logs progress through `START`, `VERIFIED`, `DRAFT` and `DONE` with `PUBLISHED rev_N` on publication. For failures, read the console reason or `FAILED` log. Failure before saving preserves the old draft and current revision. Failed publication of an existing map preserves the validated draft and current revision. A failed new install removes registration.

## Arena geometry

| Game | Acceptance criteria |
| --- | --- |
| HotyCodyDusky | Use `ceiling-offset` if set. Otherwise take the greatest relative Y among basin spawns, items and meteors. For a positive value round up and add 16, otherwise use 12. Spawns must be strictly below the ceiling and above any `safe-floor-offset`. Sync twice under the [entity rules](../04-development/11-engineering-constraints-and-standards.md#capacity-and-geometry). Counts, unique UUIDs and passenger trees must stay stable without preview or temporary tags. |
| TGTTOS | Select floor Y explicitly. Studio never searches downward. Require solid support and clear feet and head space in 64 distinct cells. Shuffle one per entrant. Overflow reuse cannot qualify a tournament map. |
| SkyWars and SkyBlockle | Fit a 3 × 3 glass floor, solid 3 × 3 landing below and 5 × 5 outer wall three high inside ±5 on each axis. Use plain glass and exclude decorative glass. For radius 90 keep walkable edges at R ≤ 87. Test drops on every island. |

## IAmNotARobot maps

Import a built world or clone a map. Each draft or revision keeps `world/` with `map.yml`. The server can start without maps. Plugin replacements leave construction to map authors.

Use `bounds` around all buildings and decorations of arena zero. Supply inclusive integer `min` and `max` corners with `x`, `y` and `z`. Positions include `yaw` and `pitch`, with Y at foot level. Set `spawns.spectator` per source. `replication.count` includes arena zero and accepts 1 through 16. Set integer displacement `replication.step` to prevent overlap.

Join the six `course` sections along +Z. Enclose only moving glass in gate boxes. Enter four recovery points per stage in seat order.

| Section | Required geometry |
| --- | --- |
| `entry.tracks` | Four ordered individual tracks. Each has bounds, a gate, four trigger and respawn pairs starting at the start line, a finish trigger and a waiting point. |
| `warehouse` | Match four entrances to tracks. Align three exits and include the passage beyond. List `partitions-x` left to right, two chests by console and four barrels by submission number. Anchor eight shelves at the lower middle block. Each north and south face holds two rows of three. |
| `slider.stations` | Order A through D. Set `screen` at the viewer's upper left backing block facing north or south, 16 blocks right and 8 down. `rail` faces east or west from the first grip across 23 blocks including the start. Place the froglight entrance one block behind. Set `outside` for exit. |
| `joint` | Gray faces east, white west. Anchor both at the northernmost lower contact block with matching Y and Z. Each is 9 × 7 × 7 with six blocks of engagement. Center `button` on a 3 × 3 north or south face with indicator columns on both sides. Put `ejection` on a safe X row. Center title, status and progress separately. |
| `park` | Set `area` from the first row behind the `joint` exit to the row before `exit`. Include the lowest and highest cells where players can stand. `exit` closes the way to the sprint. Leave out buttons, since the game places its own. The game searches the built park for places where a button can hang, players can reach it and its view is partly hidden. Publication needs 40 such places. Benches, planters, arches and beams with sturdy faces give good places. |
| `sprint.area` | Follow the inner track edge from foot level. Set `finish-z` to the first crossing row and `finish-spawns` to recovery points beyond it. |

Missing or out-of-range fields allow registration but need repairs before play. Follow paths in logs or Studio. Malformed coordinates or text lane counts cause the loader to log the field, skip this map and continue. Sync validates arena zero and rebuilds only other lanes. After interruption, `prepare.pending-lanes` marks cleanup ranges. Review count and sync again before publishing.

Inspect floors and headroom, frames and glass, containers and shelves, rails and screens, joints, park paths and sprint paths in every lane. The slider hall entrance can remain open when warehouse exits close. Repair reported coordinates in arena zero, sync and retest.

## Rule introductions

Official games announce shared rules from `config/rules.yml` under `games.<PascalCase>`. Manual starts skip them. Write `goal`, `play`, `score` and `tips` as one to four plain lines each, up to 30 characters per line. Global `titles` allow ten characters each. Core supplies game name, pagination, colors and prefix. See [introduction format](../04-development/06-game-integration.md#introduction-format).

Maps supply safe `spawns.introduction` (defaults to spectator spawn), `spawns.introduction-game-mode` and tutorial switches. Teleport before applying mode to avoid WorldGuard lobby overrides. Exit Studio before `/cc admin reload --confirm`. Atomic reload rejects missing games, unknown keys, long lines and embedded colors. Running presentations and remote matches keep their snapshots. See [RiptideRush planning](06-riptide-stage-mechanics.md) and [editor performance](../05-validation/05-riptide-editor-performance.md).

## BuildMart blueprints

In `/cc map edit buildmart <map>`, open the small structure editor under spatial tools. Existing designs load into base zero's first regular plot and retain name and stars. New designs need a name, start empty and receive automatic ratings. Studio teleports you there. Submit with the physical button, the menu or `/cc map save`. The menu can cancel construction. `/cc map exit` cancels unsubmitted work before saving the map draft and leaving. Success updates the library, restores the plot and returns you to the hall portal.

Submission compares blocks to `assets/material-manifest.yml`. Materials must be obtainable by gathering, supported crafting, smelting or stonecutting. Rejection preserves the work for repairs. Six opaque faces around a block trigger a warning. Slabs and stairs count by adjacent face. Glass leaves visibility open.

Select a finished build with WorldEdit to export, audit or preview.

```text
/cc map blueprints create <name> [stars]
/cc map blueprints audit <name|all> [map] [page]
/cc map blueprints preview <name|all> [map] [page]
```

Export ignores air and stores offsets from the minimum corner. Each dimension must fit seven blocks. Supply required support at export. Exclude decorative flooring but keep structural bases such as hulls, basket bottoms, dials, platforms, dance floors, plinths and local plant substrates. See [blueprint validation](../05-validation/04-buildmart-blueprint-validation.md) and [offline review](../../scripts/README.md#buildmart-review).

### Materials and protection

Each of three regular plots shows a material list three blocks above its submit button with two localized entries per line. Count double slabs twice, doors, beds and tall plants once each, and potted plants as pot plus plant. Gold plots omit lists and require a second main-hand confirmation.

Protect each regular and shared gold display volume of 7 × 7 × 7 plus its floor. Block cross-zone fluids and pistons. Validate every block of multi-block placements. Restore each material zone independently after 20 seconds without mining since its last harvest. Restore all at start and reset.

Copper never oxidizes during play. Matching and audits ignore wax. Saving strips wax and resets parts unavailable directly from matching oxidation blocks through crafting or cutting to unoxidized copper. These include bars, chains, chests, doors, golem statues, lanterns, trapdoors and lightning rods. Saving materials also removes wax and refreshes the manifest. If missing or stale, save the zone again before submission.

## Storage and upgrades

All paths start at `plugins/ChampionshipsCore/`. Each bundled `<game_slug>/map.yml` lists required fields. `replication` controls copies. Startup reads published configuration and matching assets and skips underscore-prefixed system templates.

| Path | Contents |
| --- | --- |
| `config.yml` and `config/` | Server configuration plus games, GUI, messages, rules and scoreboards |
| `games/bingo/` | `cards/`, `tags/` and `tierlists/` |
| `games/buildmart/blueprints/<name>.yml` | Shared designs compiled to `state/cache/buildmart-blueprints/<name>.ccbp`. Audits write `state/audits/buildmart/latest.json`. |
| `templates/<game>/<map>/manifest.yml` | Current and previous revisions, environment, consumption and fingerprint |
| `draft/` and `revisions/rev_<N>/` inside the template | Configuration, world and assets. Published revisions include `revision.yml`. |
| `state/` and `logs/` | Score WAL, Redis instance ID, default SQLite database, exports, `championshipscore.log` and `archive/` |

Draft `prepare.revision` starts at zero and tracks `draft/draft-meta.yml` field `based-on-revision`. Publication advances `prepare.revision` with `current-revision`. These are independent of `dont-edit-this.version` and the `world` layout, chunk DataVersion range and Paper build. After a major Paper upgrade, scan with `/cc map upgrade-world --all --dry-run`. Review layout, format, occupancy and free disk. Clear drafts and mounts before [converting each map](../03-operations/01-deployment-and-migration.md#upgrade-paper-worlds) with `/cc map upgrade-world <game> <map>`. Use rollback to revert.

Under `assets/`, regular copies use `schematics/arena.schem`, IAmNotARobot uses `schematics/venue.schem` and CraftingFeast uses `restaurant.schem`. BuildMart uses `schematics/base.schem`, `schematics/material-zones/` and `material-manifest.yml`.

In `config/message.yml`, edit `studio`, `studio.template.brush`, `<prefix:studio>` and `studio.games.<PascalCase>` for prompts and `catalog.games.<PascalCase>` for icons and colors. In `config/gui.yml`, use `map-editor.games.<PascalCase>` and `map-editor.menus.step-list.games.<PascalCase>` for layouts.
