# RiptideRush tutorial

Publish `riptiderush/_introduction` with `enabled` set in `map.yml` to give players 90 seconds of practice before the first tournament round. Missing, disabled or invalid maps fall back to chat. Logs identify the missing map or invalid fields. Practice rescues players without elimination or score loss. The selected competition map determines actual stages and difficulty.

## Setup

This system map has no Studio entry. Prepare a directory with the [agent workflow](03-map-editing.md#agent-workflow). For a directory named `lesson`, run this command on the console.

```text
cc admin map-install riptide _introduction lesson --publish
```

| Field | Value in `map.yml` |
| --- | --- |
| `enabled` | Set `true` for practice or `false` for chat. |
| `spawn` | Set the raft start for arena zero with `x`, `y` and `z`. Use an axial `yaw` and `pitch` 0. Leave 140 blocks ahead. |
| `bounds.min`, `bounds.max` | Set inclusive integer block corners for arena zero inside world height. Include the start. |

Bounds govern chunk loading and spectator movement. Core translates the start and bounds together into the tutorial zone. Leave room for the raft, structures and signs. The competition map still uses `spawns.introduction` as its waiting point.

## Practice route

Supply the sea and surroundings. The 7 × 9 oak deck sits two blocks above water and leaves air behind. Side signs keep openings clear. The two walls reuse the ice D06 and high-rise E06 catalog snapshots. Match generators supply the red and blue doors, gold stop entrance, iron gate and green finish.

| Approximate seconds | Action |
| --- | --- |
| 0 to 4 | Gather at camp for the launch countdown and goal. |
| 4 to 8.5 | Follow the moving deck within its edges. |
| 8.5 to 19.5 | Watch two walls appear and move through the openings. |
| 19.5 to 27.2 | Solve arithmetic with operands from 10 to 20. Take red left or blue right. |
| 27.2 to 54.7 | Stop for seven color rounds, then wait two seconds. |
| 54.7 to 62.7 | Sail to the next stop. |
| 62.7 to 73.7 | Dodge charging mobs for nine seconds, then wait two seconds. |
| 73.7 to 75.8 | Resume travel with speed and gate hints. |
| 75.8 to 82.5 | Follow lights and notes through the moving gate without stopping. |
| 82.5 to 90 | Wait at the rescue harbor for match preparation. |

Over 140 blocks, speed rises from 2.2 blocks per second to 2.7, 3.2, 3.7, 4.2, 4.7 and 5.2 at 12%, 26%, 40%, 55%, 68% and 80%. Unused shields break at 30% without interrupting puzzle titles. Speed I starts at 80%. Chat and moving signs explain each fixed example. Colors and dodges use the [competition settings](06-riptide-stage-mechanics.md) for their segment.

Fall detection continues through stops and departure waits. Jumping during colors is valid. A confirmed fall takes 20 ticks. The first mistake consumes an available shield. Further rescues avoid walls and favor the target color. Wrong answers follow normal recovery to prevent duplicate submissions. Crossing the finish or staying aboard until docking ends fall detection.

## Entry and cleanup

Once the destination loads, teleport online entrants before applying Adventure mode and practice state. This prevents lobby WorldGuard exit rules from overriding the mode. On reconnect, finish native respawn first, return to the moving raft and restore the current color item and late speed effect without renewing the shield. Spectators trigger neither stages nor rescues. [Match eliminations](01-games.md#riptiderush) apply after practice.

On finish, skip or abort, cancel timers, restore hidden stages and gates, remove mobs, temporary text and speed effects, reset the raft and release the lease.

| Component | Responsibility |
| --- | --- |
| `ArenaSlot` | Timing, reconnection, respawn and cancellation |
| `RiptideIntroductionSession` | Chunk loading and tickets |
| `RiptideIntroductionLesson` | Stages, sign placement and timing |
| `RiptideIntroductionRun` | Shared generators, raft and stage engines, connection and eligibility each tick |

Unit tests cover timing, seven color rounds, the two-second pause, speed, puzzle distance, bounds and messages. On Paper, test entry, restoration, a full trip and cleanup after early cancellation.
