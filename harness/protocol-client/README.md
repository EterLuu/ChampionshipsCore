# Championships protocol client

This standalone Node.js client uses `@wp2508/minecraft-protocol` to connect through the normal Minecraft login path. It can run isolated regression tests or manage approved bot teams in a tournament. It stays outside Bukkit plugins.

Run commands from `harness/protocol-client` unless a section names the repository root. Pass secrets and passwords through the environment.

| Goal | Entry point |
| --- | --- |
| Test packet handling, physics, game actions, and supervision offline | [Offline tests](#setup-and-offline-tests) |
| Test login, transfer, play, and reconnects with 1 to 64 clients | [Fixed windows](#fixed-windows) or [Core control](#core-managed-runs) |
| Run several matches with 64 participants and four observers | [Multi-match suites](#multi-match-suites) |
| Run approved tournament teams | [Competition supervisor](#competition-supervisor) |

Never import test rosters, inject faults, or reset scores on a competition host.

## Setup and offline tests

Start from the repository root with Node.js and npm installed.

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

`npm test` covers connections, packets, and tools. `npm run test:scenarios` exercises all 23 game contracts offline. Test real connections in isolation afterward. Inspect theme, sidebar, task, and menu changes in game.

After login, `src/packets.js` registers `cc:test_telemetry` and reads UTF-8 JSON. Once a valid [telemetry frame](../../docs/06-unattended-testing/01-game-test-research.md#structured-telemetry) arrives, it determines the phase, round, role, map, and source. Titles, action bars, and chat cannot override it. Use command tokens from the [game guide](../../docs/02-games/01-games.md) instead of custom display names.

## Fixed windows

Before connecting, make sure that MariaDB, Redis, Core, Worker, and the proxy are healthy. Use one isolated network. For host ports, test reachability from Paper's network namespace. Use the proxy's ordinary listener with source address forwarding. A PROXY protocol listener requires a trusted intermediary.

Start with one client. Confirm AuthMe registration and login with four, then eight, before scaling to this 64-client example. Give every run a fresh report directory.

```bash
CC_TEST_HOST=127.0.0.1 \
CC_TEST_PORT=25565 \
CC_TEST_VIEW_DISTANCE=2 \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_INTERVAL_MS=2200 \
CC_TEST_HOLD_MS=600000 \
CC_TEST_RECONNECT_ATTEMPTS=3 \
CC_TEST_RECONNECT_DELAY_MS=3000 \
CC_TEST_ACTION=idle \
CC_TEST_REPORT=/tmp/cc-game-test-harness/reports/bots.json \
npm run connect
```

The client defaults to its configured protocol. Use `CC_TEST_VERSION` only if you need to select a compatible protocol explicitly. `CC_TEST_CLIENTS_PER_PROCESS` defaults to eight, so 64 connections use eight Node workers.

| Variable | Behavior |
| --- | --- |
| `CC_TEST_MODE` | Default `window` exits after `CC_TEST_HOLD_MS`. In `resident` mode, create `CC_TEST_STOP_FILE` to end the run. Supply an absolute path that does not exist at start. A normal stop records `windowEndReason=control-file`. |
| `CC_TEST_ACTION` | `idle` covers connections. `look` and `walk` exercise inputs. `bingo-walk` supports older scripts. `game` follows phases and is the resident default. `spectator-probe` exercises external spectators. |
| `CC_TEST_GAME` | Omit for automatic detection from telemetry or start hints. Supply a token such as `tntrun` to lock one game. |

For a resident TNT Run session, use a fresh stop path and report.

```bash
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=tntrun \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
CC_TEST_REPORT=/tmp/cc-game-test-harness/reports/resident.json \
npm run connect
```

The coordinator combines exact rosters, exit codes, reconnects, teleport confirmations, deaths, respawns, keep-alives, and event-loop delays. Missing reports, duplicate or missing names, unexpected disconnects, and clients without a ready world at exit fail the run.

| Exit | Meaning |
| --- | --- |
| 0 | All checks passed. |
| 1 | A client state or assertion failed. |
| 2 | Configuration, authorization, control, cleanup, or program error. Control errors can prevent a summary. Inspect the coordinator and Core session first. |

The client steps at 20 Hz using inputs, server velocity, loaded chunks, and collision boxes. It waits for the teleport coordinates and destination chunk before it reports readiness. After death, it requests respawn once and waits for placement.

### Game inputs

See [action profiles](src/profiles/README.md) for the full rules. These games require special attention during setup or review.

- `frosthunter` uses the target sidebar for teams and the compass for navigation. It rescues frozen allies before attacking and stops while frozen or eliminated. Client numbers with remainders 14 and 15 modulo 16 test a wrong shot and a border overrun respectively.
- `frostbite-conquest` assigns one of four players to supplies. Others contest points and rescue teammates. Inspect `supply-run`, `team-rescue`, and `team-item`. Set `CC_CONQUEST_MAP` to the matching read-only published `map.yml` for patrols and bridge and ramp avoidance. Without it, clients explore near spawn without placing respawn campfires.
- `iamnotarobot` reads `CC_ROBOT_MAP` once per process. Point it at the read-only published `map.yml`. Restart the client after a map change. Without the file, the client cannot run the course automatically. With the chisel it matches gray blocks to the white pattern and can climb the forklift.
- `hotycodydusky` reads hotbar slot five, avoids carriers, picks up tools with free capacity, and pursues one target when carrying. Inspect `fish-pickup`, `fish-pass`, `fish-hit-decoy`, `fish-tool-*`, and `fish-cast-*`.
- `skywars` and `skyblockle` share gathering and combat inputs. Test continuous and staged border changes and the happy ghast mechanics separately on a server.

### Crafting Feast and live commands

Set `CC_TEST_FEAST_MENU` to the comma-separated paths of the map's `map.yml` and `order-pool.yml`. With `CC_TEST_ALLOW_WORLD_MUTATION=true`, the client can gather, mine, craft, smelt, cut stone, take orders, serve, and deliver. Without a menu it only accepts orders. Use `CC_TEST_FEAST_PRACTICE` to prepare a list of items before service. Each `feastLog` marks failed steps as `setback` and unknown menu entries as `unknown-dish`.

For a single process (`CC_TEST_COUNT <= CC_TEST_CLIENTS_PER_PROCESS`), point `CC_TEST_COMMAND_FILE` at a control file. Append one `<bot> <command without leading slash>` per line. The client records chat, titles, and kitchen events in the adjacent `.log` file. The server enforces permissions. Revoke temporary staff access after the test.

## Test accounts and leases

Use the BOT secret `CC_BOT_HMAC_SECRET` for cc-web test clients and the competition supervisor. The fixed ID is `cc-bot`. Use a random secret of at least 32 UTF-8 bytes. AUTH and CORE stay with their respective services. See [signing keys](../../docs/03-operations/01-configuration-reference.md#signing-keys).

After you supply the secret, replace the example URL and network.

```bash
CC_TEST_IDENTITY_MODE=cc-web \
CC_TEST_WEB_BASE_URL=https://identity.example.com \
CC_TEST_BOT_ALLOWED_CIDRS=10.20.0.0/16 \
CC_TEST_BOT_PERSISTENT=true \
npm run connect
```

1. The coordinator creates individual passwords, signs `/api/internal/test/bots/provision` with BOT, and matches the roster. It never supplies, derives, or reads UUIDs from the environment.
2. Set `CC_TEST_BOT_ALLOWED_CIDRS` to cover the real proxy and AuthBridge networks. Proxy, Bridge, Yggdrasil, and Core can reject an incorrect range. Allow `CC_TEST_WEB_PROVISION_SETTLE_MS` (default 15000) for AuthBridge to sync AuthMe. Set zero only after sync completes.
3. Once Core creates a session, run `/cc game test lease web`. Core uses CORE to request current profile UUIDs and signed leases. It derives the validation key itself.

`CC_TEST_WEB_DISABLE_ON_FINISH` defaults to off so persistent accounts survive. Before enabling it, review ownership. It also disables preconfigured accounts. The coordinator calls `/api/internal/test/bots/disable` only if the session still matches or no session exists.

Mining and placement default to off. Enable `CC_TEST_ALLOW_WORLD_MUTATION=true` only for a fixed window, a Core-managed session, or Crafting Feast with both `CC_TEST_FEAST_MENU` and `CC_TEST_ACTION=game`.

Use `npm run lease` only for a temporary isolated server without cc-web. It issues offline leases from `OfflinePlayer:<username>`. Integration tests use `lease web`.

## Core-managed runs

Administrators control sessions manually by default. For automation, use [managed commands](../../docs/06-unattended-testing/01-game-test-research.md#managed-commands) over private RCON. Match the harness to Core. Grant the RCON identity `cc.test.automation`, enable `test.enabled` on both servers, authorize all 64 accounts, and prepare the [test schedule](../../docs/05-validation/07-bingo-regression.md#managed-test-sessions).

Supply `CC_TEST_CORE_RCON_HOST`, `CC_TEST_CORE_RCON_PASSWORD`, and the cc-web environment securely. `CC_TEST_CORE_RCON_PORT` defaults to 25575.

```bash
run_dir="$(mktemp -d /tmp/world-run.XXXXXXXX)" || exit 1
CC_TEST_HOST=127.0.0.1 \
CC_TEST_PORT=25565 \
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=bingo \
CC_TEST_IDENTITY_MODE=cc-web \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_CORE_AUTO_SESSION=true \
CC_TEST_CORE_SESSION_MODE=event \
CC_TEST_CORE_EVENT_PROFILE=bingo-return \
CC_TEST_CORE_TIMEOUT_MS=600000 \
CC_TEST_STOP_FILE="$run_dir/finished" \
CC_TEST_REPORT="$run_dir/report.json" \
npm run connect
```

| Control | Behavior |
| --- | --- |
| `CC_TEST_CORE_STATUS_INTERVAL_MS` | Poll every 1000 ms by default. |
| `CC_TEST_CORE_RCON_TIMEOUT_MS` | Allow 10000 ms per request by default. |
| `CC_TEST_CORE_TIMEOUT_MS` | Allow 180000 ms per wait by default. Increase for staggered logins, countdowns, multiple rounds, lobby authentication, and world release. |
| `CC_TEST_CORE_SESSION_MODE=single` | Set `CC_TEST_CORE_GAME` and `CC_TEST_CORE_MAP`. `CC_TEST_CORE_PROFILE` defaults to `idle`. `CC_TEST_CORE_REMIX` requires `CC_TEST_CORE_DIFFICULTY`. `CC_TEST_ACTION` independently controls client input. |
| `CC_TEST_BOT_CREDENTIALS` | To skip provisioning, supply a JSON object keyed by exact username with a nonempty `password` per account. |

Single matches and events use `autobot00` through `autobot63`. Provisioning follows a valid creation receipt. Even with existing credentials, Core requests leases and waits for `webLeases=64` before client startup. Each worker receives only its connection parameters over IPC. It receives no RCON or administrator credentials.

`CC_TEST_CORE_AUTO_RUN` and `CC_TEST_CORE_AUTO_STOP` default to `true`. The coordinator sends `run` at `READY` with `bound=64` and `transientTeams=16`. On `COMPLETED` it writes the stop file and waits for every worker to save its report and exit. It then sends `stop --confirm` for the original `sessionId` until status returns `none`. If another session replaces it, control stops immediately.

Reports and stdout can contain account details and server samples. Keep sanitized summaries and logs. After Core returns to `none`, remove temporary credentials, `CC_TEST_REPORT`, and `workerReports`. Leave Core reservations and Worker release logs intact.

## Sandbox and fault injection

Use accelerated time and faults only in a dedicated sandbox. For offline automation, supply RCON credentials and the sandbox Core's `CC_CORE_HMAC_SECRET` (at least 32 UTF-8 bytes) to the coordinator. `CC_TEST_LEASE_TTL` defaults to 3600 seconds with a maximum of 86400. AuthMe and AuthBridge confirmation still apply. Offline single matches and schedules require 64 seats.

```bash
run_dir="$(mktemp -d /tmp/cc-observe.XXXXXXXX)" || exit 1
CC_TEST_MODE=resident CC_TEST_ACTION=game CC_TEST_COUNT=48 \
CC_TEST_IDENTITY_MODE=offline CC_TEST_CORE_AUTO_SESSION=true \
CC_TEST_CORE_SESSION_MODE=observe CC_TEST_TICK_GOVERNOR=true \
CC_TEST_VERIFY_UX_PROBES=true CC_TEST_SPECTATOR_PROBE=true \
CC_TEST_STOP_FILE="$run_dir/finished" CC_TEST_REPORT="$run_dir/report.json" \
npm run connect
```

`OBSERVE` uses `CC_TEST_COUNT`, `CC_TEST_PREFIX`, and `CC_TEST_START_INDEX`. With cc-web, use indices 0 through 63. To add outside observers, use `lease-token` for `specbot00` through `specbot07` in the original session. Start a separate group with `CC_TEST_CORE_AUTO_SESSION=false` and `CC_TEST_ACTION=spectator-probe`. Only one coordinator can control speed.

| Variable | Effect |
| --- | --- |
| `CC_TEST_TICK_GOVERNOR=true` | Sample CPU, load, and Paper `mspt` or telemetry TPS every five seconds. Follow `CC_TEST_TPS_LADDER` (default `20,40,60,80,100`) between `CC_TEST_MIN_TPS` and `CC_TEST_MAX_TPS`. Cap at 20 for a baseline. Exit restores 20 TPS. Clients follow rate, freezes, and steps. |
| `CC_TEST_VERIFY_UX_PROBES=true` | Test short walks, repeated transfers or corrections, stuck movement, early countdown exits, drift, and less than 15 seconds of preparation plus countdown after round one. Retain 128 teleports and 512 timing samples per player. Use server ticks and record boss bars separately. |
| `CC_TEST_SPECTATOR_PROBE=true` | After elimination, attempt interactions. Compare `spectatorProbeStats` with server logs to prove that the server blocked them. |

Set `CC_TEST_DISCONNECT_PHASES`, `CC_TEST_VOID_PHASES`, or `CC_TEST_DEATH_PHASES` to comma-separated subsets of `SCHEDULE_COUNTDOWN`, `LOADING`, `INTRODUCTION`, `PREPARATION`, `COUNTDOWN`, `PROGRESS`, `HELD_INTERMISSION`, and `END`. Stagger faults so clients can reconnect. Disconnections target everyone by default. Use `CC_TEST_DISCONNECT_BOT_LIMIT=4` for the first four. The coordinator injects void and death events into one client by default. Set `CC_TEST_CHAOS_BOT_LIMIT` and inspect `chaosEvents`.

## Assertions and review

1. Compare worker exit codes, exact rosters, and final states. The coordinator then evaluates `CC_TEST_EXPECT_*` once across all players. Different workers can supply actions and evidence for one round.
2. For a locked managed `game`, expect `WAITING,PROGRESS,END`, matrix `mechanism`, `signatureActions`, `serverEvidence`, and a real end scoreboard update. Override each as needed. For a manual window, set `CC_TEST_EXPECT_PHASES`. A locked game with `PROGRESS` tests mechanisms and actions automatically. Request server evidence separately.
3. Require positive counts during `PROGRESS`. For example, Bingo expects `task-progress`, `move-ground,use-item,entity-interact`, and `item,scoreboard`. Override with `CC_TEST_EXPECT_MECHANISMS`, `CC_TEST_EXPECT_ACTIONS`, and `CC_TEST_EXPECT_SERVER_EVIDENCE`. With a matrix and `END`, require a real `scoreboard_score`. Use `CC_TEST_EXPECT_SCORE_PACKETS` and `CC_TEST_EXPECT_SCORE_OBJECTIVE` for a minimum and a named objective.
4. Set `CC_TEST_EXPECT_RECONNECT_PHASES` to require the same UUID and a ready world after each reconnect. Fixed managed games infer the expected phases from injections. `injectedDisconnects` counts actual disconnects and `reconnects` counts attempts. Window end cancels pending retries and stale callbacks. See [three-stage reconnect](../../docs/05-validation/07-bingo-regression.md#three-stage-reconnect).

Sample `phaseTransitions`, `scoreHistory`, `uuidHistory`, `playLogins`, and reauthentication by player and round. A client scoreboard proves display only. Compare [database and server evidence](../../docs/05-validation/07-bingo-regression.md) for scoring and release.

## Multi-match suites

Start each run from a clean disposable snapshot. Disable external sync. Prepare disposable maps, an empty event database, and 68 authorized offline identities. Suites request signed `OBSERVE` leases and run `cc team test --confirm`. This replaces teams and clears scores. The first 64 players form 16 teams. Four remain external observers.

Suites change tick rate, execute game commands, and write scores. The championship suite also resets, undoes, replays, and exports. Ending a lease does not restore previous teams or scores.

### Prepare the observer

From the repository root, build the test-only observer with the project's JDK and Node.js.

```bash
mvn -pl core/core-plugin -am test-compile
cd harness/protocol-client
npm ci
npm run observer -- /tmp/SuiteObserver.jar
```

Install `/tmp/SuiteObserver.jar` only on isolated Paper with matching Core. Never install it on production or Folia. Start with `-Dcc.test.suite=true`. Enable `test.enabled`, restricted RCON, signed leases, AuthMe and AuthBridge confirmation, and `strict-spectator-rule: true`. The observer depends on Paper entities, accepts console commands only, and targets valid leases.

- Supply a `world` lobby, local `bingo` world, and default spectator menu.
- For a full run, supply eight copies each of Battle Box, Parkour Tag, and Laser Box. Provide 16 robot lanes, 16 restaurants, and 16 BuildMart bases.
- Configure at least three event rounds each for TNT Run, TGTTOS, and Battle Box.
- For remote games, connect an isolated Worker and proxy. Enable both test switches and daily queues. For shorter MineHunt tests, set `hunter-freeze-seconds` to 5.

Inject `CC_TEST_PASSWORD`, `CC_TEST_CORE_RCON_PASSWORD`, and `CC_CORE_HMAC_SECRET` through the environment. The last matches isolated Core's `leaderboard-sync.hmac-secret`. The lease server ID is `cc-core`. Set `CC_TEST_HOST`, `CC_TEST_PORT`, `CC_TEST_CORE_RCON_HOST`, and `CC_TEST_CORE_RCON_PORT` as needed.

<a id="套件命令与参数"></a>
### Suite commands and options

From `harness/protocol-client`, prepare the local map list below. Set `TEST_SERVER` to the isolated server root. Omit `--sqlite-db` without a local database.

```bash
npm run suite -- --suite=spectator --maps=./maps.json --host=127.0.0.1 --port=35565 --rcon-host=127.0.0.1 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)" --sqlite-db="$TEST_SERVER/plugins/ChampionshipsCore/state/championships.db"
```

| npm command | Coverage |
| --- | --- |
| `npm run suite:four-teams` | 16 voters, three paired rounds on two copies, all multi-team games, three finals, and 16-player MineHunt |
| `npm run suite:eight-teams` | 32 voters, seven paired rounds on four copies, eight lanes and restaurants, selected faults, finals, and 16-player MineHunt |
| `npm run suite:sixteen-teams` | 64 voters, three paired games across eight copies, all multi-team games with a suitable Sky Wars map, three finals, and 16-player MineHunt |
| `npm run suite:extreme-rosters` | Five-team byes, partial five- and eight-team rosters, one against three in finals, and MineHunt with 2, 3, 5, and 7 players |
| `npm run suite:ux` | TNT Run and TGTTOS transitions, single arrivals, 17-second later countdowns, and client failures |
| `npm run suite:all-games` | 21 starts through settlement plus daily MineHunt and optional Frost Hunter. Run at 20 TPS and adaptive speed, then with 12 teams and ten partial teams. |
| `npm run suite:faults` | Disconnect, void, and death by phase. Compare landing, equipment, input, movement, and combat scoring in the same or next round. |
| `npm run suite:championship` | 64-person blind ballot and reveal, six event games, undo and replay of the second, rankings, export, and final |
| `npm run suite:spectator` | Commands, GUI, reconnects, venue changes, physical isolation, three follow cases, and strict finals |

Use `--dry-run` to print a plan without connections or reports. `--only=game-battlebox,event-tntrun` or `--only=daily-minehunt` selects a subset in original order. The championship must run in full.

Set `--maps=/path/maps.json` to published local names for single and roster suites, for example `{"battlebox":"test_arena"}`. Offline previews can omit it. Add Frost Hunter explicitly to include it. The `name` in `CC_ROBOT_MAP` and `CC_CONQUEST_MAP` must match its registered map. Leave secrets out of map files. Unspecified event maps use the server pool.

Use `--sqlite-db` for read-only score comparisons. `--export-dir` requires it to compare individual game and total scores against the export.

### Read suite reports

Use a new directory every time. `results.json` holds phases, assertions, errors, tick counts, TPS, and per-match `protocol` changes. `events.jsonl` holds commands, telemetry, and snapshots. `clients.json` holds 68 client reports. Use exit status and assertions for the result. `finished` only signals stop. On failure, inspect `cc game test --json status`, active matches, and tick rate before restoring the snapshot. `genericProtection` counts temporary dimension protection. `dirtyLobby` flags persistent invulnerability, wrong mode, flight, collision, or world errors.

Roster suites keep Ace Race, Dragon Egg Carnival, TNT Run, Sky Blockle, and Sky Wars at 20 TPS. If second and third tie after six games, suites take the first two published ranks and record `tieBreak`. A referee decides real events. Between groups, `cc team test --confirm` resets scores and `ccprobe teams` confirms rosters.

The observer helps with robot stages and assembly callbacks. TGTTOS uses actual arrival rewards. Full kitchen tests need world mutation and menu inputs or the built-in menu. For MineHunt, wait for all Worker progress frames and hunter release. Test movement, compasses, and sidebars. Hunters then use `cc play leave` to forfeit normally. A rejected second Bingo start waits for release and retries within 90 seconds.

Before a void or death fault, capture client state. Resume Dodgebolt with the referee command after reconnect. In Dragon Egg Carnival overtime, the suite grants the dragon advancement to test the listener and settlement. It does not prove an independent dragon kill.

### Maps, sidebars, and votes

These tests run for single and split processes without the UX probe switch. Reconnect clears entity and scoreboard caches but preserves evidence.

- `players[].virtualMaps` counts 128 × 128 frames, partial and cursor updates, pixel bytes, and icons per ID. Slider IDs span 1,100,000 to 1,101,023. Leased IDs span 1,200,000 to 1,999,999. Invalid IDs, rectangles, byte lengths, or glow frame map components fail. Menu icons without maps count separately. After merging, require a full frame for every reference and update. During `PROGRESS`, require game-specific frames in the robot course, Bingo, BuildMart, Frost Hunter, and Frostbite Conquest. Set `CC_TEST_WORLD_ROOT` to scan isolated worlds read-only after exit. The scan skips symlinks and fails on leftover `map_*.dat` files.
- `players[].hud` rebuilds sidebars from objective, score, reset, and team packets. Merge updates within 35 ms. Require at most 15 lines with no unexpanded braces or legacy colors. Spectator metrics cannot be empty placeholders during play. Every match tests player boards. Spectator suites require spectator boards too. Action bars need two nonempty fields separated by `│`. Inspect `dual` and `lastDual`.
- For `suite:championship`, use the default Chinese `boards.voting` at normal speed. Supply eligible maps for TNT Run, Battle Box, BuildMart, and Parkour Tag. Allow at least six public seconds, a nonzero hidden period, and at most 120 seconds overall. Allocate 30, 20, 10, and 4 votes. All 68 clients must see `64/64`, four counts, hidden question marks, eight slowing reveals, the TNT Run win, and lobby restoration. Compare title ticks, median arrival time, and both action fields.

## Competition supervisor

After administrators approve entries and all-bot teams in cc-web, run `npm run bot:supervisor` on the bot host. `fleet-supervisor` starts workers by confirmed team, up to 16 teams of four. It cannot change registration. Keep test leases and control commands out of this deployment.

The supervisor holds only `CC_BOT_HMAC_SECRET` as `cc-bot`. Under `/api/internal/bot-runtime/` it uses `manifest`, `credentials`, `outbox-status`, `deactivate`, and `heartbeat`. It waits for AuthBridge sync before proxy login. Temporary credentials live only in memory.

Compose defaults to `http://cc-web:3000`. Set `CC_BOT_WEB_BASE_URL` for other endpoints. Across hosts, use HTTPS. For direct use on trusted private HTTP only, explicitly set `CC_BOT_WEB_ALLOW_INSECURE_HTTP=true`. Set `CC_BOT_MC_HOST` and `CC_BOT_MC_PORT` for the proxy (defaults `proxy` and 25565). `CC_BOT_NETWORK` names an existing external network, normally `game`. Mount map files read-only in local Compose overrides and use container paths for `CC_ROBOT_MAP` and `CC_CONQUEST_MAP`.

### Host setup

From the repository root, use [tools/cc-bot](../../tools/cc-bot). The source defaults to `harness/protocol-client`. Override it with `--source DIR`. Set `CC_BOT_PRODUCTION_DIR` or pass `--production` explicitly. Prepare a mode `0600` `.env` with the BOT secret. Only on the first takeover of differing same-name files, add `--adopt` to deploy.

```bash
tools/cc-bot check
tools/cc-bot deploy --production "$CC_BOT_PRODUCTION_DIR"
tools/cc-bot status --production "$CC_BOT_PRODUCTION_DIR"
tools/cc-bot logs --production "$CC_BOT_PRODUCTION_DIR" --no-follow
```

Deploy runs container tests, syncs source, validates Compose, builds the image, and waits for health. Use `--skip-checks` only immediately after testing identical source. Later deployments compare `.cc-bot-source-manifest.json` and stop on production conflicts. They preserve local `.env`, `maps.json`, `map.yml`, Compose overrides, reports, dependencies, Git data, and `release.json`.

Logs follow the latest 100 lines by default. Drain first, then run `tools/cc-bot stop --production "$CC_BOT_PRODUCTION_DIR"`. Use `tools/cc-bot debug-clean` for temporary labeled debug containers.

### Team operations

In the deployment directory, run `bin/cc-botctl` with one of these actions. All except preflight use the local control socket.

| Action | Purpose |
| --- | --- |
| `preflight --strict` | Inspect configuration before startup. Add `--network` or `--squads=16` to test reachability or team count. |
| `status` | Read team, match, connection, and hibernation state. |
| `reconcile` | Retrieve the confirmed roster and compare teams after a change. |
| `hibernate --auto` | Release eligible idle team workers during finals. |
| `hibernate <team-key>` or `wake <team-key>` | Select one team. Omitting the key broadens the scope. Protect active teams. |
| `drain` or `stop` | Confirm staggered exits, worker shutdown, credential deactivation, and final heartbeat. |

A `HIBERNATED` team restarts on wake or nonfinal activity. Inspect each team between rounds. Authenticated bots receive `cc:bot_state`. `VulcanBotExemptionBridge` and CCAntiCheat trust only server identity. Never grant exemptions by name or self-report. Test spectator sprint separately.

Follow 20 Hz physics and wait for login and teleport after each world change or reconnect. Only the driver controls a two-seat vehicle. Deduplicate votes by window ID and `window.revision`. Bots abstain when human teams participate. All-bot matches follow voting policy. Keep the normal packet rate.

`detachChunkBytes` separates chunk slices from large buffers. `WorkerChunkPool` shares immutable data and isolates local edits. Release columns on world changes and clear unreferenced chunks at lobby return and exit. Compare RSS, external memory, chunk references, and worker counts after multiple rounds. Track Folia tickets and generations separately. Require zero `moved too quickly` messages, vehicle resets, duplicate votes, and leftover credentials. Test [reconnects](../../docs/04-development/11-engineering-constraints-and-standards.md#reconnection-by-game) and [visibility](../../docs/05-validation/02-spectator-visibility-validation.md).
