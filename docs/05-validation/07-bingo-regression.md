# Test and troubleshoot Bingo

Compare Core `LOCAL` with Folia Worker `REMOTE` using the same card, UUIDs and rules. Compare accepted completion order, player transactions and final summaries against the [shared engine](../04-development/10-bingo-development.md). Record automation, isolated native tests, read-only evidence and untested cases separately.

| Symptom | Start here |
| --- | --- |
| Connected to proxy but absent from play | [Arrival rules](#match-cases), [managed sessions](#managed-test-sessions) and [connection races](#connection-races) |
| Incorrect score or lines | [Fixed card](#fixed-card), [concurrent scoring](#concurrent-scoring) and [storage](#read-only-inspection) |
| Slot remains locked | [Failure matrix](#failure-matrix), [receipts](#read-only-inspection) and [world replacement](#supervisor-and-world-replacement) |

## Isolated environment

Never inject outages, fabricated messages, items or test matches into production or live storage. Keep temporary probes and redacted reports under `/tmp`.

1. Use isolated Paper, Folia, BungeeCord, worlds, service names and synthetic accounts on loopback or a closed network. Separate MariaDB databases and Redis namespaces for protocol and Maven tests.
2. Record commits, JDK, Paper, Folia and PacketEvents builds, map and rule configuration, reuse switches and initial row counts. Build Core and Worker from one commit. Configure [world reset](../../world/world-worker/README.md#world-reset) and confirm ownership of disposable retirement paths.
3. Supply [isolated connection variables](../04-development/02-testing.md). Use targeted tests for diagnosis. Before delivery run the full package and static suite from the root and inspect skipped integration tests.

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test \
  '-Dtest=Bingo*,DefaultBingo*,RemoteBingo*,RemoteWorld*,FormalTransferGateTest,MineHunt*,TaskGenerator*,TaskPool*,Worker*,DurableEventOutboxTest,ScoreJournalTest,Daily*,Redis*,TestWebLeasesTest,TestSession*,TestIdentity*,TestAuth*,TestLease*,TestBot*' \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"

mvn -B -ntp clean package \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
git diff --check
(cd harness/protocol-client && npm test)
```

Run `LOCAL` first. Wait for idle before `REMOTE`. Start Worker before Core. Inspect proxy names, Redis namespace, consumer groups and backend connectivity. Enable `test.enabled` and signed leases on both ends only for managed tests.

For each round record `matchId`, `epoch`, state timeline, final event and completion sequences, claims, three world UUIDs, team scores, database deltas, returns and actual release. Label shortened test timers.

## Fixed card

Use preset `area`, two red players, one blue and two spectators. Set `games.Bingo.rules.card-width` to 3 in `config/games.yml`. Keep default `games.Bingo.scoring`. Save this pool as `games/bingo/cards/check.yml`. Set `games.Bingo.rules.cards.selected` to `check`, clear its difficulty table selection and keep `MEDIUM` weight positive. Require nine entries at startup.

```yaml
singletons:
  items:
    - { material: FLOWER_POT }
    - { material: PAINTING }
    - { material: ARMOR_STAND }
    - { material: ITEM_FRAME }
    - { material: CAMPFIRE }
    - { material: POPPY }
    - { material: DANDELION }
    - { material: CORNFLOWER }
    - { material: OXEYE_DAISY }
```

1. In each mode start `/cc game start bingo area all`. Once viewing opens, join both spectators with `/cc spectate bingo area`. Inspect roster, modes, routing and arrival. After countdown require player cards and summary-only spectators. Deny credit during preparation and either spectator mode.
2. Inspect actual cell order and type, including crafting conversions. Fix the seed for repeatable layout. Have one red player complete all nine. Record server acceptance order independently of inventory changes.
3. Expect nine firsts worth 540 and eight lines. Each red member earns 50 on each of the first four lines and 25 on each remaining line, or 300 each. Red totals 1140, blue zero. A solo sweep gives 840. Require exactly nine completion messages per connected client before victory. Manual `GAME` leaves official transactions and totals unchanged.
4. Repeat one square across teams for 60 then 50. A teammate repeating it earns zero. Right-click the offhand card and reconnect. Restore card, location, progress baseline and team. Repeat spectator exit and entry without old receipts moving the new connection.
5. Restore normal card pool, map parameters and difficulty table after tests. Inspect default generation, task conversion, dimension filters and replacement entries. Stop disposable services and clients.

## Event and statistic card

Use a separate 3×3 pool in both modes. Compare two solo teams with a pair against a solo player. Add two spectators to each test. `FRUIT` is a fixture group. Translate custom production groups in language files.

```yaml
singletons:
  items:
    - { material: POPPY }
    - { material: CORNFLOWER }
    - { material: OXEYE_DAISY }
  statistics:
    - { stat: BOAT_ONE_CM, count: 1 }
  mine:
    - { block: IRON_ORE, count: 2 }
  events:
    - { trigger: eat, param: COOKIE }
    - { trigger: eat_all, param: [COOKIE, APPLE], icon: FRUIT, count: 2 }
    - { trigger: toot_goat_horn }
    - { trigger: shoot_firework_crossbow }
```

1. Compare `BingoEventTrigger` and [event routing](../04-development/10-bingo-development.md#event-routing) to actual Bukkit registrations. Require every `BingoObjectiveListener` method through `BingoSession`, `EventScope`, `BingoEvents`, `ScopedEventRouter` and remote `WorkerListener` as applicable. Inspect types, priorities, cancellation and unload. Reflection alone cannot demonstrate registration.
2. Cancel cookie consumption and repeat as spectator. Neither changes cells or the eaten set. A real cookie clears its own task. An apple afterward clears `eat_all`. Reverse the order and try duplicate and unrelated foods. Preserve the eaten set through replacement and reevaluate against new members.
3. Sound a goat horn and shoot a firework crossbow. Require one completion each. Exclude handheld fireworks, failed shots and canceled actions.
4. Start with nonzero statistics. Mine one iron ore without completing, then one deepslate iron ore to finish. Reset counts next match. Entity-thread fixture edits can supplement actual mining only.
5. Row the same boat back and forth. Exclude canceled movement and teleport distance. Require no completion at 9.5 blocks and one after another 0.5. Compare player, vehicle and vanilla statistics. `BingoStatisticsTest` expects no extra reads over 100 unrelated movements.
6. Finish once with flowers and once with rowing. Require all nine messages before victory, 840 solo or 1140 for a pair, full return and immediate clean restart.

Reject unknown triggers, `count: 2` for one-shot events, missing `eat` parameters, invalid `wear_duration` materials, duplicate biome or food members below required counts and invalid later remix batches. See `BingoContentCatalogTest`, `RemoteBingoContentTest`, `BingoObjectiveListenerTest`, `BingoCompletionScoreTest` and `WorkerObjectivesTest`.

## Match cases

| Case | Procedure and requirement |
| --- | --- |
| Local cancellation | Remove the introduction point and require spawn fallback. Wait the full preparation interval. Abort during preparation, scatter and final countdown separately. Restart without stale cards, teleports or clocks. |
| Remote `GAME` and `EVENT` | Use 16 teams. `FormalTransferGate` batches by team with `world-games.formal-transfer.max-in-flight` default 8. Allow 35 seconds per attempt, three attempts, 45 seconds stalled and 240 total. Full arrival gives immediate `START`. With at least one per team and 90% overall allow `START_SHORT`, notify admins and finish transfers. Otherwise abort with `formal-arrival-shortfall`. Inspect `FORMAL_TRANSFER` logs. |
| Late members | Start with registered players offline. Rejoin during placement and play. Queue transfers through the gate. Restore landed players' cards and positions. |
| `DAILY` or `TEST` | Omit a required player, break test routing or delay landing. Continue timeout after `READY`. Count only `PLAYER_ARRIVED`. Require `arrival-timeout`, clean release and successful restart. |
| Official handoff | Run two rounds with `/cc event start bingo area all`. Retain players and selected viewers between rounds without replacing worlds. Link predecessor receipt to successor. Isolate scores and rosters. After final return replace three dimensions and compare transaction counts, IDs and totals. |
| Daily lines | Vote via `/cc play`. Withdraw a teammate outside the party. Credit only remaining players. Test three lines, simultaneous lines and all-zero results. Apply rule winners without inventing a zero-score winner. Preserve official points. |
| Inventory and state | Split gear across inventory and offhand. Detect full sets in one scan. Preserve unrelated progress, initialize tasks once, read vanilla stats without edits and exclude ineligible or offline wear. Count trips once without teleports or duplicate vehicle compensation. |
| Rendering | Render seven default types in both languages. Test binary manifest round trips and Folia registry preflight. Reject missing fields and invalid later batches at `PREPARE`. Inspect names, descriptions, styles, icons, counts, glow, masks and actual pixels. |
| Remixes | Test differing cards on reconnect, variation batches, parallax maps and menus, chain adjacency, last square and cooperation. Judge logical cells. Keep completed cells, suppress old events and hidden answers and finish when the last available cell locks. |
| Deadline | Inject one tick before, on and after cutoff with late UI refresh. Require `observedGameTick < durationSeconds * 20` even in replay. Break ties by tick then scoring team number. |
| Viewers | Interleave spectator changes, reconnects, vanilla spectators, invisibility, dimension changes and between-round exits. Require [full Tab](02-spectator-visibility-validation.md), no spectator credit and no stale connections, seats or aborted messages. |

## Managed test sessions

Record separately from manual play, official pairs of rounds and [capacity testing](03-bingo-performance-validation.md). Restore default cards and difficulty. Enable three-dimension replacement. Record world UUIDs and baseline official players, teams, membership, scores and daily rows.

1. Enable `test.enabled` on both servers. Explicitly grant `cc.test.automation` to the sender, including console if used. Admins do not inherit it. Allow 64 connections through proxy and backend. Cover queue, returns and reconnects with [identity leases](../06-unattended-testing/01-game-test-research.md#identity-and-uuid).
2. Start `/cc game test single start bingo area default EASY NONE`. Issue leases and connect one [protocol client](../../harness/protocol-client/README.md) before scaling to 16 teams of four. Require AuthMe and AuthBridge even in offline fixtures. Never record raw signatures.
3. Wait for `/cc game test status` to show `READY`, `bound=64` and `transient teams=16` before `/cc game test run`. `RUNNING` can precede manifest delivery. Separately require match `READY`, 64 unique arrivals and `STARTED`. See [entry timeouts](../01-getting-started/02-world-remote-architecture.md#entry-timeouts).
4. Complete several squares and repeat one with a teammate. Compare `TASK_COMPLETED`, `testRun=1` transactions and test standings with zero official changes. After `FINISHED`, require lobby reconnects, three new UUIDs, `RELEASED` and `workerReleased=1`.
5. Keep natural `COMPLETED` until reading the harness report. Reject a new session before cleanup. Run `/cc game test stop --confirm` and require `NONE` and unchanged official data. Create `config/test/events/bingo-return.yml` under isolated Core data.

```yaml
rounds:
  - { game: bingo, map: area, difficulty: LITE, remix: NONE }
  - { game: bingo, map: area, difficulty: NORMAL, remix: NONE }
```

6. Run `/cc game test event start bingo-return` and reissue leases. For each `TEST_EVENT` round inspect manifest, difficulty, 64 arrivals, return and release. Reauthenticate all 64 between rounds. Retain 16 temporary teams and cumulative scores. Require a new match and three new worlds. Stop with confirmation and remove temporary teams and identities before restarting.
7. Repeat through [managed runs](../../harness/protocol-client/README.md#core-managed-runs) with fixed `bingo`, eight processes and eight clients each. Wait for all issues before connecting. Require two `PREPARATION → COUNTDOWN → PROGRESS → END` sequences per unique player. With no disconnects and reauthentication on each return, expect five PLAY entries and three submissions each.
8. Split `scoreHistory` by `phaseTransitions`. Require real server score updates in each player's two `END` windows. Objective creation and removal alone fail. Across shards require positive `PROGRESS` movement, item use, entity interaction, task actions, item updates and scoreboard feedback. Require movement even within reach. Accept actions and feedback in different shards of the same round.
9. Test rejection of zero movement, waiting-only actions, removal-only feedback, missing shards and expected packet counts above totals. Compare both ends by `matchId + epoch`, test `runId`, cells, lines, rows, unique transactions and totals. Sidebar ordering cannot reconstruct the ledger. At `COMPLETED` require the stop file and complete shard reports. Close only the original session. Require `NONE` and baseline data.

### Three-stage reconnect

After a natural two-round run, use a fresh session and a new stop-file path. Add these variables to the managed environment. Adjust delays for observed isolated behavior.

```bash
export CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END
export CC_TEST_DISCONNECT_DELAY_MS=1100
export CC_TEST_RECONNECT_ATTEMPTS=6
export CC_TEST_RECONNECT_DELAY_MS=2400
```

1. Inject once per client per target phase for 192 reconnects. Require three `reconnectHistory` phases each, equal nonempty `uuidBefore` and `uuidAfter`, ready worlds and team data. Separate ordinary transfers and deliberate aborts.
2. With AuthMe required on every return, expect four Core logins per player for one round or five each (320 total) with injections only in the first of two rounds. For each connection require Core join, AuthMe confirmation and departure in order. Reject missing, late or reused confirmations. `authDialogSubmissions` measures client attempts only.
3. Test departure before confirmation, late approval, old quit after new pre-login, expired tasks and temporary cache collisions. Preserve official caches and new seats. Old callbacks cannot initialize players or retry transfers. See `PlayerListenerTest`, `TestSessionLifecycleTest` and `TestSessionManagerTest`.
4. Delay safe scatter beyond ten seconds. Keep reconnects in waiting until all destinations exist. Run the full countdown. Prevent duplicate `PLAYER_ARRIVED`.
5. Complete a square before progress disconnect. Repeat for zero, then finish another or a line. Preserve team, card and history. Require `END` score evidence before settlement disconnect, excluding lobby updates. Require full second-round arrival and eventual `NONE`.
6. Unset all four variables before natural runs.

### Concurrent scoring

Use an isolated default 3×3 `POINTS` card and no other test writers. Reconcile by `matchId + epoch`. Each cell across 16 teams pays 60, 50, 40, 30 and 20 plus eleven awards of 10, totaling 310.

| Case | Inputs | Expected ledger |
| --- | --- | --- |
| One line | Assign three item cells to the first three members. The fourth repeats the first. Leave other progress unchanged. | Reject 16 duplicates. Accept 48 cells for 930. Pay 64 line awards of 50 for 3200. Seven entries per team give 112 unique transactions and 4130 points. Counts at 10, 20, 30, 40, 50 and 60 are 33, 3, 3, 3, 67 and 3. Every member receives credit. |
| Two lines | Number row-major from zero. Give each team cells 2, 3, 5 and 6. Require 64 accepted and zero lines before giving cell 4. Complete 3–4–5 and 2–4–6 together. | Accept 80 cells for 1550. Combine both bonuses into one 100-point entry each for 6400. Nine entries per team give 144 unique transactions and 7950 points. Counts at 10, 20, 30, 40, 50, 60 and 100 are 55, 5, 5, 5, 5, 5 and 64. |

Inspect cumulative lines and IDs for underpayment or replay. Require zero official and daily deltas.

### Managed failure cases

Use a fresh isolated session per case. Record any simulated issuer responses.

1. Remove automation permission and require refusal before provisioning. Close A, start B and submit [managed commands](../06-unattended-testing/01-game-test-research.md#managed-commands) `lease web`, `run` and `stop --confirm` with A's ID. All must leave B and its accounts unchanged.
2. Delay issue with zero logins. Test 503 and final-seat mismatch separately. Reject the whole batch without 63 partial identities. Expect controller exit 2 and session closure. Replace and return a developer seat and replay a late prior result. Discard it and reissue only missing bots without changing authenticated seats.
3. Stop while some clients have arrived and others are in transit. Hold `STOPPING` until actual release. Compare connection totals. Disconnect revoked test clients even on late arrival without return loops. Preserve normal player and developer handling. Require one abort, three new worlds, `RELEASED` and `NONE`. Record expected abort separately from success.
4. During full-arrival countdown terminate only the isolated Paper process. Preserve database, reservations and Worker. Restart Core after lobby lease expiry. Restore revocation from persistent matching manifests and reservations. Disconnect invalid bots without waiting for return. Reconcile the original generation without duplicate points or temporary teams. Damaged or mismatched manifests cannot authorize forced disconnect. Start again.

## Connection races

Disconnect before Worker receives the roster, in transit and on the `PlayerDeathEvent` tick. Require vanilla respawn before the current safe destination. Never save or send corpse coordinates. Rejoin Core after spectating offline through finish. Clear managed markers, flight, invulnerability, invisibility and cards. Compare IDs and completed cells for duplicate credit.

Pause and resume Redis consumption. Compare control and blocking read timeouts, jittered backoff and log throttling. Require ordered redelivery, one release and next-generation admission.

## Failure matrix

Use disposable fixtures only. Reproduce precise timing with JUnit doubles. Repeat scheduling, persistence, proxy and world transitions on real isolated services.

| Injection | Required behavior | Test |
| --- | --- | --- |
| Cancel before first INSERT reply or fail manifest | Cancel and release immediately without waiting for preparation. | `RemoteWorldReleaseTest` |
| Transfer timeout, reconnect or missing players | Retry by team and apply short-start thresholds or abort after stall or total timeout. | `FormalTransferGateTest` |
| Duplicate `PREPARE`, late `ABORT` or failed admission constructor | Claim once, end rejection paths and preserve the current match. | `WorkerMatchRegistryTest`, `WorkerMatchJournalTest` |
| Repeats, changed fields under one ID, wrong Worker or reordering | Award once, persist in order and quarantine permanent conflicts. | `RemoteWorldInboxTest`, `RemoteWorldStoreTest` |
| Redis loss or outbox write failure | Persist before sending. Resume in order without skipping gaps. | `DurableEventOutboxTest` |
| Lost SQL reply or failed first journal write | Repair acknowledgment after replay. Settle only durable batches once. | `RemoteWorldStoreTest`, `ScoreJournalTest` |
| Unsafe region beside safe ground | Spend one search allowance per team and query one chunk per request. Requeue failed regions last. Keep both axes in `[-5000, 4999]`, 16 teams at least 1024 blocks apart in distinct 512-block cells. | `WorkerScatterPlanTest`, `WorkerTeamScatterServiceTest`, `SafeScatterServiceTest` |
| No safe region, rejected chunk or synchronous cache hit | Distinguish exhaustion from load errors. Avoid common spawn, recursion overflow and late starts. Limit concurrency to four. | `WorkerTeamScatterServiceTest`, `SafeScatterServiceTest` |
| Release scatter or teleport after timeout | Keep one terminal state and preserve new position, inventory and clock. | `BingoArrivalsTest`, `WorkerPreparationTest`, `WorkerArrivalsTest` |
| Rejoin during search over ten seconds | Hold until ready. Supply cards and teleport current connections only. Ignore old entity errors but abort on real current failure. | `WorkerPreparationTest`, `WorkerTeamScatterServiceTest` |
| Failed cleanup or return while connected | Back off and retry. Block reset and unrelated admission in that slot. Keep the other slot available. | `WorkerReleaseTest` |
| Worker crash | Replay outbox, abort old claim and reset under supervision. Prevent revival after restart. | `WorkerMatchJournalTest` |
| Core loss, delayed login or disabling Bingo on reload | Abort or reconcile. Return only after login readiness. Keep Redis until outstanding release even after switching to `LOCAL`. | `RemoteWorldReleaseTest`, `WorkerMatchRegistryTest` |
| Aborted handoff, mismatched receipts or late cleanup | Reject unauthorized takeover. Full predecessor release and successful handoff are mutually exclusive. | `WorkerMatchRegistryTest`, `RemoteWorldReleaseTest` |
| Orphan marker, copy, symlink, bad suffix, truncated or extra lines or both directories present | Expect exit 74 without child or path change. Genuine credentials support rename and recovery after interrupted rename once each. | `WorkerWorldSupervisorTest` |
| Partial UUID replacement, reuse change or unowned matching prefix | Keep unowned directories. Release only after three new worlds or mutual reuse approval. | `WorkerWorldRetirementTest`, `WorkerMatchJournalTest` |
| In-flight revocation, Core loss or damaged history | Safely remove revoked test identities. Without matching receipts use ordinary abort only. | `WorkerMatchSessionTest`, `RemoteWorldReleaseTest`, `RemoteWorldStoreTest` |
| Stale session ID, last lease mismatch, developer return or failed issue | Reject stale requests, prevent partial activation and replace missing seats only. | `TestSessionControlTest`, `TestWebLeasesTest` |
| Delay final cell message | Keep confirmed chat during settlement. Suppress stale hints after stop, abort, exit or replacement. | `WorkerResultDisplayTest` |

## Read-only inspection

Run only on the migrated isolated database. Compare with Worker claims and pending events.

```sql
SELECT version, name FROM cc_schema_migrations ORDER BY version DESC LIMIT 1;

SELECT state, workerReleased, COUNT(*) AS matches
FROM remote_bingo_matches
GROUP BY state, workerReleased;

SELECT LEFT(m.matchId, 8) AS matchPrefix, m.epoch, m.state,
       m.workerReleased, m.lastEventSeq, MAX(i.eventSeq) AS inboxEnd,
       COUNT(DISTINCT i.eventSeq) AS inboxCount,
       SUM(CASE WHEN i.eventType = 'RELEASED' THEN 1 ELSE 0 END) AS releases
FROM remote_bingo_matches m
LEFT JOIN remote_bingo_inbox i ON i.matchId = m.matchId AND i.epoch = m.epoch
GROUP BY m.matchId, m.epoch, m.state, m.workerReleased, m.lastEventSeq, m.updatedAt
ORDER BY m.updatedAt DESC LIMIT 10;

SELECT testRun, COUNT(*) AS entries, COUNT(DISTINCT transactionId) AS transactions,
       SUM(points) AS total
FROM player_points WHERE game = 'Bingo' AND valid = 1 GROUP BY testRun;

SELECT LEFT(matchId, 8) AS matchPrefix, COUNT(*) AS participants,
       SUM(won) AS winners, MAX(lineCount) AS maxLines, MAX(completedTasks) AS maxTasks
FROM daily_match_results WHERE game = 'Bingo' GROUP BY matchId;
```

- Normal sequences run from 1 through `lastEventSeq` with one `RELEASED`. Cancellation before `PREPARE` can release with zero events. After a crash only matching terminal receipts can bridge gaps. Distinguish crash recovery from normal counts.
- Use `XINFO GROUPS` on `<namespace>:world:events:<workerId>:<slotId>` and `<namespace>:world:commands:<workerId>:<slotId>`. For pending entries inspect `XPENDING`, longest idle, deliveries, consumer and dead letters. History can remain. Reject permanent per-match manifest keys.
- Sample `PTTL` for `<namespace>:world:lobby:<workerId>` across at least one four-second interval. Expect renewal while idle in `REMOTE`. Missing and permanent keys block return. After ten seconds inspect `Bingo returns pending`, login readiness, proxy target and actual Worker departures.
- Compare Core pending transactions, `slots/bingo/outbox/` and `slots/<slotId>/matches/*.claim`. Preserve `slots/bingo/matches/settled/*.receipt` for durable deduplication. Require actual release and next admission beyond process liveness, command delivery or rename.

### Supervisor and world replacement

On Linux use `WorkerWorldSupervisorTest` with real `WorkerWorldRetirement.prepare()` files and a temporary child for final flush, exit and restart. Test device and inode validation, SIGTERM forwarding, no movement before complete exit and no spontaneous restart after normal shutdown.

Wrap isolated Folia with [world-reset-loop.sh](../../scripts/world-reset-loop.sh). Finish two natural matches. Require actual departure, three new UUIDs, release and asynchronous retirement without JVM restart. Compare [other-slot continuity](06-lifecycle-regression.md#minehunt-and-slot-rotation).

Fail one dimension close in isolation. Preserve the generation directory. Block restart while either slot plays or anyone waits. Only when both idle and the server is empty, inspect `.cc-world-restart`, exit, cleanup, new process, both slots ready and outstanding reconciliation. Never write simulated markers to production.

## Release evidence

Before each staging or production restart require zero on both `list` commands and proxy `glist`, no active matches and no pending returns. Follow [upgrade and rollback](../01-getting-started/02-world-remote-architecture.md#upgrade-and-rollback).

Record startup counts, update directory handling, current logs, remote readiness, included and excluded cards, migration, lease renewals, consumer groups and latency. Limit live review to startup, configuration, queues and connectivity. Reconcile later natural play by original match. Record isolated results separately from production observations. Only a full run can establish 64-player capacity.
