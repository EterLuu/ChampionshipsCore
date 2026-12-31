# Configuration reference

Start with the files that Core creates under `plugins/ChampionshipsCore/`. Their comments list all fields and defaults. The tables below cover the most common changes.

| File | What it controls |
| --- | --- |
| `config.yml` | Database, identity, lobby, team size, round weights, Redis, remote games |
| `config/games.yml` | Game availability, map pools, daily capacity, mechanics, points |
| `config/rules.yml` | Introductions, announcements, countdowns, voting time |
| `config/message.yml` | Game names, icons, colors, messages, logs |
| `config/gui.yml` | Menus, buttons, hotbar items |
| `config/scoreboards.yml` | Lobby, voting, editor, and match sidebars |
| `templates/riptiderush/_introduction/revisions/rev_<N>/map.yml` | Published [Riptide tutorial](../02-games/08-riptide-introduction.md#setup) |

Use [Map Studio](../02-games/03-map-editing.md) for spawns, boundaries, and map overrides. Studio and publication manage `manifest.yml`, `revision.yml`, `draft-meta.yml`, and BuildMart's `material-manifest.yml`. See [map storage](01-deployment-and-migration.md#map-storage).

Each companion uses its own server's `plugins/` directory.

| File | What it controls |
| --- | --- |
| `ChampionshipsAuthBridge/config.yml` | Account sync, admission, bot networks, ticket validation |
| `ChampionshipsAuthProxy/config.yml` | Proxy admission, offline cache, DNS, ticket issuance |
| `ChampionshipsWorldWorker/config.yml` | Worker ID, Redis, return server, world parameters, seed filters |

## Apply changes

Wait for matches and edits to finish before you run `/cc admin reload --confirm`. The command stops schedules and matches, reads configuration, and inspects event map pools. An active editor blocks the reload.

Restart Core for these changes. The reload report lists pending changes except identity.

- Database and Redis configuration
- `identity.mode`
- Execution modes, Worker ID, server name, and proxy channel
- Concurrent daily instances for Ace Race and Parkour Warrior

If only the MineHunt border or generation radius changes, use `/cc admin reload minehunt` without interrupting play.

## Server and players

| Key in `config.yml` | Default | Behavior |
| --- | --- | --- |
| `mode` | `CHAMPIONSHIP` | Select `CHAMPIONSHIP` or `DAILY` lobby features. Active matches keep their mode. |
| `identity.mode` | `OFFLINE` | For offline additions, derive a local UUID or use `PROFILE_UUID` to query profiles. Online players keep the login UUID. |
| `identity.profile-api-base-url` | Mojang | Profile UUIDs must match the proxy. |
| `max-players` | 100 | Regular online player limit |
| `whitelist` | Empty | Listed names and team members can join a full server. |
| `team.max-members` | 4 | Regular team size |
| `team.max-event-roster-members` | 16 | Event roster limit per team, including substitutes |
| `lobby.location` | Overworld, `0, 60, 0` | [Lobby position](#coordinates-and-map-data) |
| `weighted-score.enabled` | `false` | Apply event round multipliers. |
| `weighted-score.round-multipliers` | 1.0, 1.2, 1.2, 1.5, 1.5, 1.8 | Rounds beyond the list earn zero weighted points. |
| `strict-spectator-rule` | `false` | Team members must finish six rounds before watching other matches. Finals, `cc.admin`, `cc.refuge`, and the daily lobby are exempt. |
| `test.enabled` | `false` | Automated tests use the current database and worlds. Enable only for testing. |

## Storage and world loading

Set the host, port, database name, user, and password under `database`. Change the default port from 3306 to 5432 for PostgreSQL. Startup migrations require permission to alter tables as well as read and write data. Before switching databases, read the [deployment guide](01-deployment-and-migration.md).

| Key under `database` | Default | Use |
| --- | --- | --- |
| `type` | `MARIADB` | Choose `MARIADB`, `MYSQL`, `POSTGRESQL`, or `SQLITE`. |
| `sqlite-file` | `state/championships.db` | Relative to the data directory or absolute |
| `schema` | `public` | Create the PostgreSQL schema first. |
| `ssl-mode` | `disable` | Choose `disable`, `prefer`, `require`, `verify-ca`, or `verify-full`. |
| `ssl-root-cert` | Empty | CA certificate for PostgreSQL or MariaDB, PKCS12 trust store for MySQL |
| `connect-timeout-seconds` | 20 | Connection deadline |
| `socket-timeout-seconds` | 30 | Read deadline |
| `pool-size` | 12 | Number of connections |

Enable `redis.enabled` for remote games or several Core instances on one database. Match `redis.uri` and `redis.namespace` with Worker. The default `redis.instance-id` of `auto` persists a unique ID. After copying a data directory, give the new Core a different ID. Keep the backlog, retry, and reconciliation defaults unless you need to tune them.

Under `world-virtualization`, `lazy-arena-loading` defaults to `false`. Enable it to save memory at the cost of a slower first start. Idle on-demand worlds and temporary copies unload after `idle-unload-seconds` (300 by default). `ephemeral-cow-cloning` defaults to `true` and uses hard links for unchanged chunks when safe.

## Game rules and map pools

Use the case-sensitive names in the third column of the [game guide](../02-games/01-games.md) for `games.yml` and `rules.yml`. For example, `RiptideRush` uses command token `riptide` and directory `riptiderush`.

| Key under `games.<PascalCase>` | Purpose |
| --- | --- |
| `enabled` | Allow the game. |
| `formal-maps` | Set the event pool in order. An empty list selects all registered maps, except Hoty Cody Dusky requires an explicit list. |
| `leaderboard-sync` | Upload daily scores to the web leaderboard. |
| `daily` | Set availability, players, team size, countdown, and concurrency. |
| `rules` | Set mechanics and default timers, such as `games.ParkourTag.rules.max-chaser-times`. |
| `scoring` | Set points and coefficients. Configure round weights separately in `config.yml`. |

`games.Bingo.rules` also controls the task bank, difficulty weights, filters, daily voting, and special event chances. With `cards.selected` set to `default`, Core reads `games/bingo/cards/default.yml`. After a score change, update the rule text separately.

1. Add registered, published map names to `games.<PascalCase>.formal-maps`. For Bingo, use preset names.
2. Test team count, team size, and total seats separately for 16 teams of four. Finals need two teams. MineHunt has no event pool.
3. When idle, run `/cc admin reload --confirm`. Resolve missing maps, unpublished maps, and capacity warnings.

Core uses the current roster if one exists. Otherwise it tests full capacity. A small roster can hide a shortfall, so run a [full start test](../05-validation/01-game-start-validation.md). Automatic selection skips undersized maps. Only an [explicit administrator selection](../02-games/02-game-start.md) can exceed capacity.

## World game tuning

Both games can run locally or on a [remote Folia server](../01-getting-started/02-world-remote-architecture.md#configuration-example). Either remote mode requires Redis. Before a switch, drain both slots and follow the [restart procedure](01-deployment-and-migration.md#rolling-upgrade). A directory, panel label, and proxy server name can all differ.

| Key under `world-games` | Default | Purpose |
| --- | --- | --- |
| `bingo.execution-mode` | `LOCAL` | Choose `LOCAL` or `REMOTE` for Bingo. |
| `minehunt.execution-mode` | `LOCAL` | Choose `LOCAL` or `REMOTE` for MineHunt. |
| `worker-id` | `world-1` | Match the Worker ID. |
| `worker-server` | `world` | Use the BungeeCord server name. |
| `proxy-channel` | `BungeeCord` | Transfer channel |
| `ready-timeout-seconds` | 30 | World preparation deadline |
| `arrival-timeout-seconds` | 45 | Daily and test arrival deadline |
| `heartbeat-timeout-seconds` | 20 | Maximum silence during play |

Manual and event matches transfer teams in batches. See [arrival rules](../01-getting-started/02-world-remote-architecture.md#player-transfers).

| Key under `world-games.formal-transfer` | Default | Limits |
| --- | --- | --- |
| `max-in-flight` | 8 | 1 to 64 players. Reduce for slow logins. |
| `attempt-timeout-seconds` | 35 | 5 to 300. Exceed the proxy read timeout, normally 30 seconds. |
| `max-attempts` | 3 | 1 to 10 per player |
| `stall-timeout-seconds` | 45 | Time without arrivals must exceed the attempt timeout. |
| `hard-timeout-seconds` | 240 | At least the stall timeout, at most 1800 |
| `min-arrival-share` | 0.9 | Greater than zero and at most one. Every team needs at least one arrival. |

### Borders and generation

These commands validate and save values in blocks. Supply the Overworld, Nether, and End diameters, then generation radii in the same order. Omitted trailing values stay unchanged.

```text
/cc admin world border minehunt 6000 2000 4000 384 192 0
/cc admin world border bingo 16000 16000 16000 384 192 0
```

Use positive integer diameters up to 59999968. The End needs at least 206 blocks for its platform. Keep each radius at or below half the diameter. Zero still loads the center chunk. If a smaller border invalidates a radius, change both in one command. Review spawn spread, stronghold locations, and disk space first.

Borders apply to the next match. Radii apply to the next world generation. Current work continues unchanged. Core stores values in `games.Bingo.world` and `games.MineHunt.world`. Worker's `slots.bingo.world` and `slots.minehunt.world` warm the first set only. The match manifest takes precedence.

### Bingo presets

Presets set duration and spawn behavior. List them in `formal-maps`. All presets share one slot.

```yaml
games:
  Bingo:
    formal-maps: [bingo]
    presets:
      bingo:
        timer: 900
        scatter-radius: 6
        scatter-jitter: 0
        scatter-max-tries: 32
        permanent-effects: ["night_vision:1"]
```

## MineHunt options

MineHunt supports daily play only. It has no event, final, or Studio map. Set these fields in `config/games.yml`.

| Key under `games.MineHunt.rules` | Default | Meaning |
| --- | --- | --- |
| `preference-seconds` | 15 | Role selection after the queue countdown |
| `hunters-per-runner` | 3 | Hunters per runner |
| `hunter-freeze-seconds` | 30 | Initial hunter wait |
| `disconnect-grace-seconds` | 60 | Seat reservation after disconnect |
| `runner-ring-radius` | 180 | Runner spawn ring radius |
| `runner-ring-jitter` | 24 | Random variation in radius |
| `hunter-center-scatter-radius` | 8 | Hunter spread near the center |
| `compass-interval-ticks` | 20 | Compass update interval |
| `vertical-threshold` | 12 | Height difference in blocks for up or down hints |
| `bed-explosion-multiplier` | 0.3 | Bed and respawn anchor damage |
| `lava-damage-multiplier` | 0.7 | Lava contact damage |
| `piglin-pearl-chance` | 0.15 | Chance of two to four ender pearls per barter |

After 40 failed attempts to find dry land, a spawn can use a stone block on water with enough headroom. The border command above shows the default MineHunt diameters and radii. Use `/cc admin reload minehunt` for world changes alone. Other rule changes need a full reload. [Worker reload](../../world/world-worker/README.md#configuration) affects local configuration and idle borders only. Active remote matches keep their manifest.

## Introductions and votes

In [rules.yml](../../core/core-runtime/src/main/resources/rules.yml), give `goal`, `play`, `score`, and `tips` one to four plain lines each, up to 30 characters per line. The chat announcements `announcement.introduction` and `announcement.points` can use color tags and each need at least one `<accent>`. Core adds `schedule.border`. See the [introduction format](../04-development/06-game-integration.md#introduction-format).

| Key | Default seconds | Behavior |
| --- | ---: | --- |
| `schedule.opening-countdown-seconds` | 10 | First round and final. Announce rules at start and points with five seconds left. Below five seconds, announce both together. |
| `schedule.inter-round-countdown-seconds` | 5 | Allow the next arena to prepare between rounds. |
| `schedule.arena-preparation-seconds` | 12 | Reserve introduction time for games without preparation. Zero uses the game default. |
| `voting.duration-seconds` | 90 | Event voting lasts at least five seconds. |
| `voting.blind-final-seconds` | 15 | Hide counts near the end. Zero keeps them visible. |

Both countdowns require positive integers. Invalid voting values fall back to defaults. Hidden votes show question marks per game. Players still see their own choice and total turnout and can change their vote. Core announces results after 50 ticks and breaks ties only among leaders.

## Sidebars

[scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml) defines templates under `boards` and refresh behavior under `settings`. Each board fits 15 lines.

- Put map overrides in `boards.games.<PascalCase>.maps.<map>`. Omit `spectator-lines` to share the player template.
- During voting and results, the event lobby uses `boards.voting`. Matches, editors, and daily lobbies keep their own boards.
- Give `{vote.top-entries}`, `{spectator.leaders}`, `{ranking}`, and `{hoty.holders}` separate lines. The first two expand to four and three lines respectively. The voting limit counts maximum expansion.
- `{game.score-line}` shows individual and team points for the player or spectator target. Remote Bingo freezes the template at start.
- `settings.papi-fallback` defaults to on for custom [PlaceholderAPI](../02-games/05-presentation.md#placeholderapi) variables.

## Messages and game cards

Use [message.yml](../../core/core-runtime/src/main/resources/message.yml) to edit text by context.

| Groups | Content |
| --- | --- |
| `palette`, `brand`, `prefixes` | Theme, brand gradients, chat prefixes |
| `catalog`, `presentation` | Game cards, roles, chat formats, durations, floating text |
| `server`, `admin`, `logs` | Login, permissions, command results, console output |
| `event`, `team`, `daily` | Rounds, voting, results, finals, membership, chat, queues, parties |
| `spectator`, `studio` | Viewing, teleportation, editing, point selection |
| `games` | In-game prompts and shared text under `common` |

Use `<primary>`, `<muted>`, `<subtle>`, `<highlight>`, `<accent>`, `<success>`, `<info>`, `<danger>`, and `<special>` for palette colors. A change affects all uses. Set colors as `"#RRGGBB"` and floating backgrounds as `"#AARRGGBB"` or `native`. Legacy codes do not work.

Text also accepts `<bold>`, `<brand>`, and prefixes like `<prefix:cc>` for `cc`, `admin`, `daily`, `team`, `spectator`, `event`, or `studio`. Core expands `%player%` and `%arg1%` once and treats player input as plain text. Name keys by meaning with lowercase letters and hyphens, as in `studio.session.start-failure.unpublished`. No segment can end in a digit.

Voting, daily play, records, spectators, and Studio use `catalog.games.<PascalCase>`. Omitted fields keep their defaults. Both names must contain text. Choose an item a player can hold. Category and summary accept theme tags.

```yaml
catalog:
  games:
    AceRace:
      english-name: "Ace Race"
      material: ELYTRA
      color: "#31e061"
      category: "<subtle>Individual race</subtle>"
      summary: "<muted>Fly and use a trident to complete multiple laps.</muted>"
```

## Menus and overrides

In [gui.yml](../../core/core-runtime/src/main/resources/gui.yml), define shared `buttons` and reference an existing button with `use`. Override only the fields that differ. Use `lore: []` to clear inherited text. Slots start at zero.

```yaml
items:
  map: {use: daily-record, lore: ["%records%"]}
layout:
  content: [0, 1, 2, 3, 4, 5, 6, 7, 8]
```

Game cards inherit icons, names, and colors from the catalog. The selection and voting menus apply their shared buttons automatically. You can change just the title or lore for one state.

| Menu | Button | Override |
| --- | --- | --- |
| Daily selection | `daily-game-card` | `daily.menus.game-selection-screen.items.games.<PascalCase>` |
| Event vote | `voting-game-card` | `voting.menus.ballot.items.games.<PascalCase>` |
| Daily records and rankings | `daily-record` | `buttons.daily-record.states.<PascalCase>` |

Four-zone maps share `map-editor.games.FourArena`. After reload, test paging, empty lists, and button actions. See [declarative menus](../04-development/09-presentation-resources.md#declarative-menus).

## Coordinates and map data

Use ordered mappings with up to four decimal places for positions and two for angles. Only the lobby includes a world. Core translates local coordinates at match start. Blocks and bounds use only `x`, `y`, and `z`. Avoid strings and automatic Bukkit serialization.

```yaml
# config.yml
lobby:
  location: {world: world, x: 0.5, y: 80, z: 0.5, yaw: 0, pitch: 0}
```

```yaml
# map.yml
spawn-points:
  - {x: 43.1234, y: 115, z: 186.5, yaw: -178.64, pitch: -2.25}
bounds:
  min: {x: 0, y: 64, z: 0}
  max: {x: 63, y: 128, z: 63}
```

If `timer` is absent, most games use `rules.default-timer`. Shift-right-click a [map override](../02-games/03-map-editing.md#map-overrides) to restore the default.

| Exception | Timer key |
| --- | --- |
| FrostbiteConquest | `round-limit-seconds` |
| CraftingFeast | `default-service-seconds` |
| DragonEggCarnival | `default-round-timer` |
| SulfurSoccer | `regulation-seconds` |

Keep BuildMart sources in `games/buildmart/blueprints/`. Before clearing `state/cache/buildmart-blueprints/`, match every binary to a source. Preserve binaries with no source.

## Signing keys

Generate three independent random secrets of at least 32 UTF-8 bytes each after trimming. Match each cc-web variable with its clients. Request identities are fixed. Keep real secrets in the deployment environment and out of Git, logs, and tickets.

| cc-web variable | Client | Location | Request identity |
| --- | --- | --- | --- |
| `AUTH_HMAC_SECRET` | AuthProxy | `api.hmac-secret` | `auth-proxy` |
| `AUTH_HMAC_SECRET` | AuthBridge | `api.hmac-secret` | `auth-bridge` |
| `AUTH_HMAC_SECRET` | Worker | `forwarding-ticket.hmac-secret` for ticket validation only | No HTTP requests |
| `CORE_HMAC_SECRET` | Core | `leaderboard-sync.hmac-secret` | `cc-core` |
| `BOT_HMAC_SECRET` | Competition and test clients | `CC_BOT_HMAC_SECRET` | `cc-bot` |

Event rosters, champions, daily standings, and test leases use `leaderboard-sync.base-url` and the CORE secret. `leaderboard-sync.enabled` controls only periodic daily uploads.

For leases, enable `test.enabled`. An empty `test.identity.base-url` inherits the leaderboard URL and private HTTP policy. A separate URL uses `test.identity.allow-insecure-private-http`. Zero timeout values inherit their corresponding leaderboard values.

Core derives the lease key from its CORE secret with HMAC-SHA256 and the fixed label in [TestLeaseToken](../../shared/common/src/main/java/ink/ziip/championshipscore/auth/TestLeaseToken.java). The result is 64 lowercase hexadecimal characters. For [offline tests](../06-unattended-testing/01-game-test-research.md#modes-and-data), set the isolated `CC_CORE_HMAC_SECRET` on the coordinator only.

[Forwarding tickets](../01-getting-started/01-auth-deployment.md#forwarding-tickets) default to off. Only Worker needs a separate field for the same AUTH secret. See [bot host setup](../../harness/protocol-client/README.md#host-setup).

## Companion plugins

AuthProxy and AuthBridge use `messages.unbound` for missing bindings or eligibility, `messages.banned` for bans, `messages.revoked` for revoked access, `messages.maintenance` for account work, and `messages.unavailable` for outages. AuthBridge also has `messages.uuid-mismatch` and `messages.username-updated`.

Replace sample contacts before launch. Ban messages can use `%reason%` and `%expires%`. Set the fallback reason, time format, and zone in `ban-presentation`. Ticket failure uses `forwarding-ticket.rejected-message`. Edit Worker menus, sidebars, and task text in Core. The manifest carries them to Worker.

## Automatic upgrades

Leave `dont-edit-this.version` at the top of each managed YAML file. Task banks, tags, difficulty tables, and blueprints use separate formats. Do not add headers to them.

1. At startup, Core and its companions reject missing, noninteger, or unsupported headers. Core runs `PluginLayoutMigrator` before other services.
2. `ConfigUpgrade` applies each conversion in memory and retains custom values, text, and secrets.
3. After every step succeeds, the plugin writes a temporary file in the same directory and replaces the original atomically. Failure leaves the original intact. Each file upgrades independently.

Drafts and published maps stay on disk unchanged. `TemplateConfigNormalizer` normalizes coordinates and revision metadata in memory. Review custom values, text, menus, introductions, and sidebars after an upgrade. Restart again to detect repeated writes. For a schema error, restore a compatible backup. Never edit the header to force a load. The wrong layout can lose settings. See [world conversion](01-deployment-and-migration.md).
