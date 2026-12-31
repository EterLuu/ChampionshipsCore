# Architecture and development

Core owns the roster, schedule and scores. The optional World Worker runs matches from Core manifests and returns events and results through Redis Streams. A Worker restart leaves the official records on Core. Before making changes, read the [engineering standards](11-engineering-constraints-and-standards.md).

Build the root POM and 13 Maven modules with the JDK from [pom.xml](../../pom.xml). The independent Node.js project in `harness/protocol-client` runs protocol tests and competition bots.

| Process | Components | Responsibility |
| --- | --- | --- |
| Paper | Core, AuthBridge | Tournaments, 21 template games, local world games and optional account sync |
| Folia | World Worker | Remote Bingo and MineHunt worlds |
| BungeeCord | AuthProxy | Admission and backend routing |
| Node.js | Protocol client | Test players and registered bots |

## Modules

Keep dependencies flowing from `core-plugin` to `core-games` to `core-runtime` to `core-spi`. Request game behavior through SPI interfaces. Inject services through constructors and `RuntimePlugin`. Reserve `ChampionshipsCore.getInstance()` for external plugins.

| Module | Responsibility |
| --- | --- |
| `shared/common` | Messages, manifests, state machines, deterministic IDs and display models |
| `shared/platform-bukkit` | Shared scheduling, player state, worlds and rendering |
| `shared/redis` | Streams, retries, dead letters and chat |
| `world/bingo-rules` | Task evaluation, scores, rankings and result validation |
| `world/minehunt-rules` | Teams, tracking and outcomes |
| `world/world-worker` | Folia plugin, worlds and remote matches |
| `world/world-loadtest` | Isolated chunk and entity load tests |
| `core/core-spi` | Game, host, identity event and test lease interfaces |
| `core/core-runtime` | Maps, schedules, teams, free play, commands and storage |
| `core/core-games` | Game rules, Studio flows and blueprint commands |
| `core/core-plugin` | Paper entry, service assembly and final JAR |
| `auth/auth-proxy` | BungeeCord admission |
| `auth/auth-bridge` | Paper account sync |

Both rule modules run without Bukkit for fast tests and identical outcomes on both servers. For shared protocol, presentation, spectator or world changes, review implementations, defaults, upgrades and tests on both sides.

Register games, commands and placeholders through `GameRegistry`, `CommandContributor` and `PlaceholderContributor`. Use `manager(GameModule.ACE_RACE)` for a known game or `getAreaManager(game)` when only the enum is available.

Each production package belongs to one module. Only the registration manager lives in `games/<game>/`. Put configuration, rules, state and presentation in subpackages. Mirror unit tests and fixtures in that module's `src/test/java`. Put cross-module tests in `core/core-plugin`. When moving classes, move tests and clean the build to remove stale `.class` files. `scripts/check-source-layout.py` enforces ownership.

### Match structure

| Owner | Role |
| --- | --- |
| `ArenaSlotManager`, `ArenaSlot` | Register maps and allocate or release persistent arenas. |
| `SessionFactory`, `MatchSession` | Create fresh game state per start. `BoutFlow` advances bouts within it. |
| `EventScope`, `ScopedEventRouter` | Route Bukkit events to the owning match. |
| `PhaseGraph`, `RoundTasks`, `SlotLifecycle` | Manage phases, timers, cleanup and restoration. |

Use phase or round tasks for timers. Direct Bukkit `runTask*` calls can survive cancellation and change the next match. For remote execution, `RemoteBingoSlot` and `RemoteMineHuntSlot` track games whose live state belongs to Worker. See [arenas and sessions by game](06-game-integration.md#arenas-and-sessions-by-game).

<a id="世界游戏包结构"></a>

### World game packages

All packages below share `ink.ziip.championshipscore`. To diagnose a transfer, find the session by match ID and trace Core registration, Redis delivery, [Worker](../../world/world-worker/README.md) execution and returned results.

| Packages | Contents |
| --- | --- |
| `protocol`, `protocol.model`, `protocol.codec`, `protocol.transport` | Messages, snapshots, codecs and transport |
| `protocol.bingo`, `protocol.minehunt`, `protocol.bingo.rules` | Manifests, events and Bingo rules |
| `games.world.execution`, `games.world.bingo` | Core seats, viewers, round handoff and scoring |
| `core.daily` | Queues, parties, lobby, records and web sync |
| `platform.bukkit.world` | World groups, pregeneration, mounting, retirement and portals |
| `platform.bukkit.bingo` | Observers, supplies, world behavior, displays and cards |
| `minehunt.rules`, `platform.bukkit.minehunt` | Teams, tracking, replay, results, compass and Bukkit events |
| `worker.session` | Admission, connections and sessions |
| `worker.runtime.bingo`, `worker.runtime.minehunt` | Worker execution |

### External binary compatibility

CCAntiCheat links these types in its bytecode. Changing a signature can fail at runtime. Preserve names, parameters, return types and static declarations for `ChampionshipsCore.getInstance()`, `getGameManager()`, `getPlayerManager()`, `getTeamManager()`, `getPrepareSessionManager()` and team queries returning `ChampionshipTeam`. Before moving types, update and test the external plugin and release both together.

| Type | Package under the common prefix |
| --- | --- |
| `ChampionshipsCore` | Root |
| `GameManager` | `core.game.manager` |
| `GameTypeEnum` | `spi.game` |
| `PlayerManager` | `core.player` |
| `TeamManager`, `ChampionshipTeam` | `api.team` |

## Startup

Core keeps database, network and map waits off the main thread. Login stays closed until readiness.

1. `ChampionshipsCore` inspects data paths and creates `CoreServices`. `LifecycleGraph` orders dependencies and rejects missing services or cycles.
2. `DatabaseManager.loadAsync()` connects and migrates schemas in the background. Business services start back on the main thread.
3. `CoreServices.awaitStartupReadiness()` waits concurrently for initial maps, enabled Redis and remote services. Remote failure or a ten-second timeout logs degraded status and retries in the background while local games remain usable. Maps must finish loading.
4. On the main thread, confirm that the plugin still runs. `BootstrapAdmissionGate` opens login and logs `[Bootstrap] 启动 | 加载完成`.

Shutdown reverses startup order, including after partial failure. `isLoaded()` means services are assembled. Use the admission gate for login readiness.

## Data and configuration

Use `RuntimePlugin.paths()` for the six `PluginPaths` roots. Keep Chinese text out of production Java, including comments and strings. Store player copy and log templates in YAML.

| Root | Contents |
| --- | --- |
| `config.yml` | Deployment, database and remote connections |
| `config/` | Games, rules, messages, menus, sidebars and free play |
| `games/` | Bingo tasks, blueprints, structures and tutorials |
| `templates/` | Drafts and read-only revisions |
| `state/` | SQLite, score journals, edit workspaces and exports |
| `logs/` | Logs and archives |

In `config/` use `games.yml` under `games.<PascalCase>` for numbers and official maps, `rules.yml` for explanations and `gui.yml` for menus and item styles. In `message.yml` use `games.<PascalCase>` and `logs.games.<PascalCase>` for messages and logs. `GameDisplayCatalog` shares `catalog.games.<PascalCase>` names and descriptions across voting, spectating, free play and Studio. See [presentation](09-presentation-resources.md) and [configuration](../03-operations/01-configuration-reference.md).

`ConfigUpgrade` reads `dont-edit-this.version`, upgrades in memory, preserves local values and secrets and replaces files only on success. Declare groups with `@ConfigSections` and `ConfigurationFields`. Reload validates the complete document before replacing `CoreConfigSnapshot`. Invalid fields leave the old snapshot active.

Keep SQL, pools, migrations and DAOs in `database`. Commands and menus authorize, parse and call services. Update `ChampionshipPermissions`, `plugin.yml`, help, completion, console behavior and the [command reference](../03-reference/01-commands.md) together.

## Coordinates

All 21 template games use local coordinates without world names or grid offsets. Use ordered YAML mappings. Blocks and corners need only `{x, y, z}`.

```yaml
spawn: {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
spawn-points:
  - {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
```

Allow four decimal places for coordinates and two for angles. Avoid coordinate strings and Bukkit serialization tags. Only global `lobby.location` includes `world`. `LobbyReturnLocations` stores personal return points in player data.

| Data | API |
| --- | --- |
| Point | `ConfiguredLocation` with `captureLocation` and `resolveLocation` |
| List | `config.capturePoint(location)` per entry, then `LocationConfig.writeList` |
| Blocks and regions | `VectorConfig` |

Use `ConfiguredLocation.read` and `ConfigurationValueReader`. Reject infinity, overflow, malformed entries and fractions in integer fields. Clear references when removing optional points.

Bind the world and horizontal offset once at start.

```java
var view = config.runtimeView(mounted.getName(), dx, dz);
var point = view.runtimePoint(raw);
```

Never offset a transformed list twice. Template geometry works offline. Teleportation, block access and height checks require a loaded world. Studio binds the sandbox at zero offset. `TemplateConfigNormalizer` normalizes published data only in memory. Save persistent edits through a draft and new revision.

## Development checks

Use the formatter pinned by `scripts/format-java.sh` with four-space indents and Ruff for Python. See [tool installation](../../scripts/README.md#development-checks). From the repository root, run the static checks.

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts
ruff check scripts
git diff --check
```

Choose [tests](02-testing.md) by scope. For deeper changes see [match lifecycle](07-match-lifecycle.md), [movement dispatch](07-match-lifecycle.md#movement-and-frequent-events), [reload](07-match-lifecycle.md#reload-and-shutdown), [identity](04-player-uuid-contract.md), [worlds](05-world-templates-and-virtualization.md), [visibility](03-spectator-visibility-contract.md), [Bingo](10-bingo-development.md) and [deployment](08-data-and-delivery.md#deployment-and-rollback).

Document each rule once and link to it. After changing guides or headings, update the [index](../README.md) and incoming links. Keep temporary scripts, logs and review evidence in `/tmp`. Documentation alone needs no package or restart.
