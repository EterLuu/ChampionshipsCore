# Measure Riptide editor performance

The sidebar checks draft completeness during editing. Only explicit validation and publication run the full course search. Use two independent drafts, one published revision and one fixed large stage pool in an isolated Paper [editing sandbox](../04-development/05-world-templates-and-virtualization.md#editing-and-publication).

| Entry | Scope |
| --- | --- |
| `PrepareFlowDefinition.validateForDisplay` | Required fields, geometry, materials, speed, seed, structure sizes and basic pool capacity |
| [Studio validation](../02-games/03-map-editing.md#inspect-validate-and-publish), revalidation or `/cc map publish` | Stage quotas, uniqueness, difficulty curve, action timing and overall limit |

Zero missing fields cannot establish feasibility. Measure sidebar refresh, explicit search and particle preview every 15 ticks separately.

## Exercise cache isolation

1. Refresh one draft repeatedly. Record refresh count, planner calls and main-thread time. Periodic refresh must never run the full search.
2. Change weights and wall openings. Reparse replaced lists and atomically publish only valid immutable snapshots. Invalid changes retain the last valid snapshot. Test returned lists and nested structures against external mutation.
3. Compare both drafts. Require immediate local changes without shared static caches or stale input. Reuse forward and mirrored HITW passage metadata only for built-ins. Recompute custom and changed walls from exact block snapshots.
4. Reject infeasible maps during full validation and publication. After publish, reload, reopen and rollback, inspect revision, planner state and first-frame time. Preserve old published data and invalidate old geometry. Repeat with the same seed for deterministic plans.
5. Enter and leave repeatedly. Inspect ticks, GC, sidebar state and cleanup of particles and delayed callbacks. Keep Bukkit calls off asynchronous threads.

Record pool size, seed, server build and repeated timing distributions. Native MSPT includes formatting, rendering and packets. Offline algorithm timings and a single local sample cannot establish live performance.

```bash
mvn -B -ntp -pl core/core-plugin -am test
```
