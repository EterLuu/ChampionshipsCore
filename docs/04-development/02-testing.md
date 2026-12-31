# Testing

Start with the affected modules. For changes to packets, threads, teleports or cross-server behavior, also test on isolated servers. Use the [release checklist](11-engineering-constraints-and-standards.md#release-checklist) before merging.

## Test layers

| Layer | Run | What it covers | Limit |
| --- | --- | --- | --- |
| Static analysis | Checks in `scripts/` | Packages, links, tables and spectator calls | Cannot exercise runtime behavior |
| Java | `mvn test` | Rules, configuration, state machines, storage and Redis | Bukkit doubles differ from live servers |
| Offline protocol client | `npm test` and `npm run test:scenarios` | Parsing, actions and reports | Synthetic inputs cannot prove server acceptance |
| Isolated servers | Paper, Folia and BungeeCord | Network, threads, worlds, login, spectators and transfers | Evidence applies only to exercised scenarios |

Keep runtime test facilities intact. `world/world-loadtest` runs as a plugin. Core test sessions and Worker world release are live features.

## Documentation contracts

For ordinary prose, run `python3 scripts/check-docs.py`. When a table changes, run its tests immediately.

| Guide | Tests | Contract |
| --- | --- | --- |
| [Game guide](../02-games/01-games.md) | `GameTypeEnumTest`, `check-docs.py` | Three columns match labels, commands and enum names. |
| [Integration table](06-game-integration.md#game-integration-table) | `FormalEventMapResolverTest`, `check-docs.py` | Seven columns match topology, rotation and DAILY support. Keep only this table between `## Game integration table` and the next level-two heading. |
| [Reconnection](11-engineering-constraints-and-standards.md#reconnection-by-game) | `check-docs.py` | All 23 games appear once. |
| Capacity and geometry | `FormalCapacityTest`, `StartCellsTest`, `BasinMechanismsTest` | Full capacity, safe starting cells and mechanism entities |

```bash
mvn -B -ntp test -pl core/core-spi,core/core-runtime -am \
  -Dtest="GameTypeEnumTest,FormalEventMapResolverTest" \
  -Dsurefire.failIfNoSpecifiedTests=false
```

## Modules and fixtures

Mirror the production package under the owning module's `src/test/java`. End class names in `Test`. Put cross-module cases in the `core/core-plugin` root or `integration` package. `core-runtime` and `core-games` publish fixture JARs only for downstream tests. For gameplay or scoring, add the corresponding live scenario.

| Module | Coverage |
| --- | --- |
| `shared/common` | Codecs, immutable snapshots, state machines and deterministic IDs |
| `shared/platform-bukkit` | Player state, templates, scheduling and objective observers |
| `shared/redis` | Consumer groups, retries, acknowledgments and dead letters |
| `world/bingo-rules` | Evaluation, scores, rankings, replay and results |
| `world/minehunt-rules` | Teams, tracking, elimination and outcomes |
| `world/world-worker` | Admission, events, entity threads and release |
| `world/world-loadtest` | Load configuration, statistics and cleanup |
| `core/core-spi` | Game types, modes and public interfaces |
| `core/core-runtime` | Scheduling, zones, database, scores, identity and admin commands |
| `core/core-games` | Games, templates, Studio and placeholders |
| `core/core-plugin` | Startup, dependency order and integration |
| `auth/auth-bridge`, `auth/auth-proxy` | Signatures, sync progress, offline cache and maintenance |

Call production entry points and assert results and side effects. Avoid duplicating algorithms. Construct models directly. Use `TestObjects` only to bypass Bukkit startup and initialize state explicitly. Parameterize boundary and role cases, but keep rollback, cancellation and retry cases separate.

Reuse each plan for one configuration and seed while covering different seeds and failed generation. Replace whole static collections through `ConfigurationStateExtension`. Restore Bukkit registries in `finally` or `@AfterEach`. After moving tests, clean the build to remove stale Surefire bytecode. Assess the behavior each case covers. Parameter counts alone cannot establish coverage.

## Arena and session tests

After changing allocation, sessions or `--arena`, run these tests.

| Module | Test | Behavior |
| --- | --- | --- |
| `core-runtime` | `SubArenaScalingPolicyTest` | Scale by teams and exclude inactive zones from placement and spectating. |
| `core-runtime` | `ArenaSlotManagerTest` | Register, scale, rename, roll back and reserve arenas. |
| `core-runtime` | `ArenaSlotSessionLifecycleTest` | End or abort only the current session and replace rosters correctly. |
| `core-runtime` | `ArenaSlotWaitingTest` | Reconnect during loading, introductions, breaks and scoring. |
| `core-runtime` | `MatchProtectionTraitTest` | Protect lessons, freeze countdowns and rescue falls. |
| `core-runtime` | `MultiBoutMatchFlowTest` | Time bouts, expire stale tasks and defer scoring. |
| `core-games` | `LaserShowdownGridTest` | Allocate spawns and preserve copy numbers. |
| `core-games` | `FrostbiteGridTest` | Assign four zones, destinations and viewer entries. |
| `core-games` | `HotyCodyDuskyGridTest` | Split basins, enforce bounds and merge small groups. |
| `core-games` | `TNTRunGridTest` | Rotate towers and enforce active bounds. |

`PartitionedGridFixture` covers 2, 4, 5, 8, 12 and 16 four-player teams with omitted selection, `auto`, `all` and `2,4`. Balance total seats across zones. Each team's zone counts must differ by at most one. Test actual chunks, menus and mechanisms with [zones and seats](../05-validation/01-game-start-validation.md#zones-and-seats).

## Database and Redis integration

Use disposable local instances only. Tests create and delete databases. Never connect to production, shared development databases or live Redis. SQLite runs without flags. Maven skips other integrations unless you supply their properties.

| Property | Prerequisite and tests |
| --- | --- |
| `-Dtest.postgres.port` | Local OS user can create PostgreSQL databases. `DatabaseFoundationTest` covers default and `cc_core_test` schemas. |
| `-Dtest.mariadb.port`, `-Dtest.mysql.port` | Create and drop temporary databases. Test tables, repeat startup, migrations and reads and writes. |
| `-Dtest.mariadb.uri` | Isolated Core schema for `PlayerIdentityConcurrencyTest` login, rename and UUID migration |
| `-Dtest.mariadb.scoring.uri` | Create and drop temporary databases for `ScoreRunIntegrationTest`, `DailyMatchWriterTest` and `RemoteWorldStoreTest` |
| `-Dtest.redis.uri` | Local Redis for `RedisStreamConsumerTest` and `RedisMatchTransportTest` |

Supply MariaDB and MySQL credentials through `CC_TEST_DB_USER` and `CC_TEST_DB_PASSWORD`. Keep passwords out of commands, scripts and logs. Both `jdbc:mariadb://...` addresses can share an isolated instance.

```bash
mvn -B -ntp clean test \
  -Dtest.postgres.port="$PG_PORT" \
  -Dtest.mysql.port="$MYSQL_PORT" \
  -Dtest.mariadb.port="$MARIADB_PORT" \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"
```

Read Surefire reports for skips. After interruption, remove only databases and processes you can attribute to this run. See [database evidence](../05-validation/06-lifecycle-regression.md#database-evidence) and [Bingo regression](../05-validation/07-bingo-regression.md).

## Protocol and live tests

Run both offline [client suites](../../harness/protocol-client/README.md) before connecting to isolated servers.

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

Live acceptance covers client changes, packets, reflection, Folia threads, AuthMe, UUIDs, proxy forwarding, teleports, death, respawn, visibility, spectator roles and remote admission through world release.

1. Create a session and confirm its ID and every lease.
2. Connect 64 bots in `resident` mode with `idle` actions. Confirm stable login and connections.
3. Select actions from the [game matrix](../06-unattended-testing/02-game-test-matrix.md) and start play.
4. Read phase, round and role from [structured telemetry](../06-unattended-testing/01-game-test-research.md#structured-telemetry) on `cc:test_telemetry`. Avoid inferring state from titles or chat.
5. Collect every client report and stop with the same session ID.
6. Confirm cleanup and sample Core rosters, scores, Redis groups and worlds. Inspect individual players across rounds even if totals pass.

Automation must follow the [managed command protocol](../06-unattended-testing/01-game-test-research.md#managed-commands).

## Maven commands

Test Core, Worker and their dependencies together.

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test
```

To target a single class, allow upstream modules without a match. Make sure that the intended module ran at least one test. A typo can otherwise pass silently.

```bash
mvn -B -ntp -pl core/core-plugin -am test \
  -Dtest=GameStartServiceTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

For repeated module runs, install dependencies locally. Repeat installation after upstream changes.

```bash
mvn -B -ntp -DskipTests -pl core/core-games -am install
mvn -B -ntp test -pl core/core-runtime
mvn -B -ntp test -pl core/core-games
```

Before merging, run all Java tests and static checks. Reserve `mvn -B -ntp clean package` for plugin delivery.

```bash
mvn -B -ntp clean test
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
```
