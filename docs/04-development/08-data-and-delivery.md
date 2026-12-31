# Data, scoring and delivery

Before changing persistence, identify the records that change together, the single writer, when readers see results and how to recover if a commit acknowledgment disappears. See the [match lifecycle](07-match-lifecycle.md) for release order and [plugin updates](../../README.md#plugin-updates) for artifact names and paths.

## Database setup and migration

Set `database.type` in `config.yml`. Give Core a database and account separate from cc-web. Before switching engines, migrate and compare the data. Restart after connection changes.

| Engine | Empty database script | Requirements |
| --- | --- | --- |
| `MARIADB`, `MYSQL` | `schema.sql` | Test creation, upgrades, commits and repeated writes on each real engine. |
| `POSTGRESQL` | `schema-postgresql.sql` | Create `database.schema` first (default `public`). Configure encrypted connections with `database.ssl-mode` and `database.ssl-root-cert`. |
| `SQLITE` | `schema-sqlite.sql` | The default file is `state/championships.db`. One connection with write-ahead logging suits standalone servers and isolated tests. |

Keep the three scripts in `core/core-runtime/src/main/resources/database/`, the migrations and the [database tests](02-testing.md#database-and-redis-integration) in sync. `DatabaseMigrationController` upgrades existing databases in `cc_schema_migrations` order. Database migrations, `dont-edit-this.version` in YAML and published map revisions advance independently.

| Domain or migration | Required behavior |
| --- | --- |
| Maps and chat | `cc_maps.mapId` ties registration to free-play writes and map renames. `cc_public_chat_mutes` records public chat restrictions. |
| `team-entrant-kind` | `teams.entrantKind` distinguishes `HUMAN` and `BOT`. Existing rows default to `HUMAN`. Never infer identity from player or team names. |
| `event-finale-outcome` | `EventStateStore.recordFinale` writes `FinaleOutcome` to nullable `cc_active_event.finaleJson`. Use the event ID captured at admission to record the game, champion, decision method and time. Late results cannot overwrite a new event. Tests and DAILY leave this field untouched. |
| `vote-pool-state` | The single `cc_vote_pool` row uses `id=1`. `restricted` limits eligibility, `gamesJson` stores distinct scoring games in order and `updatedAt` records the change. |
| `frostbite-showdown-name` | Replace `FrostbiteFrenzy` with `FrostbiteShowdown` in scores, daily records, map registration and both `gamesJson` fields. Preserve published manifests and score journals. Read historical names with `GameTypeEnum.fromStored`. |

For each engine, test an empty database and an upgrade from historical data. Make sure that old teams keep members and default to human, null finals load and decided results match the leaderboard after restart. An empty voting pool must inherit the active unarchived event. An explicit `all` must survive restart and refresh ballots on other Core nodes. Repeated startup must neither add duplicate columns nor count points twice.

In `RedisConsumerLoop`, separate control and blocking connections and their timeout budgets. Set read timeout to `max(10s, block + cmd)`. Use backoff with jitter and rate-limited warnings during disruption. Reset on recovery. Match redeliveries by original transaction ID and inbox sequence. Never clear the database or discard pending Redis entries to hide a backlog.

## Writers and visibility

| Data | Write path | When readers see it |
| --- | --- | --- |
| Regular event scores | `GameSettlement`, `ScoreJournal`, `RankDaoImpl` | Announce local results after the score log reaches disk. Database and overall rankings catch up asynchronously. |
| DAILY records | `DailySession`, `DailyStatsManager`, `DailyMatchWriter` | After transaction commit and a complete replacement snapshot |
| Independent times | `DailyStatsManager.recordPlayerTime` and its DAO | After that record commits. The match can still be unsettled. |
| Player identity | `PlayerDaoImpl`, `PlayerIdentityRows` | After commit and connection and session validation |
| Formal teams | `TeamManager`, `TeamDaoImpl` | On the main thread after commit, while the original request remains valid |
| Map names | `MapRenameService`, `MapRecordRenameTransaction` | Lock both names before commit. Open new registration and refresh readers after commit. |

Keep SQL, pools, transactions, schema and data access objects (DAOs) inside Core’s `database/` package. Callers establish current session and eligibility and pass immutable parameters. DAOs lock records, test preconditions, control transactions, suppress duplicate effects and propagate errors. Commands, menus, listeners and PlaceholderAPI extensions cannot write SQL directly. Never wait for the database on a tick or player entity thread.

`DatabaseManager.loadAsync()` initializes the pool and finishes migrations before dependent services start. On failure, log the root cause and disable the plugin. Keep partially initialized commands and listeners inactive.

Use an ordered queue per service. Pass immutable snapshots only. Do not read mutable players, teams, arenas or worlds on background threads. Compare `LifecycleTasks` tokens before changing caches after a reload or shutdown. Publish complete snapshots in one step. Report cancellation, synchronous exceptions, rejected scheduling, rollback failures and callback errors to the caller.

## Scoring and undo

The score write-ahead log (WAL) preserves batches across crashes and temporary database failures. SQLite’s own WAL is separate.

1. Register a scoring run before a regular event game. `ownerSessionId` identifies this schedule session. `scoringRunId` identifies the ranking entry. A replay of the same game can reuse the entry until undo or reset. Assign a globally unique transaction ID to each award and reuse it for every retry. Local `GameSettlement` writes `scc` to `player_points.round` for compatibility. Never use it as a round number or deduplication key.
2. Freeze roster and scores before settlement. `ScoreJournal.append` uses `PendingPointTransactionStore` to append the entire batch as one frame of `state/pending-point-transactions.wal`. Acknowledge it only after `FileChannel.force(true)`. If `stageAll` fails but the journal retains the frozen batch, keep the original call pending until a successful disk retry. Do not create another batch or announce completion early.
3. Commit each pending batch in one background transaction. Replay unconfirmed batches on startup and remove them only after database acknowledgment. If the database fails after WAL acknowledgment, keep the original IDs and retry with a ranking refresh every 1200 ticks. For stale standings, compare logs, pending entries and database IDs. Never add points manually. Automatic retries can double the award. A successful `flush` requires database confirmation for every validated pending item.
4. `/cc event undo --confirm` locks the latest status row, game and `scoringRunId`. Stop the game on the main thread and wait for release. In one transaction reverse all rounds, copies and pending local log transactions for that registration. Clear the local entries only after commit so a crash cannot revive the score.
5. Schedule reset removes registrations but retains raw scores. Importing another event invalidates old scores and clears the schedule in one transaction. Substitutions within the same event retain scores and registrations. Rankings and archives count only current valid registrations. Mark test results with test and session identities and exclude them from formal totals.

### Log recovery and rankings

Preserve the file signature defined by `PendingPointTransactionStore` and the CRC32C checksum on each frame. Startup trims an incomplete final frame and retains earlier complete batches. If the header or checksum of a complete frame fails, stop recovery and preserve the original for investigation. Compact through a flushed temporary file and atomic replacement when no entries remain or after 64 acknowledgments. Import legacy `state/pending-point-transactions.yml` on startup and rename it to `.yml.migrated` only after durable acknowledgment.

Refresh rankings on startup, score commit, undo, game order changes, roster import and Redis notifications. Every 1200 ticks, reread if pending entries remain, the cache is dirty or at least one minute passed since the last successful refresh.

Changes to `cc_active_event` and `cc_public_chat_mutes` notify peers via Redis `EVENT` and `CHAT_MUTE`. Once the database is ready, import `state/active-event.yml` or `state/mutes.yml` only if the corresponding table is empty. Append `.migrated` after import. Existing database rows take precedence.

Local `GAME` points, DAILY records and all three finals use separate result paths. For [map renames](05-world-templates-and-virtualization.md#map-renames), compensate only captured transaction IDs. For remote games, compare the original match, generation, sequence, frozen roster and result digest before crediting points.

### Remote reconciliation

Bingo and MineHunt share `remote_bingo_matches` and `remote_bingo_inbox`. Recover by Worker, slot and match. In the match row, `state` records the game outcome and `workerReleased` records slot return separately. Keep `lastEventSeq` and the release receipt.

`RemoteWorldStore` advances contiguous event sequences, inbox entries and state in one transaction. After a lost commit response, acknowledge the existing event identity without issuing another reward. If the run object is gone, reconcile a sequence gap only with a valid final release receipt. Never resume an orphaned match.

Completion and event sequences must each remain contiguous. `RemoteBingoScoring` commits sealed rewards with frozen rosters and deterministic transaction IDs. `SETTLING` waits for the batch’s WAL acknowledgment. Compare outstanding releases, pending points, Redis backlog and login readiness using [read-only inspection](../05-validation/07-bingo-regression.md#read-only-inspection). See [remote architecture](../01-getting-started/02-world-remote-architecture.md).

## Event sync

`WebEventApiClient` connects only to the configured cc-web host. Use HTTPS across hosts. Set `leaderboard-sync.base-url` and `leaderboard-sync.hmac-secret` in `config.yml`. The fixed client ID is `cc-core`. The CORE secret also supports test leases and ticket key derivation. Keep it separate from AUTH and BOT [signing keys](../03-operations/01-configuration-reference.md#signing-keys). Event commands use the connection independently of `leaderboard-sync.enabled`, which controls scheduled DAILY pushes. Core and Web use separate databases and filesystems.

| Command | Behavior |
| --- | --- |
| `/cc event teams import <link-or-token> --confirm` | Extract the token and validate event and roster. Preserve rounds and scores within the same event. For another event, invalidate scores and clear the schedule together. |
| `/cc event sync` | Only while idle, retrieve the active unarchived roster with HMAC, compare the event UUID and update members and substitutes. |
| `/cc event export [champion]` | Write `state/exports/<slug>-results.json`. Omit the champion for a local preview. With a champion and valid credentials, sign, upload and archive. Retain failed uploads for safe retry. |

Both import and sync replace temporary administrator edits to the [voting pool](../02-games/05-presentation.md#voting-and-scoring) with the returned game list. Load `VotePoolStore` when the database becomes ready. Publish Redis `EVENT` on save or clear. Peers sharing the database reread the event and pool. Changes trigger `VoteManager.ballotInputsChanged()` on the main thread. Periodic reconciliation uses the same path. Reserve `state/vote-pool.yml` for lightweight tests without database initialization. See [run an event](../03-reference/01-commands.md#run-an-event).

## Daily records

Local and remote [MineHunt](../02-games/04-daily-mode.md#minehunt) share a settlement snapshot for wins and four side statistics. Only `DRAGON_SLAIN` records the runner’s dragon time. The shortest time wins. Bingo records completions, lines, first claims and explicit rules winners. Credit remaining teammates after departures. All-zero scores have no winner. Never infer a winner from raw points in the statistics layer.

`DailyMatchProgress` belongs to `DailySession`. Track progress, milestones and duplicate suppression by actual match at start, exit and finish. `startSettlement()` succeeds once and freezes players, statistics and records. Ignore later progress.

`DailyStatsDaoImpl.saveMatch` writes all five tables in one transaction.

| Table | Contents |
| --- | --- |
| `daily_match_results` | Details unique by `(matchId, uuid)` |
| `daily_player_stats` | Overall totals |
| `daily_map_player_stats` | Per-map totals |
| `daily_pkw_records` | Parkour Warrior records |
| `daily_player_records` | MineHunt records |

Increment totals only for newly inserted details. Repeated delivery adds nothing and partial replay adds only missing players. Any failed player write rolls back the batch. When adding unique constraints, retest duplicate detection. Invalid formats and excess field lengths must remain errors.

Retry once with a fresh connection for transient errors, recoverable exceptions and SQLState prefixes of `08`. After a lost acknowledgment, reread committed results. DAILY has no equivalent durable score journal. Persistent failures can leave a match unrecorded even after players return to the lobby. Inspect logs and compare detail and aggregate rows by `matchId`.

`DailyStatsManager` builds `DailyStatsTables`, `DailyLeaderboards` and immutable `DailyStatsSnapshot` on the same background queue. Serve the last complete snapshot during slow writes. The next successful update after failure triggers a full reread. Main-thread menus and PAPI never query storage. Use the merged transaction result after a map rename.

Web and menus use exact registered map names. Return no PAPI result for ambiguous abbreviations. Independent time keys include map revision, rule revision and type. Use `DailyRecordEntry.podium` for the top three. Test new metrics across totals, individual maps, ties, missing values, numeric formats, web and placeholders.

## Teams and identity

Keep the UUID index `formalTeamByPlayer` current through membership changes, transfers, identity replacement and reconciliation. Temporary DAILY and test teams have separate lifetimes and cannot edit formal rosters.

Only the current identity mode can confirm a UUID. If another UUID owns the name, use [explicit migration](04-player-uuid-contract.md). Historical names in scores cannot prove ownership. Preserve membership and `isSubstitute` on rename or migration.

`TeamManager.edit` reserves resources for one request. `TeamEdit` writes in the background and publishes on the main thread within its lifetime. Handle synchronous exceptions, asynchronous failures, cancellation and unload for creation, deletion, full replacement, membership changes and transfers. Keep caches until commit. An old request cannot release a newer lock.

Before moving a member, compare source ID, target object and member UUID. Update the existing row. Distinguish formal, temporary and lobby identities in displays. `TeamDaoImpl.readRoster` snapshots all teams, including empty ones, with one left join. `FormalRosterUpdate` defers protected teams and every transfer involving them as a unit. Refresh unrelated teams independently. Later member passes must respect the same protection.

## Evolve storage and configuration

1. Define ownership, nullability, duplicate rules and historical backfill. Review login, renames, bulk UUID migration, map changes, archives, replay, undo, deletion, rankings and caches.
2. Update all three schema scripts. Append a unique consecutive migration to `DatabaseMigrationController`. Never edit or reorder released steps. Test fresh and old databases, concurrent initialization, repeat startup, interruption and retry on all four engines.
3. Register tables containing map names with `MapRecordRenameMigration`. `MapTemplateStore.renameTemplate` detects collisions and records reverse moves. Before commit, reverse directory moves if needed. After commit, recover failed cache updates by rereading storage.
4. Give each key one [configuration schema](01-development.md#data-and-configuration). Distinguish missing keys, explicit nulls, wrong types and unknown formats. Add text to defaults and test existing overrides. Never hide missing resources with Java fallback strings.
5. Before removing old formats, inspect deployments, templates, external clients, snapshots and readers. Document source and target formats, incremental conversion, rejected unknowns and preserved values. Deliver configuration migration with its JAR. Never lower the header, replace the entire configuration or retain forwarding methods to mask failures.

## Merge checklist

- [ ] Describe player-visible changes, modules, entry points, callers, stored data and retained administrator overrides. Search reflection, commands, events, serialization, resources, docs and tests before removing entry points.
- [ ] Identify each state owner, lifetime, triggers, final write and cleanup. Pass immutable snapshots across threads and compare request generations.
- [ ] Test success, rejection, partial completion, timeout, duplicate delivery, late callbacks, reconnects, immediate reuse after stopping and unload. Protect unrelated teams, arenas and newer connections.
- [ ] Compare Core and Worker code, defaults, live configuration and protocol tests for shared changes. Explain compatibility for one-sided delivery.
- [ ] Run [tests](02-testing.md) and static checks for affected modules and dependencies. Run full regression for shared logic or cross-module refactoring. Record commands, counts, skips, server builds and environment limits.
- [ ] Update operations, development and reproducible validation guides. Keep one-off scripts, logs, screenshots and temporary migration tools outside Git.

## Deployment and rollback

For documentation alone, run static documentation checks. For code, identify every dependent plugin that bundles a changed module. Build from the root with `-pl` and `-am`, or use `mvn -B -ntp clean package` for cross-module cleanup. Review failures, errors and skips.

Compare exact installed filenames, configuration headers, update directories and pending updates. Rehearse migrations on temporary configuration copies. Preserve overrides, explicit nulls and map publication state. Keep credentials out of notes and logs.

Stage only matching affected JARs. Core and AuthBridge go into Paper’s `plugins/update/` and Worker into Folia’s `plugins/update/`. Never overwrite running backend JARs. Replace AuthProxy by exact name under BungeeCord’s `plugins/`. Leave unrelated updates intact and keep backup JARs out of plugin directories.

### Activate and test

1. Record build, staging, activation and functional acceptance separately. If acceptance pauses, preserve running instances and player sessions.
2. Suspend admission. Drain schedules, score queues and world returns. Before every restart, require explicit zero counts from `list` on Core and Worker and `glist` on the proxy. Stop on any failed query or online player. Follow the [rolling upgrade](../03-operations/01-deployment-and-migration.md#rolling-upgrade) in proxy, Worker, Core order for affected servers.
3. Inspect startup time, consumed updates, enabled plugins, migrations, maps, language, teams, commands and placeholders. On the proxy, inspect AuthProxy startup and listener state in `proxy.log.0`. For remote changes, test routing, readiness, arrivals, returns and world reset.
4. Stay within approved production tests. Reserve full three-round load tests, forced interruption, fault injection, destructive database cases and test world commands for isolation.

### Recover from failure

Identify the actual loaded JAR and configuration. Preserve the first root exception, later cleanup errors and affected scope. Resolve initial configuration failures before downstream menu or PAPI errors.

Before restart, replace only pending files confirmed to belong to this delivery. After restart, rebuild a known stable commit and use the same delivery process.

If database, score log, world or persistent messages changed format, stop related writers first. Assess compatibility and recovery points. If older code cannot read new data safely, fix forward or restore code, configuration and data from one consistent backup. Never mix scoring formats. Production data restoration and deletion require explicit authorization.
