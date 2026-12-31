# World templates and arena grids

For 21 local games, authors edit a sandbox and publish a read-only template. Matches use a shared world or a disposable copy. After play, Core restores the arena or removes the copy. Match damage cannot reach the template, and a new publication leaves live matches intact. [Bingo and MineHunt](#generated-worlds) create their own dimensions.

## Template storage

```text
templates/<game-slug>/<map>/
  manifest.yml
  revisions/rev_<N>/
    revision.yml
    world/
    map.yml
    assets/
  draft/
```

`manifest.yml` records current and previous revisions, environment and consumption mode. Each `revision.yml` describes its world. Load terrain, entities and points of interest from `world/` alongside the same revision's `map.yml` and `assets/`. The draft holds unpublished work.

Use `MapTemplateStore` for paths. A game and its exact registered map name identify a directory. Sanitize the map name only for runtime world names. Game directories use lowercase enum names except `DragonEggCarnival` → `decarnival`, `FrostbiteShowdown` → `frostbite-showdown` and `FrostbiteConquest` → `frostbite-conquest`. Commands can differ, as in `riptide` for `riptiderush`. Underscore-prefixed system maps such as `riptiderush/_introduction` stay outside ordinary pools.

`MapTemplateStore` serializes publication and rollback per map. Publishing advances `prepare.revision` in `map.yml` together with `current-revision`. In `draft-meta.yml`, `based-on-revision` records the base and `saved-at` the time. Zero denotes an unpublished map, editable but unavailable for matches. Only installer drafts carry `source: agent`. Studio saves, imports and clones omit that marker.

`Activation.canRollbackTo` loads a fresh game configuration and requires `isPrepareReady()`. RiptideRush's `_introduction` needs valid lesson configuration even if disabled. Store the eligible target in `previous-revision` or zero if none. [Rollback](../02-games/03-map-editing.md#import-rollback-and-rename) restores the manifest from target `revision.yml`. Retain the current, rollback and all still-leased revisions.

## World compatibility

Keep `dont-edit-this.version` for `ConfigUpgrade` independent of content pointers and the `world` file format. `TemplateWorldInspector` reads each chunk's DataVersion into `min-data-version` and `max-data-version`. `server-data-version` at publication alone cannot establish compatibility.

`format-version` distinguishes current root `region/` and `data/minecraft/` paths from legacy nested directories. `paper-world-version` comes from `paper-world.yml` with zero for missing data.

A server can rewrite old chunks on load. To keep rewrites out of published templates, `TemplateWorldFormat.canLink` permits hard links only when the server DataVersion is known, the layout is current, the oldest chunk meets the server level and any known Paper world format is current enough. Otherwise Core warns and copies the full world. Play can proceed with extra disk and preparation time.

### Offline upgrades

`/cc map upgrade-world` handles one published map at a time. It never downgrades or edits a published revision.

1. Create an independent copy and load at most four old chunks per batch.
2. Save and unload.
3. Compare terrain, entities and points of interest to the source. Reject missing or extra chunks.
4. Recheck manifest, draft and occupancy before publishing. See [Paper world upgrades](../03-operations/01-deployment-and-migration.md#upgrade-paper-worlds).

For `TemplateBaselineTest`, point `CC_TEMPLATE_BASELINE_ROOT` at a read-only baseline with `paper`, `worker` and `proxy` directories, each containing `plugins/`. Optionally set `CC_TEMPLATE_BASELINE_MAPS` and `CC_TEMPLATE_BASELINE_CHUNKS` for counts. Run `mvn test`.

## Coordinates and ownership

Keep points, bounds and mechanics in `map.yml`. Defaults, event pools and points awarded belong in `config/games.yml`. Put introductions in `config/rules.yml` and controls and prompts in `config/gui.yml` and `config/message.yml`.

Templates omit world names and grid offsets. Each `BaseGameConfig.runtimeView(world, dx, dz)` applies X/Z translation once, preserving Y and orientation. Bind the sandbox with zero offset and save [local coordinates](01-development.md#coordinates) only.

## World leases

`TemplateConsumptionMode.defaultFor` chooses a mode according to terrain changes. Override it per manifest with `consumption-mode`.

| Mode | Default games |
| --- | --- |
| `NON_CONSUMABLE` | AceRace, ParkourWarrior, ParkourTag, LaserBox, LaserShowdown, HotyCodyDusky, SulfurSoccer, CraftingFeast, IAmNotARobot, BattleBox, FrostHunter |
| `CONSUMABLE` | SkyWars, SkyBlockle, DragonEggCarnival, Dodgebolt, FrostbiteConquest, FrostbiteShowdown, RiptideRush, TNTRun, BuildMart, TGTTOS |

Load shared `inst_<game>_<map>_r<revision>` once per revision without autosave. Queue a replacement while an old world remains occupied. Switch after its final match and unload. Concurrent races render countdown gates separately per viewer without changing blocks.

For disposable `run_<game>_<short-id>`, `EphemeralWorldClone` prepares files off-thread and breaks writable links before the main thread mounts the world. After play, unload without saving. Before asynchronous deletion, confirm ownership to protect newer worlds with the same name.

1. Acquire `ArenaLease` to block unload and replacement. `ArenaSlotManager` can now create a session and register events.
2. Prepare files in the background and load on the main thread. Wait for `ready()` and every auxiliary dimension before teleports or block access.
3. `prepareMountedRun()` notifies the session, builds the layout and loads destinations.
4. After scoring, restore the arena before [unbinding the session](07-match-lifecycle.md#settlement-and-release). Skip restoration after cancellation before mount. Call `close()` on success, failure or cancellation.

Bind chunk tickets to the actual `World` object. Never release by name alone. LaserBox pairs share a tutorial world with separate sessions and leases. One pair cannot end another lesson. Only unload or switch revisions after all leases close.

### Loading and protection

Set `world-virtualization` in `config.yml`.

| Field | Default | Meaning |
| --- | --- | --- |
| `lazy-arena-loading` | `false` | Defer loading until first use when enabled. |
| `idle-unload-seconds` | 300 | Idle interval before unload eligibility |
| `ephemeral-cow-cloning` | `true` | Allow safe hard links for disposable worlds. |

Before unloading, inspect players, preparation jobs, editing, reservations and leases. Never unload the main lobby automatically. `RuntimeWorldProtectionListener` blocks edits by nonparticipants and editor commands such as WorldEdit. `ArenaWorldListener` controls spawning, growth, leaf decay and coral death. `StudioProtection` handles sandbox writes.

## Generated worlds

Bingo and MineHunt each use one generation of Overworld, Nether and End with a common seed. `ManagedWorldSlot` on Worker or local `ManagedWorldService` manages the whole set. Waiting players use a separate lobby.

1. Create all dimensions on the global thread. Apply borders and `.cc_world_managed` markers.
2. Pregenerate each dimension in order through Chunky. Pause at low TPS.
3. Write `.cc_world_ready` only after all finish. Reuse only the newest complete unused generation after restart. Remove readiness immediately on preparation or entry.

`MultiWorldPortalRouter` resolves destinations within the source generation. Scale Nether positions and clamp to borders. Protect the End landing near `(100, 0)`. Disable match portals in lobbies, pregenerating worlds and retired generations.

At match end, close portals, evacuate players and free chunks before switching. Never mix generations. Keep one per idle slot. On Folia, confirm no players, chunk users or active regions remain before unloading. Inspect each managed marker before deletion. If any dimension cannot close safely, preserve files for investigation. See [Worker reset](../../world/world-worker/README.md#world-reset).

## Round grids

`ScheduleWorlds` composes multiple rounds into one world so between-round teleports avoid repeated dimension loads. Each cell holds a round's map or fresh copy. `--arena 2,4` selects zones within the current cell. All maps must be published and share a consumption mode.

| Policy | Games |
| --- | --- |
| Fresh cell every round, even on repeats | TGTTOS, TNTRun, SkyWars, SkyBlockle |
| Grid across different maps, rebuild in place for repeats | RiptideRush, FrostbiteConquest, FrostbiteShowdown, BuildMart |
| Reset match state only | Remaining local games |

`AnvilGridComposer` places three cells per row with origins eight regions (4,096 blocks) apart. Translate chunks, entities and block entities together. `TemplateGeometry` uses terrain files, rejects symlinks and requires disjoint cells. `AnvilRegion` accepts valid unpadded ends but rejects truncation and corruption.

`GridCellBinding` stores template, revision and offset. Apply offsets through `runtimeView` without touching templates. Test negative coordinates, region crossings, repeated maps and early stops.

## Editing and publication

`PrepareSessionManager` manages permission, locks and sessions. One initiator holds the map lock. An official reservation blocks editing. `TemplateEditorTarget` copies the draft or current revision into `edit_<game>_<map>` with isolated configuration and assets. New blank maps get a 5 × 1 × 5 platform. Cloning copies a same-game saved draft or publication. Importing copies one unloaded, idle dimension. All create drafts that need validation and publication. See [Studio commands](../03-reference/01-commands.md#map-studio).

| Stage | Required evidence | On failure |
| --- | --- | --- |
| Open | Free map and valid base | Reject editing. |
| Save | Valid configuration, synced copies and flushed chunks and entities | Preserve draft and stop. |
| Stage | Complete world, mechanism entities, blueprints and assets | Remove incomplete staging. |
| Switch | Recheck files and base before updating `manifest.yml`. | Restore original manifest. |

[Console installation](../02-games/03-map-editing.md#agent-workflow) also locks the map and uses an isolated editor world. Validate through Studio or the system map manager. Flush, unload and remount the same world. Revalidate before saving a draft. Publish that snapshot unchanged.

### Visits

`PrepareListener` matches the world instance and active session before teleport. After a successful world change, `StudioVisits` calls `ActorPresenceRegistry.enterEditor` for each idle administrator's `StudioVisit` and prompts next tick. Visitors and collaborators share sidebar data. `getSession` never exposes the initiator's `PrepareSession`. Visits grant no tools, mode changes or inventory snapshots.

- In the main-thread callback recheck connection, permission, world object, locked session and one-use selection ID. Default to read-only and expire earlier prompts on reopen.
- `StudioProtection` blocks visitor building, items and entity interaction. Permit basic teleport, game mode and chat commands plus `/cc map` and `/cc map exit`. Plugins bypassing Bukkit events or submitting async edits must enforce access separately.
- Use `sourceChanged` for collaborator placements and breaks. Pause writes during draft saves, publication, blueprint construction and course generation.
- Leaving or disconnecting removes only that visit. Initiator exit revokes everyone and invokes `TemplateEditorTarget` evacuation and cleanup. New world instances with the same name require new authorization.

Run `StudioVisitsTest` and `TemplateEditorTargetTest`. With two administrators and one regular player, test denied teleport, default read-only access, confirmed building, switching back and individual exit. After reconnect, publish-and-stay or initiator disconnect, old prompts must remain invalid.

### Save and close

| Action | Draft and publication | Session |
| --- | --- | --- |
| Save | Update draft only. | Continue. |
| Publish | Commit draft as current revision. | Exit unless `--stay`. |
| Exit | Update draft only. | End and restore player. |
| Discard | Delete draft and remove never-published registrations. | End. |
| Rollback | Preserve draft and activate previous revision. | Requires no editor. |

`StudioReplication` distinguishes handmade `PREBUILT` from `GENERATED` copies. Source region, block or count changes mark generated copies pending. `prepare.replica-extent` and `prepare.replica-source` retain old bounds for cleanup across restarts. Sync manually or automatically before publication. Stop publication on failure.

`PrepareWrites` matches session and request numbers for saves, previews and trials across ticks. Discard canceled or superseded results. At shutdown, `PrepareSessionManager` immediately cancels writes, closes sandboxes and frees locks. No cleanup can depend on another tick. See [Map Studio](../02-games/03-map-editing.md).

## Map renames

`/cc map rename <game> <old> <new>` changes templates, event pools and history. WorldGuard and FAWE directories remain outside the transaction. Require no editing sessions, active target matches, official schedule for this game or overlapping rename. Use at most 32 characters. Reject leading underscores, case-only changes, slashes, backslashes, colons, asterisks, question marks, double quotes, angle brackets and pipes.

1. Lock both names, remove old arenas and drain daily records and championship scores.
2. Update pending score journal names and move the template directory.
3. Update the draft and `config/games.yml` pool. Register arenas again.
4. In a background database transaction, update history while retaining map IDs. Open the new map after commit.
5. Reload daily statistics and publish a leaderboard snapshot.

Update `player_points.area`, the `map` column of `daily_match_results`, `daily_player_records`, `daily_map_player_stats` and `daily_pkw_records`, and the name in `cc_maps`.

Main-thread steps time out after 30 seconds. Before commit, reverse completed steps on failure. Log failed reversals and continue remaining ones. Never overwrite a conflicting recovery target. After commit, menu or cache failure leaves the rename in force.

For existing daily records, sum counts, maximize scores and minimize times. Compare parkour result first and time on ties. Register new map-bearing tables in `MapRecordRenameMigration`. Keep new assets under revision `assets/` with filenames independent of registered names.

## Template normalization and blueprint cache

`TemplateConfigNormalizer` checks coordinates, field order, precision and revision in memory. Persist corrections through a new draft and publication.

`BuildMartBlueprint` shares YAML from `games/buildmart/blueprints/` across maps. Read `.ccbp` under `state/cache/buildmart-blueprints/` when at least as new as the source. Otherwise regenerate from YAML. Standalone caches also work.

The `CCBP001` file signature precedes GZIP-compressed block states, relative coordinates, name and stars. Coordinates and indices use variable-length integers. See [blueprint validation](../05-validation/04-buildmart-blueprint-validation.md).
