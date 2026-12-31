# RiptideRush course design

Before each round, `RiptideCoursePlanner` builds a course from the published `course.pool`. Edit points and stages in a [Map Studio](03-map-editing.md) sandbox. Run `/cc map edit riptide <map>`, sneak and press F, then open the stage editor under spatial tools. Each entry stores an ID, name, type, variant, enabled state, weight and difficulty.

## Layout

Set quotas for passage (14 by default), puzzles (5), stops (8) and rhythm gates (5). `course.stopped-allocation` weights the split between colors, dodges and sideways walls.

Set `start-point` in `map.yml` to the original raft location (`x`, `y`, `z`). Use `pitch` 0. Set `yaw` to 0 for +Z, 90 for −X, ±180 for −Z or −90 for +X. The finish lies one course length ahead.

Set both `course.layout.minimum-length` and `course.layout.maximum-length` to integers from 16 through 4096, with minimum no greater than maximum. Equal values fix the length. Bounds and chunk loading use the maximum. Leave clearance for the bow, stern, cleanup buffer, side obstacles and overhead space.

The planner tries up to seven lengths in ascending order, including both endpoints. It accepts the first plan that fits the quotas, speed curve, difficulty, footprints, stopping decks, unique structures and reaction times. Even a fixed course must meet these `course.layout` limits.

| Field | Limit |
| --- | --- |
| `transition-seconds` | Minimum travel time between independent stages |
| `clearance-blocks` | Minimum gap between occupied edges |
| `time-reserve-seconds` | Time to leave unused within the match limit. Estimates include stops. |

If planning fails, inspect the attempted range and time budget. The preview reports length, stages, expanded challenges, shortest transition and estimated duration. To reproduce a course, use the same seed, configuration, building snapshots and `RiptideCoursePlanner.VERSION`.

### Finish snapshots

For variable lengths, supply both snapshots under `course.finish-platform`. Fixed courses can omit both and keep the existing platform. Use Base64-encoded Sponge schematics with local +Z forward and +X across.

- `building` uses the finish deck as its origin. Include the full structure beyond the bow.
- `background` uses the starting deck. Capture water, air and scenery without the platform across every possible finish position.

Generation, previews and trials restore the reserved area before placing the course and platform. Test the longest course first, then the shortest. Inspect joins, containers, signs, block orientation and cleanup at the previous finish. After play, the arena returns to the published state.

Build, save, copy, disable or delete walls in Studio. Blank walls stay disabled until saved. Identical snapshots share a single use per round. Studio validates edited walls by their saved shape. Finish or cancel construction before returning to the inspector, then validate and publish again.

## Raft and elimination

The first event round normally includes a [90-second tutorial](08-riptide-introduction.md). The raft accelerates from 2.2 to 5.2 blocks per second at 12%, 26%, 40%, 55%, 68% and 80% of the course. Each player starts with one shield. Unused shields break at 30%.

Up to four teammates take the four deck positions in UUID order. Two rows and two columns sit two blocks from center on each axis, closer on smaller rafts. Teams share these positions. During preparation, respawns and reconnects restore the assigned spot with zero velocity and fall distance.

Tutorial entry, match placement and preparation reconnects apply particle-free invisibility and locked team boots. Teammates see only boots. Collision and translucent teammates are off. [Silent view](../04-development/03-spectator-visibility-contract.md#silent-view) hides teammates' held color blocks and suppresses other players' footsteps, landing and splash sounds. Personal footsteps and game cues remain. Spectating restores normal sight and sound.

Core tests support and bounds each tick. Feet more than 0.5 blocks below deck, unsupported movement beyond the horizontal margin or a fall into liquid starts a counter. Elimination takes 20 consecutive ticks. Safety or shield rescue resets the counter. Near the finish, crossing the entrance or standing on deck at docking ends fall detection and allows free movement.

Each of three event rounds admits online entrants and scores independently. Death, disconnect or missed entry means spectating until the next round. Movement, colors, puzzles, gates and falls all recheck eligibility. Spectators see everyone. Players eliminated together earn nothing from each other. Survivors earn 4 per elimination. Survivors at the end, or the last group out, tie for first. The top three places pay 100, 70 and 30. Ties skip places.

## Stages

Each batch saves and hides its structures. A stage appears in full when the bow comes within 10 blocks. Walls appear individually, without placeholders. On completion or cancellation, Core restores hidden blocks. Each revealed stage cleans up its own blocks without changing the saved snapshot.

| Stage | Behavior |
| --- | --- |
| Passage | Move through openings. Use difficulty 1 before 20%, 2 through 40%, then 2 or 3. Set weight, difficulty and availability in the wall pool. |
| Sideways | Stop and cross sweeping walls from the same pool. Use difficulty 1 or 2 from 40% to 60%, then 2 or 3. Chains account for direction, mirroring, distance and reaction time. Walls without known openings appear alone. See the [wall catalog](07-riptide-hitw-catalog.md). |
| Puzzle | Set count, type and number range. Read the clue above the question. Choose left red or right blue. Observation tasks ask for color counts, positions, extremes, parity or a unique item. Late puzzles can use three separately scored sideways walls with red left and center and light blue right. |
| Colors | At each countdown, stand on the target material. Jumping is allowed. Hints change each round. The countdown and name use the average RGB of the vanilla top texture across matches, lessons and trials. If lighting, shaders or packs differ, compare the name and held item. |
| Dodge | Stop for 9 seconds including 1 second of preparation. Dodge random charging mobs from one direction per stage. Five progression bands set speed, interval and cap. Skip spawns at capacity and remove fallen or off-raft mobs immediately. Undead resist daylight burning. Horizontal collision width is 0.6 blocks. Trials use the same [schedule](../../core/core-games/src/main/java/ink/ziip/championshipscore/games/riptiderush/mechanics/RiptideDodgeSchedule.java). |
| Rhythm | Follow red and green lamps and notes through moving iron gates. The raft keeps moving. Gates handle bodies caught at closing and restore blocks after the stern passes or on cancellation. Custom construction is unavailable. |

Reserve at least four seconds of travel for puzzle previews, excluding stops. Show the preview only after the previous stage and while moving. `math.preview-blocks` and a four-second cap limit display. After a full color stage, sideways group or late sideways puzzle, wait 40 ticks (2 seconds) before departure. Time and fall detection continue.

## Four-beat gates

Each beat lasts at least 16 ticks (0.8 seconds) and can stretch at low speed. Openings allow standing passage. Mirroring swaps left and right. Each default variant has weight 10, difficulty 1 and a limit of 64. Extra entries leave the overall rhythm quota unchanged.

| Variant | Openings over four beats |
| --- | --- |
| `TWIN_ORBIT` | Outer singles → inner singles → center 1 → inner singles |
| `CENTER_RELEASE` | Center 3 → center-right 5 → all → center-left 5 |
| `EDGE_RELAY` | Left edge 2 → left center 2 → right center 2 → right edge 2 |
| `THREE_LANES` | Left edge 2 → center 1 → right edge 2 → center 3 |
| `SPLIT_HOLD` | Both edges for two beats → center 3 → all |
| `TRAVEL_PAUSE` | Left 3 → center 3 → closed → right 3 |
| `NARROW_WIDE` | Inner left 1 → left 3 → inner right 1 → right 3 |
| `CHECKER_PULSE` | Even columns → odd columns → center 3 → all |
| `SIDE_LOCK` | Left 3 → closed → right 3 → center 3 |
| `CENTER_ECHO` | Center 3 → left edge 2 → center 3 → right edge 2 |
| `LIGHTHOUSE_BEAM` | Left 3 → left center 2 → right center 2 → right 3 |
| `TIDE_FAN` | Center 1 → center 3 → center 5 → outer singles |
| `LOCK_CHAMBER` | Left half → left half → all → inner right 2 |
| `PILOT_LIGHTS` | Two lights travel right for three beats, then the gap opens |
| `FERRY_CROSSING` | Left edge 2 → center 5 → right edge 2 → center 1 |
| `REEF_CHANNEL` | Block inner left 1 → block inner right 1 → block center → all open |
| `BUOY_TRIANGLE` | Three spaced markers → left half → outer singles → right half |
| `FLOOD_TIDE` | Left center 2 → left 5 → all → right 5 |
| `HARBOR_BELL` | Center 5 for two beats → both edges 2 → center 1 |
| `RIVER_BRAID` | Two channels converge, then split toward the banks |

## Test and build

Try each enabled variant in Studio. On Paper, run the full course with a fixed seed. Test reveal distance, mirrors, chained movements, side progression, shield rescue and cleanup. For dodges, cover all four directions, five speed bands, hitbox height, undead daylight behavior and skipped spawns at capacity. Use real clients to assess latency, inertia, jumping and sneaking.

RiptideRush runs on Core only. Build from the repository root with `mvn -B -ntp -pl core/core-plugin -am package`.
