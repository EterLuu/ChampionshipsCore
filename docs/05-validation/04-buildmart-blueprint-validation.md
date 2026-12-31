# Test BuildMart blueprints

BuildMart reads `games/buildmart/blueprints/*.yml` and derives `state/cache/buildmart-blueprints/*.ccbp`. Compare names, stars, relative positions and block states throughout editing, publication and play. Keep published assets read-only. See [editor steps](../02-games/03-map-editing.md#buildmart-blueprints) and [cache design](../04-development/05-world-templates-and-virtualization.md#template-normalization-and-blueprint-cache).

## Load and audit

1. Remove the test cache and require a rebuild from YAML. Make YAML newer and expect replacement. Corrupt the cache and require the same fallback. With cache alone, load valid data and report damage explicitly.
2. Reject empty patterns, duplicate coordinates, invalid BlockData and targets outside 7×7×7. Require filename and entry position. Never silently drop invalid rows.
3. Remove only decorative terrain. Preserve hulls, foundations, dance floors and plant substrates. Regrade after changing blocks, layout or difficulty and compare required materials.
4. Save the material area to refresh missing or stale `assets/material-manifest.yml`. Follow the [Python audit requirements](../../scripts/README.md#buildmart-review). Set `BLUEPRINTS` to the blueprint file or directory and `MAP_DIR` to the map directory.

```bash
python3 scripts/buildmart_blueprint_audit.py "$BLUEPRINTS" \
  --manifest "$MAP_DIR/assets/material-manifest.yml" --area-config "$MAP_DIR/map.yml" \
  --markdown /tmp/buildmart-audit.md --csv /tmp/buildmart-audit.csv
```

The audit covers theoretical processing paths. Test real recipes and manual Survival placement on isolated Paper. For external migrations review a separate inventory, preserve metadata and publication and keep temporary reports and scripts in `/tmp`.

## Completion rules

Place the origin one block above the minimum floor corner of each display and build area. Full and partial credit use `BuildMartBlueprint.blockMatches` for targets only. Extra blocks elsewhere have no effect.

| Type | Match rule |
| --- | --- |
| Ordinary blocks and doors | Exact material and BlockData. Distinguish grass from dirt and nylium from netherrack. |
| `Fence` | Ignore automatic connections. Match material and waterlogging. |
| Trapdoors | Match open, waterlogged and powered state. Closed doors require matching half but ignore facing. Open doors require facing but ignore half. |
| Fence gates | Match facing axis, open, in-wall and powered states. |
| Growth | Ignore age only. |
| Leaves | Ignore calculated distance. Match species, persistence and waterlogging. |
| Copper | Ignore wax with identical shape, oxidation and other state. Saving removes wax and normalizes selected parts. Live judging still distinguishes oxidation. |

## Protection and occlusion

- Test paste position and orientation in ordinary and golden zones. Compare submission messages and partial scores for missing blocks, wrong materials and wrong states. Keep full and partial rules identical.
- Protect the whole display cube and floor against either hand, buckets, physics, growth, fire and explosions. Block water, lava and piston push or pull across build and material borders in both directions. Test every occupied cell of doors and beds.
- Require main-hand golden confirmation. Isolate teams and slots and clear confirmations on rotation or departure. At zero, retain the last order for partial credit. Reject spectator collection, placement and submission and stale supplies after settlement, reset or disposal.

At editor submission inspect the six adjacent 1×1 faces. A full opaque contact on all six sides warns but permits saving. Invalid data or unreachable materials block saving. Glass leaves a face open. Evaluate actual slab halves, stair corners and trapdoor orientation and state. A distant face or projection cannot seal the near boundary.

Read actual floor BlockData in each build area. Distinguish self-enclosure from floor-dependent enclosure. Walk around the model to judge other sightlines. Test transparent and opaque floors, upper slab gaps, stair corners and both trapdoor faces. Record build, blueprint, relative target, six neighbor states, floor dependency and reason.

## Publish and recover

1. Change a distinctive block in a separate sandbox and save only the draft. Start from the published revision and require the original model.
2. Publish and remount. Inspect orientation, materials and completion against the new revision. Roll back and require the old revision from disk. Test support, neighboring updates, redstone and scheduled ticks in ordinary, golden and shared areas.
3. Disconnect at base, construction and gathering areas. Recover ownership, tools, map and lobby flight limits. Complete vanilla respawn before death recovery. Release tools and timers on return.

Run from the repository root.

```bash
mvn -B -ntp -pl core/core-plugin -am test
```
