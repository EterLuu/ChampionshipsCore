# Deploy plugins and upgrade worlds

For a new server, follow [Quick start](../../README.md#quick-start). Use [`map-install`](../02-games/03-map-editing.md#agent-workflow) with `--publish` for each map. Confirm each publication before you inspect the event pool. Plugin updates do not install maps.

| Change | Action |
| --- | --- |
| Documentation or static checks | Skip packaging and restarts. |
| Configuration | Reload unless the [reference](01-configuration-reference.md) requires a restart. |
| Map | Install from the console or publish a revision in Studio. No restart is necessary. |
| Plugin | Follow the [rolling upgrade](#rolling-upgrade) for affected servers. |
| Paper with a new world format | Update the server first, then [convert the maps](#upgrade-paper-worlds). |

## Map storage

Core stores the 21 fixed-map games under `plugins/ChampionshipsCore/` on Paper. Each game has a template directory. Each registered map has its own subdirectory.

```text
templates/<game-slug>/<map>/
  manifest.yml
  revisions/
    rev_<N>/
      revision.yml
      map.yml
      world/
      assets/
  draft/
    draft-meta.yml
    map.yml
    world/
    assets/
```

Core reads `manifest.yml` at match start. The selected revision supplies configuration, terrain, and assets together. Each published directory is immutable. Its `revision.yml` describes the publication. Core stages and validates new content before it switches the pointer. If activation fails, it restores the old pointer.

Use [Studio](../02-games/03-map-editing.md) to edit a draft. A new draft can contain only configuration. A match cannot load it. `draft-meta.yml` stores the save time and base revision, or zero for an unpublished map. Back up the whole directory, including the draft. Bingo and MineHunt use [generated worlds](../../world/world-worker/README.md#world-reset) instead.

## Read the manifest

The YAML header `dont-edit-this.version` controls how the plugin reads the file. Leave upgrades to the plugin. In the manifest, `current-revision` selects published content and `previous-revision` selects the rollback target. Zero means that no previous revision exists. A new publication can still contain old chunks.

Core measures the `world` fields. Do not fill them in by hand.

| Field | What it records |
| --- | --- |
| `format-version` | Directory layout |
| `min-data-version` | Oldest chunk format. Older chunks need conversion. |
| `max-data-version` | Newest chunk format. If it exceeds the server format, use newer Paper. |
| `server-data-version` | Server format at publication. Individual chunks can differ. |
| `paper-world-version` | Paper world configuration format, or zero if unavailable |

Core can hard-link unchanged files into match worlds when it knows the server format, the layout is current, and neither the oldest chunk nor any known Paper world configuration predates the server. Otherwise it warns and copies the entire world. Copies take more time and disk space, but prevent automatic conversion from changing a published map through a shared file. Schedule conversion when this warning appears.

<a id="升级-paper-世界"></a>
## Upgrade Paper worlds

Back up configuration and `templates/` under `plugins/ChampionshipsCore/`. On a separate server, test startup with Paper and its dependencies. Make sure that permissions and free space allow conversion. Pause admission and wait for matches, edits, saves, and world loads to finish. Publish drafts you want to keep and explicitly discard the others. Include published tutorial maps.

An administrator or the console can run these commands. Put `--dry-run` last.

```text
/cc map upgrade-world --all --dry-run
/cc map upgrade-world <game> <map> --dry-run
/cc map upgrade-world <game> <map>
/cc map upgrade-world --all
```

1. Run the all-map dry run. Skip `UP_TO_DATE` maps. Review the chunk range for each `NEEDS_UPGRADE` map. The command cannot downgrade a newer world.
2. Preview and convert one unused map with no pending draft.
3. Inspect terrain, spawn position and facing, checkpoints, tutorial areas, and the BuildMart material list.
4. Run `/cc map upgrade-world --all`. Core handles maps in sequence. A failed conversion leaves the original revision active and does not stop other maps.
5. Repeat the all-map dry run. Make sure that every map reports `UP_TO_DATE`.

Core copies each map to a temporary world. Paper converts up to four existing chunks at once without generating terrain. After saving, Core compares chunks, entities, and points of interest. It removes additions and fails if original data is missing. Before publication, it measures the format again and makes sure that the source did not change.

To restore the original map, pause admission and wait for matches to finish. Follow the [rollback procedure](../02-games/03-map-editing.md#import-rollback-and-rename). Core can resume full copies for older chunks.

<a id="三服滚动升级"></a>
## Rolling upgrade

Paths below start at each server's working directory. Identify each directory, instance, Worker ID, and proxy server name separately.

1. Pause admissions, daily queues, automated tests, and automatic competition bot reconnects.
2. Drain matches, schedule reservations, and map edits. Finish score writes and remote releases on the running system. Resolve Worker outbox entries, live `.claim` files, Redis backlog, and dead letters.
3. Compare [build output](../../README.md#build-and-deploy) with installed filenames in `plugins/`. Require exact matches, including case. Review configuration, data mounts, and database permissions.
4. Before every restart, run `list` on Paper and Folia and `glist` on BungeeCord. All three must report zero players. If any response is missing, inconsistent, or nonzero, stop. A running process tells you nothing about the player count.

Use the order below. Skip an unchanged server only after you establish compatibility. Use one build for shared Core and Worker changes. Never move, delete, or overwrite live Paper or Folia JARs. Keep backups out of `plugins/` and leave unrelated staged files alone.

| Order | Install and restart | What to confirm from this startup |
| --- | --- | --- |
| BungeeCord | Replace the matching AuthProxy file in `plugins/`. | `proxy.log.0` shows AuthProxy enabled and the port open. Backends are reachable. |
| Folia | Stage World Worker in `plugins/update/`. | The update clears. Two `World slot ready` messages appear. Both world sets and the supervisor work. |
| Paper | Stage changed Core and AuthBridge files in `plugins/update/`. | Updates clear. Database migration, event maps, Redis, lobby readiness, and account sync succeed. |

Wait for each server to pass before proceeding. If a step fails, keep admission closed. Before rollback, make sure that the old plugins can read the database, match history, and world claims. See [remote recovery](../01-getting-started/02-world-remote-architecture.md#upgrade-and-rollback).

## Reopen the servers

Test the affected features before you restore queues, bot reconnects, and player access.

- Review all three startup logs for schema, YAML, listener, or recovery errors. Reload and make sure that custom values survive without repeated file rewrites.
- Compare `/cc admin vote pool list` with the event plan. Inspect all 23 game switches, names, and icons. Each scheduled game needs a usable pool.
- Test rules, sidebars, the full Tab list, cross-server chat, spectator visibility, and reconnects.
- On a test map, record points and run `/cc map save`. Reopen, publish, and roll back. Make sure that instances appear in the right place and offsets apply once.
- Run Bingo and MineHunt together. Compare the displays with Core. Rotate one set of worlds while the other game continues.
