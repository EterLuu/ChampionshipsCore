# RiptideRush HITW wall catalog

New maps copy `riptiderush/map.yml` and `riptiderush/hitw-walls.json` into an independent `course.pool` snapshot. If a wall, opening or difficulty looks wrong, identify which copy you see.

| Context | Source and action |
| --- | --- |
| New map | Edit the bundled [catalog](../../core/core-games/src/main/resources/riptiderush/hitw-walls.json), run catalog tests and inspect a fresh draft. |
| Editor | Test the current draft's openings and clearance in Map Studio. |
| Match | The round uses the published revision and frozen course plan. Publish a new revision and start another match. Never edit a published directory. |

## Sources and updates

Of 379 walls, 354 adapt designs from [MCC Island Wiki, Hole in the Wall](https://mccisland.wiki/Hole_in_the_Wall) across 13 submaps with their E/D/X labels. ChampionshipsCore adds 25 original walls. Built-in snapshots store full BlockData and passage metadata for a 15 × 5 wall. Studio validates custom walls against their editor dimensions.

Catalog changes leave existing maps intact. To add original walls, append only missing IDs. Preserve weights, enabled states, structures, quotas and layout. Copy `course.hitw-catalog-version` from the bundled map. This marker is independent of the configuration schema and map revision.

## Passage area

The outer frame, usable deck and entity collision space differ. Measure openings within seven blocks across the deck and three above foot level. Require 0.6 blocks of width. A flat or half-step entrance allows 1.5 blocks of sneaking clearance. A full-block sill needs 1.8 blocks of headroom. Exclude unreachable windows and narrow slits. Count overlapping space once. For thick walls, use the smallest area among nonempty layers.

| Usable area in square blocks | Default difficulty |
| --- | --- |
| At least 6 | 1, easy |
| At least 3 but below 6 | 2, medium |
| Below 3 | 3, hard |

Play uses the saved `difficulty` from 1 to 3. After editing blocks, reassess the difficulty manually and playtest. Only exact catalog snapshots use stored openings for chains. The planner tests distance and reaction time between walls. Custom and modified walls appear alone.

## Original walls

Forward and sideways challenges share the PASS pool. Each building appears at most once per game. All openings fit the seven-block deck and support mirroring.

| ID | Difficulty | Area (blocks²) | Route |
| --- | --- | ---: | --- |
| `riptide_tidal_arch` | 1 | 9 | Walk through the three-high center. |
| `riptide_twin_harbor` | 1 | 10 | Walk through either side at different heights. |
| `riptide_offset_steps` | 1 | 6 | Use the half step and one-block jump. |
| `riptide_split_levels` | 1 | 6 | Walk or jump through a two-block opening. |
| `riptide_low_bridge` | 2 | 4.5 | Sneak through the center. |
| `riptide_harbor_notch` | 2 | 3.0 | Step up half a block and sneak. |
| `riptide_jump_fork` | 2 | 4 | Jump through either single opening. |
| `riptide_duck_or_jump` | 2 | 3.5 | Sneak or jump. |
| `riptide_needle_step` | 3 | 1.5 | Sneak on the half step. |
| `riptide_low_keyhole` | 3 | 1.5 | Sneak off center. |
| `riptide_delta_locks` | 1 | 7 | Walk left or center, or jump right. |
| `riptide_quay_steps` | 1 | 9 | Walk left or take the half step to the right. |
| `riptide_sail_loft` | 1 | 11 | Jump left or walk through the middle three. |
| `riptide_mangrove_roots` | 1 | 8 | Sneak at the sides or take an inner half step. |
| `riptide_fish_market` | 1 | 7 | Walk through two left doors or sneak through two right doors. |
| `riptide_weir_bridge` | 2 | 5.5 | Jump through two left blocks or sneak through one right block. |
| `riptide_signal_box` | 2 | 4.5 | Step up and sneak far left or walk through the high middle door. |
| `riptide_ballast_hold` | 2 | 5 | Sneak, walk or step up and sneak through adjacent holes. |
| `riptide_oyster_beds` | 2 | 4 | Stand on either half-block sill. |
| `riptide_sluice_wheel` | 2 | 3.5 | Sneak in the center or jump one space to its right. |
| `riptide_gangway_lip` | 3 | 2 | Take the inner left half step with two blocks of headroom. |
| `riptide_capstan_eye` | 3 | 2 | Jump a full sill through one opening on the far right. |
| `riptide_cabin_hatch` | 3 | 1.5 | Take the center half step and sneak. |
| `riptide_lee_scupper` | 3 | 1.5 | Hug the left side through the low drain. |
| `riptide_lookout_slit` | 3 | 2.5 | Step up half a block through the narrow inner right window. |

## Regression tests

After a resource change, run `mvn -B -ntp -pl core/core-plugin -am test` from the repository root. Parsing and area tests cover static data. On Paper, try slabs, stairs, crouch openings, sills, mirrors and chained movements separately, then run the whole course.
