# Championships World LoadTest

LoadTest moves simulated players through a Folia world to measure chunk generation, disk activity, and tick scheduling. It can concentrate teammates in a few regions, spread them out to explore, and keep thousands of AI mobs active.

Use only a backed-up, disposable Folia test server. Never install this plugin in production or target active or rotating match dimensions. A run can spawn tens of thousands of entities. Stopping removes managed entities and chunk tickets, but generated terrain remains on disk.

## Run a test

Use Java, Maven, and a Folia build compatible with the project API. Load one isolated world named `stress` or set `world` to its name. From the repository root, build the plugin.

```bash
mvn -pl world/world-loadtest -am clean package
```

Copy the plugin JAR from `world/world-loadtest/target/` to the test server's `plugins/` directory and restart. Manual control requires `championships.loadtest.admin`.

```text
/chunkstress start
/chunkstress status
/chunkstress stop
```

Start at low load. Confirm the world, free-space cutoff, and stop cleanup before you increase load. For one unattended run, change `auto-start` from its default `false` to `true`. On enable, the plugin saves `false` before it waits `start-delay-seconds` (default 20). After the test, export the logs, stop the server, and remove the JAR.

## Load model

The default stages use `mixed` mode at 32 blocks per second. Half the simulated players fly into new terrain. The rest dwell or move slowly in areas where mobs spawn. The plugin cycles through 70 monsters and 10 animals with AI enabled until the entire world reaches the stage target. Separate budgets limit loading, spawning, and cleanup.

| Simulated players | Seconds | Target entities |
| ---: | ---: | ---: |
| 8 | 120 | 4,000 |
| 32 | 120 | 8,000 |
| 64 | 180 | 16,000 |

For a steady 10,000-entity run, extend the stage duration and preserve the TPS, failure, disk, and queue limits. Stress targets do not predict production capacity.

## Configuration

See [config.yml](src/main/resources/config.yml). Each stage list needs one value per `stage-walkers` entry. Invalid lengths or out-of-range values disable the plugin.

| Key | Meaning |
| --- | --- |
| `view-distance` | 2 to 16 chunks, default 10. Keep `entity-maximum-spawn-distance-blocks` within `view-distance * 16`. |
| `movement-period-ticks` | Move and update the chunk window every 1 to 100 ticks, default 10. |
| `team-anchor-radius-blocks` | Default radius of 1,536 blocks around the center with eight anchors. Use 16 anchors for 16 teams. |
| `stationary-player-separation-blocks` | Default spacing of 384 blocks within a group. |
| `layout-switch-interval-seconds` | Alternate clustered and dispersed layouts. Zero disables switching. |
| `stage-walkers`, `stage-duration-seconds` | Supply nondecreasing counts from 1 to 64 and a duration per stage. |
| `stage-modes` | Choose `flight`, `dwell`, or `mixed`. Mixed mode needs an even count. |
| `stage-speed-blocks-per-second` | At most 100. Flight and mixed modes require a positive speed. |
| `stage-target-world-entities` | Total world population from 0 to 50,000. |
| `max-concurrent-loads`, `max-submissions-per-tick` | Bound concurrent requests and submissions per tick. |
| `entity-spawns-per-tick` | Limit new entities per tick. |
| `limits.*` | Stop on total loads, pending requests, failures, low free space, or low scheduler TPS after the grace samples. |

## Interpret results

The console prints `CHUNK_STRESS STATUS` every `status-interval-seconds` and `CHUNK_STRESS STOP` at the end. The plugin appends to `results.jsonl` in its data directory. Compare successful, failed, and pending loads, total and managed entities, latency percentiles, scheduler TPS, and free space. Capture TPS, MSPT, chunks, and entity counts per region to find hotspots that global averages hide.

Report the three types of evidence separately.

1. Use simulated movement to isolate chunk latency, disk I/O, and region load on the same hardware and map.
2. Run [both slots](../../docs/05-validation/06-lifecycle-regression.md#minehunt-and-slot-rotation) with a full Bingo match and daily MineHunt. Rotate one slot. Track warmup queues, write peaks, old chunk tickets, and memory across rounds.
3. Use the [protocol client](../../harness/protocol-client/README.md) for 16 teams of four real connections. Only this test covers proxy routing, authentication, arrival, cards, reconnects, scoring, release, and packet budgets.

See [Bingo capacity](../../docs/05-validation/03-bingo-performance-validation.md) and [test layers](../../docs/04-development/02-testing.md#test-layers). In the source, `loadtest` contains `WorldLoadTestPlugin` and `StressSettings`. `loadtest.layout` controls windows, anchors, and spawns. `loadtest.metrics` records latency histograms.
