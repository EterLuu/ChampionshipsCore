# ChampionshipsCore

[简体中文](README.zh-CN.md) · [Documentation](docs/README.md) · [Game guide](docs/02-games/01-games.md)

ChampionshipsCore runs Minecraft team tournaments and a free-play lobby on Paper. It includes 23 games. Organizers can rehearse a single match, open a vote, run a series with weighted scores and send the finalists into a head-to-head match. Players can also queue for free play (DAILY), which keeps its own records.

Map authors use `/cc map` to build arenas, mark spawns and test the layout in game. Publishing creates a read-only revision that you can roll back. Regular tournament maps must pass a full test with 16 teams of four. Core allocates arenas for the registered roster when a match starts.

Spectators can follow every competitor without appearing on the field. If a player disconnects, Core restores the round state on return. Eliminations and respawn timers still apply. Organizers can register all-bot teams, and developers can run full matches with 64 real connections through the [protocol client](harness/protocol-client/README.md).

## Choose a deployment

One Paper server and a database can run all 23 games. Map Studio supplies the arenas for 21 games. Bingo and MineHunt generate fresh worlds. MineHunt runs only in free play.

| Plugin | Install on | What it does |
| --- | --- | --- |
| Core | Paper | Manages teams, schedules, games, scores, spectators and maps. Required for every deployment. |
| [World Worker](world/world-worker/README.md) | A separate Folia server | Takes world generation off Paper. One Bingo match and one MineHunt match can run at the same time. Requires Redis and a BungeeCord proxy. |
| AuthBridge | Paper with Core and AuthMe | Syncs accounts from cc-web to AuthMe. |
| AuthProxy | BungeeCord | Checks account eligibility before entry and supplies a consistent UUID. |

Add cc-web and the authentication plugins for web registration, account review, roster confirmation and result publication.

## Requirements

Use the JDK and dependencies specified in [pom.xml](pom.xml) to build with Maven. Use the same Java release to run Paper. Install PacketEvents, PlaceholderAPI and FastAsyncWorldEdit. Keep the FastAsyncWorldEdit Bukkit plugin and Core API in sync. PacketEvents handles network packets, so ProtocolLib is unnecessary. For remote world games, install World Worker and PacketEvents on Folia. Keep Core on Paper.

Core supports MariaDB (default), MySQL, PostgreSQL and SQLite. For a local trial, choose `SQLITE`. For a network database, create the database first and grant the account permission to change its schema.

## Quick start

1. From the repository root, build Core.

   ```bash
   mvn -B -ntp -pl core/core-plugin -am clean package
   ```

2. Copy the Core JAR from `core/core-plugin/target/` and the three required plugins into the Paper server's `plugins/` directory.
3. Start Paper once. When `plugins/ChampionshipsCore/` appears with its default files, stop Paper. Set the database connection, lobby location and identity mode in [config.yml](docs/03-operations/01-configuration-reference.md).
4. Restart Paper. Make sure that the console reports successful plugin, database and resource loading. Grant `cc.admin` to administrators and `cc.player` to players. Join and try `/cc team` and `/cc map`.
5. The repository includes blank configuration templates. Use [Map Studio](docs/02-games/03-map-editing.md) to build a map, record points, validate it and publish it.
6. Create test teams and run `/cc game start <game> <map> all`. Use the [command name](docs/02-games/01-games.md) and the registered map name. Test the spawns, scoring, lobby return and arena reuse. Manual matches skip the rules introduction.

Before you add the map to a tournament, run the [full capacity test](docs/05-validation/01-game-start-validation.md). A small rehearsal cannot establish that all 64 players fit.

## Build and deploy

Run `mvn -B clean package` from the repository root to run unit tests and build all plugins. [CI](.github/workflows/maven.yml) also runs integration tests with Redis. The file patterns below identify the packaged JARs for a first installation.

| Plugin | Artifact | Destination |
| --- | --- | --- |
| Core | `core/core-plugin/target/ChampionshipsCore-*.jar` | Paper `plugins/` |
| World Worker | `world/world-worker/target/championships-world-worker-*.jar` | Folia `plugins/` |
| AuthBridge | `auth/auth-bridge/target/championships-auth-bridge-*.jar` | Paper `plugins/` |
| AuthProxy | `auth/auth-proxy/target/championships-auth-proxy-*.jar` | BungeeCord `plugins/` |

The plugins bundle their library modules. Install [LoadTest](world/world-loadtest/README.md) only on a disposable test server.

### Plugin updates

Close admission and wait for matches, map edits and transfers back to the lobby to finish. Before each restart, run `list` on Paper and Folia and `glist` on the proxy. Stop if any result is missing or nonzero. Update affected servers in this order.

| Server | Install | After restart |
| --- | --- | --- |
| BungeeCord | Replace the matching file in `plugins/`. | Look for AuthProxy startup and a listening port in `proxy.log.0`. |
| Folia | Stage in `plugins/update/`. | Make sure that the file leaves the queue and both slots report ready. |
| Paper | Stage in `plugins/update/`. | Make sure that the file leaves the queue. Test configuration, database access, tournament maps and return transfers. |

Match each installed filename exactly, including case and suffix. Never overwrite, move or delete a running Paper or Folia JAR. Keep backups outside plugin directories. If shared rules or protocols change, deploy Core and Worker from the same build. Changes to documentation or static checks require no packaging or restart. See the [rolling upgrade](docs/03-operations/01-deployment-and-migration.md#rolling-upgrade).

## Configuration and maintenance

Paths start at `plugins/ChampionshipsCore/`.

| Path | Contents |
| --- | --- |
| `config.yml` | Database, identity, lobby, team size, round weights, Redis and remote execution |
| `config/games.yml` | Game switches, tournament map pools, queue sizes, rules and points by [game key](docs/02-games/01-games.md) |
| `config/rules.yml` | Introductions, announcements, countdowns and voting time |
| `config/message.yml` | Theme, messages and logs. `catalog.games` supplies names and icons for menus, votes and records. |
| `config/gui.yml` | Menu layout and buttons |
| `config/scoreboards.yml` | Lobby, vote, editor and game sidebars |
| `games/` | Bingo tasks, blueprints and tutorials |
| `templates/` | Drafts and read-only map revisions |
| `state/` and `logs/` | Runtime state, event exports and logs. Preserve both directories during upgrades and migrations. |

Use `/cc map save` for drafts and `/cc map publish` for new revisions. Add `--stay` to continue editing. Between matches, run `/cc admin reload --confirm` to reload configuration. Restart after database, Redis or cross-server connection changes.

Use `/cc admin world border` to [resize a world](docs/03-operations/01-configuration-reference.md#world-game-tuning). To move world games to Folia, [prepare Redis, the proxy and Worker](docs/01-getting-started/02-world-remote-architecture.md) before you switch execution mode and restart Core. Before a major Paper upgrade, run `/cc map upgrade-world --all --dry-run` and follow the [world upgrade procedure](docs/03-operations/01-deployment-and-migration.md#upgrade-paper-worlds).

### Connect cc-web

Core and cc-web keep separate databases and exchange rosters, results and leaderboards over signed HTTP. Generate three distinct random secrets of at least 32 UTF-8 bytes each.

| Key | Location | Use |
| --- | --- | --- |
| AUTH | `api.hmac-secret` on AuthProxy and AuthBridge. Also configure Worker if you use forwarding tickets. | Account sync and admission |
| CORE | `leaderboard-sync.hmac-secret` on Core | Rosters, results, free-play rankings and test leases |
| BOT | `CC_BOT_HMAC_SECRET` on the bot host | Tournament and test logins |

See [signing keys](docs/03-operations/01-configuration-reference.md#signing-keys), [authentication setup](docs/01-getting-started/01-auth-deployment.md) and [bot deployment](harness/protocol-client/README.md#host-setup).

## Further reading

| Role | Guides |
| --- | --- |
| Organizers | [Start a match](docs/02-games/02-game-start.md), [commands](docs/03-reference/01-commands.md), [scores and spectators](docs/02-games/05-presentation.md) |
| Map authors | [Map Studio](docs/02-games/03-map-editing.md), [game requirements](docs/02-games/01-games.md) |
| Operators | [Configuration](docs/03-operations/01-configuration-reference.md), [deployment and rollback](docs/03-operations/01-deployment-and-migration.md) |
| Developers | [Architecture](docs/04-development/01-development.md), [engineering standards](docs/04-development/11-engineering-constraints-and-standards.md), [testing](docs/04-development/02-testing.md) |

The [documentation index](docs/README.md) lists every guide. Before a merge, use the [review checklist](docs/04-development/08-data-and-delivery.md#merge-checklist) to describe the problem, affected modules, tests and gaps.

## License and credits

ChampionshipsCore uses the [MIT License](LICENSE). Bingo's task system and some icons draw on [MineBingo](https://gitee.com/chancelethay/minebingo). See [image sources](core/core-games/src/main/resources/bingo/taskimages/SOURCES.md) for credits and copyright details.
