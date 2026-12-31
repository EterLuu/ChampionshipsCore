# Measure Bingo capacity

A full match uses 16 teams of four real connections. First run the isolated [Bingo regression](07-bingo-regression.md) and make sure that judging, scores and world return leave no claims behind. Then measure a small baseline, repeated full matches and concurrent slot replacement. See [remote architecture](../01-getting-started/02-world-remote-architecture.md) and [Worker setup](../../world/world-worker/README.md).

## Prepare repeatable runs

Use disposable worlds with a stop and cleanup plan. Record Core, Worker and proxy commits, Java and Folia builds, plugins, redacted configuration, CPU quota, heap, GC, disk, bandwidth, borders and generation coverage. Start each run from the same clean warm state. Vary one parameter group at a time.

Pregenerate all three dimensions before official play and repeat for each new generation. Cover the playable area, view margin and dimension landing points. The default Worker border is 16000×16000 blocks. Use actual bounds. Never pregenerate a live match world.

| Tool | Measures | Limits |
| --- | --- | --- |
| [World LoadTest](../../world/world-loadtest/README.md) | Logical loading windows, fast movement, AI density, regional hotspots and cleanup | Cannot demonstrate packet costs, inventory scans, transfers or scoring |
| `harness/protocol-client` or real players | Tracking, tasks, UI, proxy, Redis, database, settlement and replacement | Ordinary match density cannot establish extreme entity limits |

LoadTest starts with eight anchors, 8, 32 and 64 loaders and world entity targets of 4000, 8000 and 16000. Use these for exploration only. Watch for rejected scheduling and late callbacks during movement, reconnect and departure under the [thread rules](../04-development/10-bingo-development.md#sessions-and-entity-threads).

## Tune and measure

| Area | Measurements and action |
| --- | --- |
| Folia | Capture region count, active-region TPS and MSPT, loaded chunks, CPU, AI, items and projectiles per region. Exercise teammate teleports, gathering and dispersal. Watch for region merges. |
| Distance | Compare `view-distance` and `simulation-distance` while preserving play and elytra flight. A square window drops from 441 chunks at 10 to 289 at 8, about 34.5%. Measure actual overlap, rules and tickets. |
| Chunk I/O | Capture load and generation rates, P95, P99, failures, pending and expired requests and tickets. For rising backlog inspect disk and generation coverage before increasing threads. Test safe scatter and out-of-bounds generation. |
| CPU and JVM | Record quota usage, GC pauses, heap, direct memory, disk latency and throughput over the network. Budget tick, chunk, I/O, network and GC threads together. Add tick threads only for concurrent saturated regions. |
| Worker | Measure merged scans per player per tick, completed-task skips, combined UI updates, heartbeats, outbox, event and completion sequences. |
| Redis and database | Record consumer pending, reclaim, dead letters, replay time, transaction latency and duplicate score rejection. |

LoadTest appends `results.jsonl` under plugin data and logs `CHUNK_STRESS`. Retain configuration, results and profiler reports. Compare repeats only within the same code and scenario.

## Repeat and recover

Sample before start, at full arrival, at peak, after lobby return and after old-world release. Compare stable post-return values across rounds.

- Worker must release old world UUIDs, chunks, entities and tickets. If retirement stalls, inspect outstanding tickets and teleports alongside heap and regional timing.
- In each Node team process track RSS, external buffers and `WorkerChunkPool` references and entries. Inspect `detachChunkBytes`, column release on dimension changes and removal of unreferenced cache on return.
- Track Core and Redis backlog, lag, retries, recovery and handback. Separate control timeouts from blocking read timeouts. Reject log floods and duplicate credit after transient delays.
- Inspect protocol movement corrections, vehicle resets, votes and staggered exits. Permit only one click per vote window revision.

Add [MineHunt rotation](06-lifecycle-regression.md#minehunt-and-slot-rotation) after the single-slot baseline. Alternate slot endings on one Worker. Track players, chunks, entities, generation and peak disk I/O per world UUID. Replacing one slot must leave the other clock and logins responsive.

## Full-match criteria

Freeze thresholds for the deployment hardware and event. Use the following baseline.

1. Run all 64 through preparation, full play, settlement and recycling. Count outside spectators separately. Without map overrides `games.Bingo.rules.default-timer` defaults to 15 minutes. Daily play varies with difficulty and encounters.
2. Target 20 TPS in occupied regions. Investigate sustained windows below 18. Within generated areas require P95 below one second and P99 below three without sustained backlog. Reject watchdog warnings, ownership errors and chunk failures.
3. Test batched `FormalTransferGate` and late official arrivals. Missing required daily or test players must time out and release cleanly.
4. Exercise cards, menus, scatter, teammates, progress, death, dimensions, [spectators and Tab](../04-development/03-spectator-visibility-contract.md). Require zero `moved too quickly` and vehicle resets.
5. Require contiguous completion numbers, identical result hashes and no duplicate points on redelivery. Inject Redis, Worker, Core, database and proxy faults and require planned recovery or abort.
6. Return everyone to Core. Release temporary tasks, entities and tickets. Replace the slot in process. Retire the three drained dimensions asynchronously. Immediately start another match without stale ownership, callbacks or dirty worlds.

Remove the LoadTest JAR before freezing the release and configuration. For background see the [Folia FAQ](https://docs.papermc.io/folia/faq/), [regions](https://docs.papermc.io/folia/reference/overview/), [global configuration](https://docs.papermc.io/paper/reference/global-configuration/), [world configuration](https://docs.papermc.io/paper/reference/world-configuration/) and [profiling](https://docs.papermc.io/paper/profiling/).
