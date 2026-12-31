# ChampionshipsCore documentation

Start with the [project overview](../README.md) for the server requirements. The [quick start](../README.md#quick-start) takes you from a single Paper server to a test match.

| Goal | Reading order |
| --- | --- |
| Publish a map | [Game requirements](02-games/01-games.md), [Map Studio](02-games/03-map-editing.md) |
| Run a tournament | [Start a match](02-games/02-game-start.md), [scoring](02-games/05-presentation.md), [capacity tests](05-validation/01-game-start-validation.md) |
| Update the servers | [Rolling upgrade](03-operations/01-deployment-and-migration.md#rolling-upgrade), [Paper worlds](03-operations/01-deployment-and-migration.md#upgrade-paper-worlds) |
| Add a game | [Integration](04-development/06-game-integration.md), [lifecycle](04-development/07-match-lifecycle.md), [presentation](04-development/09-presentation-resources.md) |
| Diagnose reconnects | [Visibility](04-development/03-spectator-visibility-contract.md), [reconnection by game](04-development/11-engineering-constraints-and-standards.md#reconnection-by-game) |

## Deployment and operations

| Guide | Task |
| --- | --- |
| [Authentication setup](01-getting-started/01-auth-deployment.md) | Connect AuthBridge and AuthProxy, align UUIDs and enable forwarding tickets. |
| [Remote world games](01-getting-started/02-world-remote-architecture.md) | Run Bingo and MineHunt on Folia and recover interrupted transfers. |
| [Configuration](03-operations/01-configuration-reference.md) | Find file owners, field defaults and reload behavior. |
| [Deployment and rollback](03-operations/01-deployment-and-migration.md) | Upgrade Paper worlds, maps and plugins across servers. |
| [World Worker](../world/world-worker/README.md) | Install Folia, operate two slots and replace worlds. |

## Games and maps

| Guide | Task |
| --- | --- |
| [Game guide](02-games/01-games.md) | Look up commands, keys, scoring and map requirements for all 23 games. |
| [Start a match](02-games/02-game-start.md) | Select teams, maps and arenas for rehearsals and tournaments. |
| [Map Studio](02-games/03-map-editing.md) | Build, validate, publish and roll back a map. |
| [Free play](02-games/04-daily-mode.md) | Manage queues, parties, records and rankings. |
| [Scores and spectators](02-games/05-presentation.md) | Set voting rules, round weights, chat, sidebars and PlaceholderAPI values. |
| [RiptideRush stages](02-games/06-riptide-stage-mechanics.md) | Plan courses and test rafts and timing gates. |
| [RiptideRush wall catalog](02-games/07-riptide-hitw-catalog.md) | Compare built-in walls, passable spaces and difficulty. |
| [RiptideRush tutorial](02-games/08-riptide-introduction.md) | Configure the first practice course and water rescue. |
| [CraftingFeast tutorial](02-games/09-crafting-feast-tutorial.md) | Guide players through their first restaurant orders. |

## Commands and protocols

| Guide | Task |
| --- | --- |
| [Commands](03-reference/01-commands.md) | Find permissions and syntax for players, teams, maps, events and administration. |
| [Laser weapons](03-reference/02-laser-weapons.md) | Compare spread, reload, headshots and melee rules. |
| [Authentication protocol](03-reference/03-auth-bridge-protocol.md) | Sign identity requests, acknowledge account events and schedule maintenance. |

## Development

| Guide | Task |
| --- | --- |
| [Architecture](04-development/01-development.md) | Find modules, startup steps, data directories and local checks. |
| [Testing](04-development/02-testing.md) | Choose unit, integration, protocol or live server tests. |
| [Spectator visibility](04-development/03-spectator-visibility-contract.md) | Trace game modes, entity visibility, teleports and the Tab list. |
| [Player identity](04-development/04-player-uuid-contract.md) | Trace UUIDs through login and migrate existing data. |
| [World templates](04-development/05-world-templates-and-virtualization.md) | Use read-only revisions, editing sandboxes, arena copies and grids. |
| [Game integration](04-development/06-game-integration.md) | Compare the 23 games and register a new one. |
| [Match lifecycle](04-development/07-match-lifecycle.md) | Trace startup, phases, scoring, cleanup and async callbacks. |
| [Data and delivery](04-development/08-data-and-delivery.md) | Migrate four database engines, replay score writes and sync events. |
| [Presentation resources](04-development/09-presentation-resources.md) | Load and validate messages, menus and sidebars across servers. |
| [Bingo development](04-development/10-bingo-development.md) | Extend tasks, test scoring and divide work between Core and Worker. |
| [Engineering standards](04-development/11-engineering-constraints-and-standards.md) | Review dependencies, arena capacity, reconnection and release criteria. |

## Validation

Use isolated servers. Keep reports and logs in `/tmp` outside the guides.

| Guide | Task |
| --- | --- |
| [Match admission](05-validation/01-game-start-validation.md) | Test map selection, capacity, reservations and rollback. |
| [Player visibility](05-validation/02-spectator-visibility-validation.md) | Test spectator roles, Tab entries, visibility and teleports in each game. |
| [Bingo performance](05-validation/03-bingo-performance-validation.md) | Measure and tune a full run with 64 connections. |
| [BuildMart blueprints](05-validation/04-buildmart-blueprint-validation.md) | Test materials, completion, interaction protection and occlusion. |
| [RiptideRush editor](05-validation/05-riptide-editor-performance.md) | Measure the cost of frequent course validation. |
| [Lifecycle regression](05-validation/06-lifecycle-regression.md) | Test concurrent arenas, reconnection, restoration and database writes. |
| [Bingo regression](05-validation/07-bingo-regression.md) | Compare local and remote games, inject faults and audit results. |

## Automated tests

| Guide | Task |
| --- | --- |
| [Test architecture](06-unattended-testing/01-game-test-research.md) | Manage account leases, matches, telemetry and display assertions. |
| [Game test matrix](06-unattended-testing/02-game-test-matrix.md) | Find actions, expected evidence and multi-match suites for all games. |
| [Coverage limits](06-unattended-testing/03-game-test-progress.md) | Identify results that require live server tests. |

## Tools and resources

| Guide | Task |
| --- | --- |
| [Protocol client](../harness/protocol-client/README.md) | Run automated clients and manage tournament bots. |
| [Game profiles](../harness/protocol-client/src/profiles/README.md) | Inspect protocol client actions for each game. |
| [Maintenance scripts](../scripts/README.md) | Check formatting, packages, spectators, docs and blueprints. |
| [LoadTest](../world/world-loadtest/README.md) | Measure chunk and entity load on an isolated Folia server. |
| [Bingo image credits](../core/core-games/src/main/resources/bingo/taskimages/SOURCES.md) | Find sources and copyright information for task images. |
