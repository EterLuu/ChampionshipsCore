# Bingo on Core and Folia Worker

Core selects tasks, freezes a round plan and owns scoring. Worker executes the manifest without access to Core's database, card pool or configuration files. Paths below are relative to the Core plugin directory unless they point to source modules. See [remote architecture](../01-getting-started/02-world-remote-architecture.md), [regression tests](../05-validation/07-bingo-regression.md) and [world reset](../../world/world-worker/README.md#world-reset).

## Implementation map

| Change | Owners | Also test |
| --- | --- | --- |
| Pool and difficulty | `games/bingo/task/pool`, `TaskGenerator`, `BingoRoundPlan` | Registry expansion, starting equipment exclusions, voting, personal cards and replacements |
| Modes and modifiers | `BingoMode`, `BingoRemix`, `BingoVariantRules`, `BingoBoard` | Requests, both runtimes, messages, victory, replay and records |
| Objective observers | Platform `bingo`, `BingoRound`, `WorkerObjectives`, `WorkerProgress` | IDs, eligibility, thread ownership, baselines, replacements and cost |
| Preparation and recovery | `BingoConfig.startRules`, `BingoSession`, `BingoArrivals`, `WorkerPreparation`, `WorkerArrivals` | `BingoStartRules`, reconnects, stale callbacks, countdowns and timeouts |
| Cards and text | `BingoTaskSpecMapper`, `FrozenBingoTaskText`, `WorkerTaskDisplay`, `BingoCardPainter`, `BingoCardMenu` | Sizes 3, 4 and 5, both roles, names, icons and counts |
| Results | `BingoScoringEngine`, `BingoResult` | `RemoteBingoScoring`, `DailyStatsManager`, score journal and displays |
| Delivery and recovery | `games/world/execution`, `games/world/bingo`, `games/bingo/execution`, `WorkerCommands`, `WorkerMatchRegistry` | Protocol, Redis, database, receipts and restarts |

Keep only `BingoManager` at the root of `games/bingo/`. Put SQL in Core's `database/`, platform-independent rules in `world/bingo-rules`, protocol models in `shared/common` and shared Bukkit behavior in `shared/platform-bukkit`. For interface changes update callers, defaults, runtime configuration, tests and guides. Inspect deployed configuration and persisted messages before removing compatibility paths.

## Execution and start rules

Bingo and MineHunt have independent Worker slots and execution choices. In `config.yml`, `world-games.bingo.execution-mode` accepts only `WorldExecutionMode` values `LOCAL` and `REMOTE`. See [world game tuning](../03-operations/01-configuration-reference.md#world-game-tuning) for borders and pregeneration.

`BingoStartRequest` implements `WorldStartRequest`. `WorldExecutionRouter` dispatches by execution mode.

- Locally, `BingoManager` registers a persistent `BingoSlot` with `BingoVenue` and owns card menus, card items and compasses. Each new `BingoSession` shares one roster, clock and score across its `WorldTriad`. `onOpen()` registers `BingoEvents` through `EventScope`. `BingoSidebar` reads current tasks. Apply `BingoWorldRules` per dimension. Bind same-generation portals via `MultiWorldPortalRouter` after start. Close scope, session and routes after play. Warm the next generation asynchronously and switch only when all dimensions are ready.
- Remotely, `RemoteBingoAdmission` creates a one-use `RemoteBingoSlot`. `RemoteClusterVenue` has no local geometry or spawns. Core tracks match, generation, roster and scoring without a local session. `WorkerMatchSession`, `BingoWorkerRuntime`, `WorkerListener` and `WorkerSidebar` execute. Wait for that match's real `RELEASED`.

Restart after changes to execution, target Worker or proxy channel. Disabling Bingo on reload revokes admission and active runs. Core continues return heartbeats, inbox processing and outstanding release work. Active seeds, teams, tasks and parameters stay frozen across content reloads.

| `GameRunMode` | Admission and scoring |
| --- | --- |
| `GAME` | Registered roster with late joins, fixed `POINTS`, preset duration and `cards.difficulty-weights`. Display only. |
| `EVENT` | Official roster, `POINTS`, preset duration and event multipliers. Use frozen awards and deterministic transaction IDs. Allow adjacent official round handoff. |
| `DAILY` | Queue, voting and modifiers with required arrivals. Use difficulty time and weights and separate daily records. |
| `TEST`, `TEST_EVENT` | Explicit opt-in, test identity, session, generation and round. Permit difficulty and modifier overrides with difficulty weights, map duration and tagged isolated scores. |

Keep introductions in `config/rules.yml` under `games.Bingo`. `BingoManifestFactory` freezes remote starts. Local games execute the plan directly. Reserve 45 seconds for enabled introductions. Fall back to world spawn if necessary. Withhold usable cards and gear until introduction and preparation clocks finish.

### Presets and placement

`BingoConfig` and `MineHuntConfig` are read-only views. [Presets](../02-games/03-map-editing.md#bingo-presets) under `games.Bingo.presets` in `config/games.yml` supply `timer`, scatter settings and `permanent-effects`. Fall back to `games.Bingo.rules.default-timer`. Prepare for ten seconds, place all teams, count down five seconds and protect against PvP for 180 seconds.

| Scope | Search limits |
| --- | --- |
| Local | Use a disk when `scatter-jitter` is zero and a ring otherwise. Measure `scatter-radius` in blocks. `scatter-max-tries` limits candidates per player. Wait up to 1,200 ticks. |
| Daily | Radius 180, jitter 32, 40 tries and no permanent effects |
| Worker | Share the candidate chunk budget per team across all searches. Stop after 1,200 ticks without progress separately for search and placement. Test connection placement also has a ten-second limit. |

`WorkerScatterPlan` reserves a 3,000-block margin on a default 16,000-block side. Candidates fall within `[-5000, 4999]` on both axes. Scale the buffer down for smaller worlds. One team samples the whole area. For multiple teams, assign exclusive grid regions.

1. Spend `clamp(limit / 2, 1, 8)` attempts locally. Search the preferred area for the first half, then the expanded area. Spend remaining budget across regions. Skip tried chunks throughout.
2. For 16 teams keep candidates at least 1,024 blocks apart in distinct 512 × 512 regions. On denser grids use the smaller of 1,024 and half the center spacing rounded down. Reserve the expanded area until placement, then keep only the destination chunk. Secure a new reservation before crossing regions. Avoid overlapping searches.
3. `WorkerTeamScatterService` permits one concurrent chunk request per team and four globally. `SafeScatterService.findSafeLocationInChunk` scans at most 256 columns on the region thread. Requeue unsafe terrain at the tail. Abort on load errors. Never use shared spawn on exhaustion, cancellation or timeout.
4. During search, `WorkerPreparation` restores reconnects to waiting without tying the whole batch to them. After global acceptance of all destinations, reread live round connections, place teammates together, issue gear and start the five-second countdown.
5. Merge pending teleports only for the same entity. The same UUID can have two `Player` objects. Before submission and on callback, recheck match, phase, connection and role. Release references afterward. Ignore stale connections for placement and failure. A failed teleport for a valid connection blocks start.

`DailyBingoVoteController` validates ballot, page and connection. Mode, difficulty and line votes use `daily-vote.seconds`. Genesis uses `genesis-seconds` and `genesis-options`. Set `games.Bingo.rules.remix.enabled` and `remix.chance` from 0 to 100 percent. `dailyDurationSeconds()` selects 15, 30, 45, 60 or 90 minutes by difficulty. Card changes add ten minutes. Cooperative play fixes 60.

## Extend a task pool

`BingoManager` reads YAML off-thread. Only the current load generation can resolve advancements, entities, materials and recipes on the main thread, build indices and publish. Reload after recipe changes. Genesis and match cards share resolved tasks. Reuse generators and tag matches within play but isolate each card's completion and locks.

1. Set `games.Bingo.rules.cards.selected` to the stem of `games/bingo/cards/<name>.yml`. Prefer a separate test pool. Inspect the actual filename and accepted and excluded counts in logs. A typo can select the default pool.
2. Put tasks sharing a bottleneck in `categories`. Members share selection probability and at most one appears per card. Put independent tasks under `singletons`. Patterns support `*` and `?`. Quote YAML scalars starting with `*`.
3. Select `cards.tierlist` and override stable `objectiveId` entries under `tiers` in `games/bingo/tierlists/<name>.yml`. Fall back to inline difficulty then `MEDIUM`. Match IDs under `values` in `games/bingo/tags/<tag>.yml`. Use `filters.exclude` and `filters.caps`. Dimension tags such as `dim:the_end` are automatic.
4. After equipment, dimension, registry, weight and duplicate-subject filters, require enough candidates for all sizes, replacements and individual cards. Reject incomplete boards. After expansion, remote selection applies `RemoteBingoContent` and revalidates at manifest creation and Worker compilation.
5. In both languages, test drawing, menu, notifications and completion. Confirm the actual server selects the intended pool.

Merge this example into the corresponding lists. It cannot fill a board alone.

```yaml
categories:
  - id: camp_supplies
    dimension: overworld
    members:
      - { material: CAMPFIRE }
      - { material: LANTERN }
singletons:
  sets:
    - { one_of: ["*_WOOL"], icon: WHITE_WOOL }
    - { all_of: [TORCH, SOUL_TORCH], icon: TORCH, label: torch }
  mine:
    - { block: OBSIDIAN, count: 4 }
  advancements:
    - { path: story/mine_stone }
```

| Source | Stable ID | Protocol and validation |
| --- | --- | --- |
| `items.material` | Material name | `item` requires a count and distinguishes collection from crafting. |
| `sets.one_of` | `set:<name-or-icon>` | `item_set` accepts any member. Validate all members and icon. |
| `sets.all_of` | `all:<icon>` | `all_of` requires all items in one inventory snapshot including offhand. |
| `potions.effect` and `form` | `potion:<form>:<effect>` | `potion` distinguishes drinkable, splash and lingering effects beyond bottle type. |
| `advancements.path` | `advancement:<path>` | `advancement` resets only relevant criteria on first inclusion. |
| `mine.block`, `craft.item`, `kill.entity`, `statistics.stat` | `mine:`, `craft:`, `kill:`, `stat:` prefixes | `statistic` requires a subject, units and match baseline. |
| `events.trigger`, `param` and `count` | `event:<trigger>:<param>` plus count when above one | `event` checks world, cancellation, target and duration. |

`TaskGenerator` uses the round seed and candidate index. Task levels `EASY`, `MEDIUM`, `ADVANCED`, `HARD` and `VERY_HARD` default to `[3,5,2,1,0]` in fixed points play. Zero excludes a tier. Player-selected `BingoDifficulty` in daily and test games is independent. Genesis preselection, color and Nether batches share subject, category and tag caps across a card. Craftable items can become crafting tasks. Inspect the actual generated type for fixed cases.

## Event routing

`BingoEventTrigger` in `shared/common` defines keys, observation class, count and parameter constraints. Use lowercase enum names via `Locale.ROOT` for YAML and manifests. Avoid a second Worker allowlist. Before renaming, trace objective IDs, tiers, tags, translations and stored manifests.

| Class | Triggers | Constraints |
| --- | --- | --- |
| `SIGNAL` | `eat`, `drink`, `break_item` | Food material, `WATER_BOTTLE`, specific item or `TOOL` or `ARMOR`. Cake uses block interaction. |
| `SIGNAL` | `die`, `tame`, `breed`, `leash`, `enrage` | Use `BingoEventSignals.resolveDeathCause` and entities the event can produce. Enrage accepts `ENDERMAN` or `ZOMBIFIED_PIGLIN`. |
| `SIGNAL` | `use`, `place`, `name` | `COMPOSTER`, `PAINTING` or `HANGING_SIGN`, and `BingoNameTagObjective` targets respectively |
| `SIGNAL` | `toot_goat_horn`, `remove_effect_milk`, `shield_disabled`, `shoot_firework_crossbow`, `use_brush`, `use_golden_dandelion`, `fill_campfire`, `construct_copper_golem`, `explode_end_crystal` | Omit `param`. Horns require the native instrument event and active item. Firework shots require both source and projectile. |
| `STATE` | `wear`, `wear_full_enchanted`, `wear_dyed`, `effect`, `effect_at_once` | Armor family (any `CHAIN` piece), up to four distinct dye colors, actual effect ID or simultaneous `count` |
| `STATE` | `reach_level`, `reach`, `hunger_empty`, `spy`, `leash_unique` | Positive level, `BEDROCK`, `HEIGHT_LIMIT` or `NETHER_ROOF` location, spyglass entity type and currently leashed distinct species |
| `STATE` | `unique_collect`, `all_collect`, `stack_of_64`, `fill_inventory_unique` | Expand `param`. Require distinct types, all members, a full stack of 64 or unique items across all main inventory slots. |
| `TRACKED` | `craft_unique`, `eat_unique`, `breed_unique`, `spy_unique`, `compost_unique`, `advancement_count` | Deduplicate results, foods, bred species, observed species, composted foods and advancements per player. Exclude recipe unlocks and repeat awards. |
| `TRACKED` | `eat_all`, `kill_family`, `kill_unique`, `visit_biomes`, `wear_duration` | Intersect consumed items with members. Families use `UNDEAD` or `ARTHROPOD`. Unique enemies use `HOSTILE`. Deduplicate biome keys. Count continuous `CARVED_PUMPKIN` wear in minutes. |

`count` defaults to one and accepts integers from 1 through 64. Signals always require one. For `unique_collect`, `eat_all` and `visit_biomes`, require at least that many distinct valid members. `all_collect` needs one or more. Icons contribute to set IDs. Avoid ID collisions.

`TaskPoolLoader` warns about typos, invalid counts and empty sets. `TaskPoolSpec` resolves entries and `EventTask` validates expanded targets. Remote draws also filter through `RemoteBingoContent` and `BingoContentCatalog`. Test that the whole card generates and each expected ID survives and triggers.

Use shared `BingoObjectiveListener`. `BingoSession.onOpen` binds `BingoEvents` through `EventScope` locally. `WorkerListener` subscribes remotely. Normal observers use `MONITOR` and `ignoreCancelled = true`. Confirm actual equipment, entity and block effects after spectator and session gates.

Compile `BingoEventObjectiveRule` per layout in `BingoRound.LayoutProgress` or `WorkerObjectives`. Signals match signal cells only. `BingoEventObjectiveEvaluator` evaluates state and tracked tasks. Count updates recheck only pollable events. On replacement, keep `BingoObjectiveProgressTracker` totals, pause continuous timers, rebuild indices, statistical baselines and short-lived block actions and expire old callbacks.

## New task types and modifiers

Prefer YAML for existing event, statistic or set semantics. For a new type, start with success, failure, repeated trigger and lost eligibility tests in the owning package.

1. Define `TaskData` semantics. Use `PoolEntrySpec`, `TaskPoolLoader` and `TaskPoolSpec` for parsing, expansion and registry validation. Align stable IDs, tiers and tags. Specify handling for unknowns, empty sets, bad counts and missing icons.
2. Extend `RemoteBingoContent`, `BingoTaskSpecMapper` and shared validation. Freeze display fields and test binary round trips. If older peers cannot preserve fields, update `ProtocolVersion` and deploy both sides.
3. Share observations through `shared/platform-bukkit`. Before start, `WorkerManifestValidation` must cover base cards, personal layouts and every replacement batch, including future four-minute changes.
4. Return early on unrelated events. Reuse one `BingoItemCounts` snapshot per observation for items, sets and potions. Avoid per-cell inventory scans, recipe lookups and text parsing.

For a modifier, identify which component owns drawing, visibility, eligibility, observation, victory, duration or world behavior. Review `BingoRemix.random()` inclusion, `modifiesCard()`, voting text, test overrides, supplies and death rules. Freeze all randomness on Core.

| Modifier | Invariant |
| --- | --- |
| `DIFFERENTIAL` | Bind team and individual cards by UUID. Reconnect with the same card. |
| `VARIATION` | Precompute four-minute batches. Replace untouched cells in ascending logical order. |
| `SCALE` and `SPEEDRUN` | Scale selects size 3 or 4. The speedrun modifier fixes size 3 independently of the line mode. |
| `CHAIN` | From the second square, require an edge adjacent to an existing square. |
| `FINALE` | End when every remaining square is complete or locked. |
| `PARALLAX` | Use one viewer permutation for menu and map. Restore positions after completion. |

`BingoBoard` owns cells, locks, hidden state, replacements, variant clocks and terminal rules. Evaluate immediately on the last lock. Test logical IDs, visual positions and line ownership. Invalidate old observers and rebuild baselines while retaining match counts and completion sequence. Keep layout changes independent of `displayRevision`. Reuse immutable views for unchanged displays. Never retain matches, `Player` or temporary teams in global renderers.

## Scoring and records

`BingoTeamAdapter` assigns stable scoring IDs to official and negative-ID temporary teams at roster freeze. `BingoScoringEngine` replays `matchId`, `epoch`, consecutive `completionSeq`, team, player UUID, logical square and game tick. Identical retries are safe. Gaps or conflicting payloads fail. Worker reports observations. Core recalculates final scores and compares the result hash independently.

| Mode | Completion and victory |
| --- | --- |
| `POINTS` | One completion per team per cell. Finish when every cell has a completion or time expires. Award the completing player by rank and every frozen teammate for new lines. |
| `DOMINATION` | First claim locks a cell for one point. Stop at target lines or a full board. The first team to reach the line target wins. |
| `SPEEDRUN` | Independent team claims earn one each. First to the line target wins even with fewer completions. |
| `QUANTITY` | First full card wins. Compare completed counts at timeout. |
| `COOP` | Fill one shared card. Count cells without rank or line bonuses. |

In fixed points play, pay 60, 50, 40, 30 and 20 for the first five completions of each square and 10 thereafter. Pay each member 50 per line through four, then 25. Apply tiers separately even for simultaneous lines. There is no full-card bonus. Two players claiming all nine squares and eight lines score `9 × 60 + 2 × (4 × 50 + 4 × 25) = 1140`.

`BingoResult` prioritizes the first explicit rule winner. Otherwise sort by descending score, earliest last completion tick, then ascending scoring ID. No one wins an all-zero result. Include `rule-winner` in the digest only for explicit winners. Test both forms. `DailyStatsManager` stores completions, lines, first claims, milestones and explicit winners. Continue counting for remaining teammates after departures. Statistics cannot elect a winner.

## Sessions and entity threads

Follow [match scheduling](07-match-lifecycle.md). Use the target entity thread for inventory, effects, statistics, teleports and UI. Pass only immutable snapshots between regions. Keep eligibility, ordering and final state transitions under the session lock. Never wait there for SQL, Redis, chunks or other entity callbacks.

`WorkerMatchSession` owns lifecycle and `WorkerRoster` snapshots roles. For synchronous events and asynchronous `WorkerProgress.Check` callbacks, match the original run, phase, connection object, role, real mode, layout and eligible cell. Use role revisions for spectator changes. Neither managed nor vanilla spectators can score. `WorkerProgress` repeats these checks for observations, advancements, mounts and delayed scans. `WorkerCards` checks viewing, pickups and compass use. Remove only renderers created by this match.

### Observation baselines

- `BingoAdvancementBaselines` resets only acquired criteria for newly added objectives during initial preparation or replacements. Preserve unrelated progress. Avoid repeat resets on reconnect or consecutive layouts. Statistics use match deltas. Stop wear and state timers immediately on disconnect or loss of eligibility.
- `BingoStatistics` maintains independent read-only normal and deepslate ore counts. `StatisticTask.threshold` converts ten blocks per unit to 1,000 centimeters. Route Core movement through `ScopedEventRouter` and `EventScope.onMove` at `HIGH` to `BingoEvents.handleRoutedPlayerMoveHigh`. Avoid per-arena `PlayerMoveEvent` subscriptions.
- Filter candidate cells by current vehicle. Read each statistic once per batch. Skip inventory scans on unrelated vehicles. `BingoRidingTravel` tracks vehicle type, return travel, fractions and vertical distance. Use the greater of observed distance and vanilla delta without adding them or writing back. Exclude canceled movement and teleports.
- `BingoBlockActions` keys recent interactions by player, world and block. Require timely brush drops from the same target. Bind delayed campfire checks to the original layout.

### Deadlines and displays

Use 50 ms per game tick on both ends. Under lock, recheck the monotonic clock on Worker. Core replay rejects `observedGameTick >= durationSeconds * 20` even if the UI lags. Timeout, abort, victory and duplicate finish requests must converge on one terminal state.

`WorkerBoard.finish` freezes one `WorkerOutcome` under the same lock that protects event sequencing. `WorkerEvents` serializes enqueue order. Late jobs and replacements cannot change sealed scores. `WorkerResultDisplay` can send preconfirmed completions to the same connection during results. Keep short sounds and gameplay action bars in the running phase. On the recipient thread send the final completion, victory message, result action bar and title before activating event waiting protection or refreshing the terminal sidebar in `finally`. Test this order on both ends. Objective removal alone at `END` proves no score update.

### Spectators and recovery

`WorkerSpectators` manages state and controls. `WorkerTravel` selects targets. `WorkerSpectatorTeleports` retains only the newest request per viewer. Read location and warm chunks on the target thread. Require an online, living target in an allowed world. Before submitting on the viewer thread, recheck both roster objects, original connections, target world and latest request. Supersession, exit, death, handoff or settlement invalidates old requests. Allow a new selection during results.

`WorkerTeamProjection` sends PacketEvents team colors, membership changes and removal on the viewer thread. Team chat goes only to current teammates. Restore state, sidebar and titles on each recipient's thread. Handle scheduling rejection, retired entities and shutdown. Clear `MovementAuthority` exemptions and spectator state on release.

`WorkerListener` runs native respawn for dead or zero-health players. `WorkerArrivals` checks connection, match and generation. `WorkerPlayerRecovery` avoids corpse coordinates and teleports to a valid point before restoring mode, card, equipment and submitted sequence. Use `SpectatorProtocolGateway.teleportAsync` for same-world Blink-Cut moves of three or more blocks. Block progression during spectating and cooldowns. Clear managed state before return. Post-match reconnects must leave no flight or permanent immunity.

For repeated rounds, track dimension UUIDs, tickets, loads, region threads and old-generation unloads on Folia. On Node, monitor `detachChunkBytes`, `WorkerChunkPool`, external buffers and lobby memory baseline. Exercise [Redis timeouts and reconnects](../01-getting-started/02-world-remote-architecture.md#redis-streams-and-storage). Retries must preserve one progress, result and release record per action.

## Remote commit and release

Redis Streams deliver at least once. Use `XACK` after success and `XAUTOCLAIM` for abandoned pending entries. Dead-letter malformed and over-retried messages. On Worker restart, replay the local outbox before resolving old reservations. Receipts in `slots/bingo/matches/settled/*.receipt` block previous `PREPARE` commands. `FINISHED` or `ABORTED` ends gameplay. Require an actual `RELEASED` and Core `workerReleased=1` before treating a slot as free.

Use `matchId + epoch` for execution, `workerId` and `slotId` for destination, `ownerInstance` for Core and `commandId` per command. `eventSeq` orders all events. Only accepted completions advance `completionSeq`. Keep rounds, score registrations, spectator revisions and connections separate.

| Stage | Required behavior |
| --- | --- |
| Registration | `RemoteWorldManager` registers the run and waits for database confirmation before manifest and `PREPARE`. Cancellation during the initial write cannot orphan records. Release directly only if certain that preparation never went out. Otherwise await actual release. |
| Admission | `WorkerCommands` validates destination and deduplicates. `WorkerMatchJournal` persists occupancy before world changes. `WorkerMatchRegistry` holds one session per slot. Merge retries. Report rejection and release even without occupancy. External waits cannot block `ABORT`. |
| Routing | `READY` starts `ROUTING` and its timer. `MatchManifest.requiresArrival` defines attendance. `PLAYER_ARRIVED` confirms it. Required transfer failures still time out. Preserve role, card and location for late joins. Old seat replies cannot transfer new connections. |
| Play | `DurableEventOutbox` writes and checkpoints before sending. `RemoteWorldInbox` advances only the next pending sequence. Retry disk writes with identical ID and sequence. Back off transient SQL failures from 100 ms to five seconds without repeating completed actions. Isolate permanent conflicts without skipping. |
| Seal | `RemoteBingoScoring.seal` validates final sequence and digest and freezes awards once. `SETTLING` waits for that score journal batch. While an unflushed `stageAll` batch exists, keep waiting. Never replace the transaction, report early success or let heartbeat timeout override it. |
| Handoff | `RemoteBingoRounds` matches schedule, adjacent rounds, predecessor and epoch. `WorkerRoundHandoff` transfers present members and records the successor on predecessor release. Either matching abort can interrupt. Protect the successor from stale cleanup. On failure fully depart the predecessor. Start the successor only on success. |
| Release | `WorkerDeparture` clears state. `WorkerRelease` waits for real departures, seals the final event and confirms three new dimension UUIDs disjoint from the old set before `RELEASED`. `RemoteWorldStore` records `workerReleased` separately. Retry cleanup with the original release event. Retain unreleased records. |

`RemoteWorldRecovery` resolves unreleased records for this owner by `RemoteWorldReservation.Key(matchId, epoch)`. Decode only these manifests and compare match, epoch, worker and slot. Include frozen participants only for tests. On corruption or mismatch, warn and send a normal `ABORT` for the original row. Never substitute another roster. For orphan matches reconcile valid releases without resuming play.

`RemoteWorldLobby` renews return heartbeats independently of game enablement. `WorkerReturnRouter` reads readiness in batches and rechecks original connection and departure eligibility before transfer. Recompute `disconnectPlayers` on every retry from active leases and persisted reservations.

### Managed sessions and rounds

`TestSessionManager` owns temporary teams and `GameExecutionContext` for `TEST` and `TEST_EVENT` outside official schedules. Adjacent test rounds return through the lobby and authenticate again each time. Only adjacent official `EVENT` rounds use direct Worker handoff.

1. `PendingLogins` associates prelogin and join by UUID and socket address. Give each connection a fresh record. `TestIdentityRegistry` consumes once by object identity. Old expiry and quit callbacks cannot affect replacements. Renewals preserve pending credentials.
2. After AuthMe success AuthBridge calls `ListenerManager.onTestLoginConfirmed`. On the next tick, recheck listener, current `Player`, session generation and prelogin. `PlayerListener` cancels the 2,400-tick timeout on confirmation, exit or unload. Wait for identity cache readiness before authenticating the seat and calling `GameManager.initializeOnlinePlayer`. Build and deploy Core and AuthBridge together after callback changes.
3. Leaving Core clears authentication. During preparation, departure unbinds the seat and withdraws readiness. After start, retain the frozen roster. Use `isRosterReadyForRound` for first and later rounds. `RemoteWorldSeats` checks `canTransferParticipant` for initial batches. `WorldPlayerRoutes` matches run and identity on reconnect. Bots reauthenticate, seated developers retain regular identity and outside viewers use spectator admission.
4. `TestSessionState.READY` means all 64 seats authenticated. Temporary teams can appear next tick. Inbox `READY` is a separate state. Wait for result, restoration and `awaitTestResources()` before `COMPLETED`. Read results and explicitly close the session through administration.

`TestLeaseAdmission` validates signature, generation, validity and one-use nonce. Persist nonce and identity reservation before publishing memory state. If reservation fails, obtain a fresh signature because the nonce remains consumed. `TestRoster` advances `botSeatRevision` only when developers replace or return seats. Reject stale replies and reissue only missing bots after return. Automate through [managed commands](../06-unattended-testing/01-game-test-research.md#managed-commands) without parsing translated text.

On stop, revoke admission first. `TestSessionManager.requiresTestDisconnect` selects only UUIDs reserved in `state/test/identity-reservations.tsv` without a valid return lease. Never infer from names, disconnect reasons or absent cache entries. Valid bots between rounds, developers and regular users return normally. `WorkerRoster.revoke` accepts current roster UUIDs only and grows monotonically. On the entity thread, `WorkerReturnRouter` rechecks and disconnects revoked players immediately without waiting for heartbeats. Still wait for actual departure and `RELEASED`. On failure keep cleanup ownership against replacement. Test `testRun` isolation from official and daily records in [managed sessions](../05-validation/07-bingo-regression.md#managed-test-sessions).

### Persistence and world rotation

Keep one idle generation of three same-seed dimensions per slot. Publish together on the global scheduler and bind by UUID. Retire only after all players, tickets and active regions leave. See [world reset](../../world/world-worker/README.md#world-reset).

- For `remote_bingo_matches` or `remote_bingo_inbox`, update all three baseline scripts and `DatabaseMigrationController`. Test fresh databases, upgrades, partial migrations and interruption across four dialects. Drain pending terminal work before upgrading. Use `workerReleased` during operation.
- `RemoteWorldStore` locks owner, match and epoch in one transaction. If a response disappears after commit, recognize that event and finish remaining local work. Reject epoch conflicts and changed payloads under the same ID.
- Bind `DeterministicIds.scoreTransaction` to match, epoch, completion sequence, recipient UUID and award type. Never derive it from mutable membership, names, wall time or generated database IDs. See [scoring and undo](08-data-and-delivery.md#scoring-and-undo).
- For journals, receipts, outbox or [world-reset-loop.sh](../../scripts/world-reset-loop.sh), cover the legacy `WorkerWorldRetirement` three-line hard-link handoff. Run `WorkerWorldSupervisorTest` on Linux and test [real world replacement](../05-validation/07-bingo-regression.md#supervisor-and-world-replacement). Allow older deployments to drain. Never delete directories, fabricate releases or disable validation to resolve conflicts.

## Language and migration

Preserve managed `dont-edit-this.version` headers. `WorkerConfig.migrateIfNeeded` upgrades slot configuration on startup. Generated Bingo and MineHunt worlds bypass `/cc map upgrade-world`.

`GameDisplayCatalog` reads `catalog.games.Bingo` icons and names. Put player messages in `games.Bingo` and logs in `logs.games.Bingo` using lowercase hyphenated semantic keys without numeric suffixes or method names. Use `use:` for shared `buttons.*`. Freeze tasks, cards, viewer controls, Tab and `ThemePalette` MiniMessage tags in `PresentationBundle` including `presentation.theme.*`. Interpolate `%...%` once. Sidebars use native `{...}`.

| Resource | Required behavior |
| --- | --- |
| `config/message.yml` | Cover all five victory branches. Preserve named parameters and tags. `MessageService` renders ordered difficulty lines with actual weights and duration. |
| `config/gui.yml` | Keep `%win-hint%` in `games.Bingo.menus.card.items.info.lore` with custom titles, layouts, inheritance and colors. |
| `config/rules.yml` | `games.Bingo.announcement.points` explains rank and per-member line awards without a full-card bonus. |
| `config/games.yml` and custom pools | Merge by key to preserve local presets, weights, scatter and selection. |

Core renders `BingoRuleText.winHint` into `card.win_hint`. Each manifest task needs the supported `display.text-version` marker, name, description count and lines. `WorkerTaskDisplay` parses once for cards, menus and completion messages. Never guess names or translate again. Keep strict task validation separate from fallback for independent templates. See [remote tasks and cards](09-presentation-resources.md#remote-tasks-and-cards).

## Review checklist

- [ ] Write a minimal failing case and fix assertion in the owning package. Test rules, codecs, platform logic, both execution paths and storage separately.
- [ ] Cover every run mode locally and remotely. Exercise cancellation, reconnects, stale callbacks, duplicate delivery, cutoff and immediate reuse.
- [ ] Compare defaults and actual configuration by key and list order. Cover custom text, inheritance, explicit empty values and invalid arguments. Compare both languages, complete pools, frozen rosters and score transactions. Document migration order, compatibility and rollback conditions.
- [ ] Compare local and remote cards on isolated servers. Confirm that reload affects only new matches. Record evidence, gaps and limits in [regression results](../05-validation/07-bingo-regression.md). Follow [rolling upgrades](../03-operations/01-deployment-and-migration.md#rolling-upgrade) for paired releases. For a single endpoint, explain peer compatibility.
