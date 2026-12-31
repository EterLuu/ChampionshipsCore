# ChampionshipsCore agent instructions

These rules apply to people and agents who change code, configuration or documentation in this repository. Before you start, read the [engineering standards](docs/04-development/11-engineering-constraints-and-standards.md). Then use the [documentation index](docs/README.md) to find the detailed design for your subsystem in `docs/`.

## Protect existing work

- Preserve the user's uncommitted changes.
- Do not change the configuration that a server currently uses.
- Keep real secrets out of code, documentation, logs and commit messages.
- Put one-off scripts, temporary logs and test reports in `/tmp`. Keep them outside the repository.
- If you change only documentation or static analysis scripts, skip packaging. Do not restart servers.

## Keep maps separate from code

To choose a repository, ask whether the change depends on the map. If points, routes, boundaries or mechanism parameters apply to one map, put them in that map's `map.yml` in ChampionshipsMaps. If the configuration cannot express the change, first add general fields and logic to read and validate them in Core. Then enter the actual values in ChampionshipsMaps.

Keep shared gameplay, the editor, runtime geometry calculations, blank configuration templates and reusable game assets in Core. Never branch on a real map name. Do not encode a specific layout in a constant table, generator, migration script or fallback for missing configuration.

Store each map's world, configuration, revision information and custom assets in the map repository. Keep world saves, chunks, structure files, map archives and coordinate exports outside the Core working directory. Even if Git ignores these files, make sure that build and sync scripts exclude them.

Use fictional arenas for tests. For example, test restaurant pathfinding with two rooms, a queue and a few tables. Do not copy a real floor plan and change only names or coordinate offsets. If a regression requires real maps, point `CC_TEMPLATE_BASELINE_ROOT` at an external read-only baseline. If needed, supply the map count through `CC_TEMPLATE_BASELINE_MAPS` and the chunk count through `CC_TEMPLATE_BASELINE_CHUNKS`.

If bots or test schedules need a specific map, supply its registered name through a local `--maps` list or the server's test schedule configuration. Read the selected revision's `map.yml` through `CC_ROBOT_MAP` for IAmNotARobot and `CC_CONQUEST_MAP` for FrostbiteConquest. Do not maintain a second set of coordinates in the client. See [suite commands and options](harness/protocol-client/README.md#suite-commands-and-options).

## Protect server details

Treat source code, comments, configuration defaults, scripts, tests, documentation and commit messages as public. Write examples that make sense without a particular machine's directories or naming conventions.

- State the base directory for each path. For example, put the plugin in `plugins/update/` under the main server's working directory.
- Refer to roles such as the main server, world server, proxy and bot host. Omit local absolute paths, control panel instance names, production hostnames, actual addresses, port mappings and container network names.
- Supply deployment differences through external configuration, environment variables, command-line arguments or local Compose overrides. Document only parameter names, general defaults and fictional examples.
- Preserve the exact client IDs, message channels and filenames that the protocol requires. Changing them can break communication.
- When troubleshooting, keep only the smallest example that reproduces the problem. Never paste raw configuration, production logs, player identity data or screenshots with real map locations.
- Report only the file location, type of problem and action taken. Do not repeat sensitive values.

## Place code in the owning module

The repository has a root POM and 13 submodules. Core dependencies run in one direction. `core-plugin` depends on `core-games`. `core-games` depends on `core-runtime`. `core-runtime` depends on `core-spi`. If the runtime refers to a specific game, adding or removing that game requires changes to shared code. The layout script rejects reverse dependencies.

| Area | Rule |
| --- | --- |
| Game code | Keep only the registration manager in the `games/<game>/` root package. Use separate subpackages for configuration, models, geometry, mechanics, runtime and presentation. |
| Local arenas | Register arenas through `ArenaSlotManager`. Keep each `ArenaSlot` across matches. Create a new `MatchSession` for each start. Put arena geometry in `VenueLayout`. Use `BoutFlow` to advance bouts within a match. |
| Remote world games | On Core, use `RemoteWorldManager`, `RemoteBingoSlot` and `RemoteMineHuntSlot`. See [world game packages](docs/04-development/01-development.md#world-game-packages). |
| Database access | Keep all SQL, DAOs and connection pools in the `database` package. |
| Player messages and operational logs | Put the text in YAML resources. Keep Chinese characters out of production Java source, including comments. |

Never call `ChampionshipsCore.getInstance()` internally. Pass services through constructor arguments or `RuntimePlugin` so unit tests can replace them. Keep the static entry point because the external CCAntiCheat plugin calls it. Preserve binary compatibility for public methods such as `getPrepareSessionManager()`.

Never call Bukkit `runTask*` in session or arena code. A directly scheduled task can run after the match ends and change the next match. Use `PhaseGraph`, `RoundTasks`, `SlotLifecycle` or `GameMapLifecycle` for timed and delayed tasks. They cancel the tasks when the phase or match ends.

Bind listeners to the match. Register session events through `EventScope`. Use `onMove` for movement and `phaseEvents` for listeners that apply to one phase. `MatchProtectionTrait` provides common protection. `ScopedEventRouter` shares the underlying subscriptions. Sidebars must read only the current match snapshot. Never store separate match state in a sidebar.

See [arenas and sessions by game](docs/04-development/06-game-integration.md#arenas-and-sessions-by-game) for each game's integration. Follow the package ownership rules in `DOMAIN_ROOTS` in `scripts/check-source-layout.py`. Never reintroduce types that the script lists as retired.

## Configuration and data

Core's data directory has exactly six top-level entries, `config.yml`, `config/`, `games/`, `templates/`, `state/` and `logs/`. Get paths through `RuntimePlugin.paths()` or `PluginPaths`. Do not construct paths by hand. See the [configuration reference](docs/03-operations/01-configuration-reference.md) for file responsibilities.

- Start each managed YAML file with an integer `dont-edit-this.version` header. If the header is missing, noninteger or outside the supported range, reject the file. Guessing the old structure can lose administrator changes. Use `ConfigUpgrade` to apply each `v -> v+1` step in order. Replace the original only after every step succeeds.
- Write positions as `{x, y, z, yaw, pitch}` and vectors as `{x, y, z}`. Allow at most 4 decimal places for coordinates and 2 for angles. Write zero without a minus sign. Use `ConfiguredLocation` and `LocationConfig` for reads and writes. Do not use coordinate strings or automatic Bukkit serialization.
- Include `world` only in `lobby.location` in `config.yml`. Store local coordinates in map templates. At match start, use `BaseGameConfig.runtimeView` to bind the world and apply the X/Z offset once. Bind the editor sandbox through `bindActiveRuntimeWorld` with zero offset at all times.
- Use `LobbyReturnLocations` to store return points in persistent player data. Never write them to configuration files.
- Use the PascalCase name from `GameTypeEnum.configurationName()` for game keys.
- Name message keys by meaning. Use lowercase letters and hyphens. Do not use numeric suffixes, class names or method names.
- Use semantic tags from `ThemePalette` for colors. Never use legacy color codes in YAML or production Java. Expand `%...%` parameters only once. Insert player input as plain text.

Before changing menus, messages or sidebars, read the [presentation resource contract](docs/04-development/09-presentation-resources.md).

## Map templates

Keep published `templates/<game>/<map>/revisions/rev_<N>/` directories read-only. Running worlds can share chunk files through hard links. An in-place edit can affect every match that uses that map.

- Edit maps in a separate sandbox. Use `PrepareSessionManager` to manage editing sessions and `TemplateEditorTarget` to identify the writable directory.
- Before publishing, make sure that both terrain and `world/entities/*.mca` are on disk. After publication, read the files from disk again to validate them.
- Use `/cc map` for the 21 local template games. On first entry, a blank map generates a 5×1×5 starting platform. No separate world selection is necessary.
- `StudioWorkbench` initially places a wooden axe in hotbar slot 1 and a compass in slot 9. Players can move, drop or replace either tool. Keep all nine slots available. Sneak and press F to open `StudioInspectorGui`. Allow `StudioPointBrush` to borrow the selected slot only during continuous point collection. Restore the original item afterward.
- Manage Bingo presets through `games.Bingo.presets`. MineHunt supports free play only. Keep both games out of Map Studio.
- After a Paper upgrade, never hard-link templates whose chunk format is outdated. Use `/cc map upgrade-world` to convert them into new revisions. If problems occur, use `/cc map rollback` to restore the previous revision.

See [map editing and publication](docs/02-games/03-map-editing.md) and [world templates and virtualization](docs/04-development/05-world-templates-and-virtualization.md).

## Match starts, zones and reconnects

Use the same argument parser, team validation and seat allocation for `/cc game start` and `/cc event start`. For regular games, calculate capacity from the registered roster. Players can be offline at the start. By default, finals require every player on both teams to be online. Only Dodgebolt permits `--force` to reduce this requirement to at least one online player per team.

Never select an undersized map automatically. Allow excess players only if an administrator explicitly names the map. Log a warning for that override. Test regular tournament maps with 16 teams of 4 players each.

Use `--arena auto|all|1,3` to select independent copies or zones within one match. Use `SubArenaScalingPolicy` to calculate zones from the team count each round. By default, grid games take the first `ceil(teams × available zones / 16)` available zones. Assign one exclusive lane per team in lane games. Limit warmup, mechanisms, boundaries and spectator destinations to `activeSubArenas`.

- If any startup step fails, release every resource reserved by that attempt.
- Teleport players to the destination world before changing their game mode. Otherwise the lobby protection plugin can reset the mode on exit.
- Record deaths synchronously in `PlayerDeathEvent`. If a dead player reconnects, complete native respawn before restoring state from the [reconnection table](docs/04-development/11-engineering-constraints-and-standards.md#reconnection-by-game).
- When a spectator respawns, keep the player hidden through teleportation. Restore equipment before revealing the player.
- Multiple LaserBox groups can use one tutorial world at the same time. Isolate events by group. Share spawn occupancy across all groups.

## Spectators and visibility

Apply the [spectator, entity visibility and Tab contract](docs/04-development/03-spectator-visibility-contract.md) to every game.

- Use real `GameMode.SPECTATOR` on the server for match spectators. Send `ADVENTURE` to all clients. Vanilla `/gamemode spectator` does not grant match spectator status.
- Let spectators see everyone, including invisible players and other spectators. Hide spectators from competitors. Each game determines which competitors can see each other.
- Keep every online player in Tab. Never remove a Tab entry when hiding an entity.
- On Core, use `SpectatorManager` and `PlayerVisibilityManager`. On Worker, use the current roster and `WorkerVisibilityManager`. Both sides share `SpectatorStateService` and `SpectatorProtocolGateway`. Game code must never maintain its own hidden list or call `hidePlayer` or `showPlayer` directly.
- In gameplay events, command handlers and scheduled scans, call `isGameplayParticipant` or the Worker equivalent. Otherwise a spectator can pick up items or trigger mechanisms.
- For same-world teleports of 3 blocks or more, use Blink-Cut to prevent other players from seeing movement through walls.
- Use [zone locator bars](docs/04-development/03-spectator-visibility-contract.md#locator-bars) only in HotyCodyDusky and ParkourTag.

On Paper, perform player and entity operations on the main thread. On Folia, use the thread that owns the entity.

## Shared Core and Worker changes

One Folia process hosts two world server slots, one for Bingo and one for MineHunt. Core sends the start manifest. Worker runs the match. Both use the same protocol, rules and presentation data. See [world server architecture](docs/01-getting-started/02-world-remote-architecture.md).

If a change affects the cross-server protocol, scoring, sidebars, Tab or shared resources, review the code, default resources, configuration and tests on both sides. If both sides change, deploy their artifacts together from the same build. Never mix builds.

## Tests and review

Keep unit tests and fixtures in the owning module's `src/test/java`. Put cross-module tests in the root package or the `integration` package of `core/core-plugin`. After moving classes, run a clean build so stale class files cannot hide errors.

Use the pinned Google Java Format with AOSP four-space indentation for Java. Use Ruff for Python.

If you add or remove documentation, update the [documentation index](docs/README.md). Preserve the table structures when you edit them. `GameTypeEnumTest` reads the three-column game guide table. `FormalEventMapResolverTest` reads the seven-column game integration table.

Before committing, run the commands that apply to your changes.

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
git diff --check
git diff --cached --check
```

Before committing, use `git status --short`, `git diff --cached --stat` and `git diff --cached` to inspect new files, binary assets and the actual staged changes. Look for numeric tables, test fixtures and documentation examples that can reproduce a real arena even after renaming. If you change build, image or sync scripts, inspect the files they actually include. Make sure that local maps, deployment configuration and runtime records stay out.

See [maintenance scripts](scripts/README.md) for command purposes and troubleshooting.

## Server deployment

Use the respective management consoles to inspect or restart the proxy, world server and main server. Manage tournament bots on the bot host with `cc-botctl`. Only cc-web assigns tournament bot teams. Do not change those assignments on game servers.

1. Before every restart, run `list` on the main server and world server and `glist` on the proxy. Make sure that all three results are 0 each time.
2. Update only affected servers in this order. Start with the proxy, then the world server, then the main server.
3. For AuthProxy, replace the file with the same name directly in `plugins/`. For Worker, Core and AuthBridge, put the new files in each server's `plugins/update/`.
4. Never overwrite running Paper or Folia plugin files. Do not leave backups in plugin directories.
5. Proceed to the next server only after the current one passes acceptance.

See the [rolling upgrade](docs/03-operations/01-deployment-and-migration.md#rolling-upgrade) for the procedure. Before deployment, use the [release checklist](docs/04-development/11-engineering-constraints-and-standards.md#release-checklist).
