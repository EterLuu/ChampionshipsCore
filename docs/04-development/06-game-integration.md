# Game integration and map development

For an existing game, identify its arena, session and tournament rotation before tracing admission, play and scoring. For a new game, register the runtime, maps, resources and tests together. See [operator commands](../02-games/02-game-start.md) and the [match lifecycle](07-match-lifecycle.md).

## Game integration table

Use `GameTypeEnum.configurationName()` under `games` in `config/games.yml` and `config/rules.yml`. `GamesConfig` reads `enabled`, `formal-maps`, `leaderboard-sync`, `daily`, `rules` and `scoring` by this PascalCase key. For example, `games.ParkourTag.rules.max-chaser-times` limits chases. Commands and completion use `commandName()`. Template paths use `MapTemplateId.gameDirectory`. See [in-game names](../02-games/01-games.md).

| Enum | Command | Topology | Internal zones | Event rotation | DAILY adapter | Entry points and behavior |
| --- | --- | --- | --- | --- | --- | --- |
| `Bingo` | `bingo` | Multi-team | No | In order | Yes | `BingoManager`, `BingoSession`. Share cards and scoring across dimensions. Route remote starts through execution services. |
| `ParkourTag` | `parkourtag` | Paired copies | No | Pairings | No | `ParkourTagManager`, `ParkourTagSession`. Use two tracks per copy and count chase quotas over the event. |
| `BattleBox` | `battlebox` | Paired copies | No | Pairings | No | `BattleBoxManager`, `BattleBoxSession`. Reserve one offset copy per pair and warm the full batch before admission. |
| `TNTRun` | `tntrun` | Multi-team | Yes | First map three times | No | `TNTRunManager`, `TNTRunSession`. Rotate spawns across active towers. Scan loaded floors only and cap TNT rain. |
| `LaserShowdown` | `lasershowdown` | Multi-team | Yes | First map three times | Yes | `LaserShowdownManager`, `LaserShowdownSession`. Balance spawn pools by load. Daily matches select one random zone. |
| `SkyWars` | `skywars` | Multi-team | No | In order | No | `SkyIslandManager`, `SkyIslandSession`. Share the island framework with a separate combat pool. |
| `SkyBlockle` | `skyblockle` | Multi-team | No | In order | No | `SkyIslandManager`, `SkyIslandSession`. Load independent survival rules, mounts and maps. |
| `TGTTOS` | `tgttos` | Multi-team | No | In order | No | `TGTTOSManager`, `TGTTOSSession`. Bind countdown block removal to the terrain snapshot. |
| `DragonEggCarnival` | `dragoneggcarnival` | Final | No | Final | Yes | `DragonEggCarnivalManager`, `DragonEggCarnivalSession`. Wait for the dragon in preparation. Use temporary teams in free play. |
| `ParkourWarrior` | `parkourwarrior` | Multi-team | No | In order | Yes | `ParkourWarriorManager`, `ParkourWarriorSession`. Isolate progress by copy. Support solo daily runs. |
| `HotyCodyDusky` | `hotycodydusky` | Multi-team | Yes | Cycle three rounds | No | `HotyCodyDuskyManager`, `HotyCodyDuskySession`. Use the configured event pool. Pass fish within basins and score globally. |
| `BuildMart` | `buildmart` | Multi-team | No | In order | No | `BuildMartManager`, `BuildMartSession`. Assign plots by team count around one resource hub. |
| `Dodgebolt` | `dodgebolt` | Final | No | Final | No | `DodgeboltManager`, `DodgeboltSession`. Count bout wins and show winners before settlement. |
| `AceRace` | `acerace` | Multi-team | No | In order | Yes | `AceRaceManager`, `AceRaceSession`. Isolate laps, pads and visibility per copy. Support solo daily runs. |
| `RiptideRush` | `riptide` | Multi-team | No | Cycle three rounds | No | `RiptideRushManager`, `RiptideRushSession`. Take over prebuilt courses by schedule and round. |
| `FrostbiteShowdown` | `frostbite-showdown` | Multi-team | Yes | Cycle three rounds | No | `FrostbiteManager`, `FrostbiteSession`. Rotate assignments across rounds and combine zone results. |
| `FrostHunter` | `frosthunter` | Multi-team | No | Cycle three rounds | No | `FrostHunterManager`, `FrostHunterSession`. Rank 2 to 16 teams of up to four by survival and elimination time. |
| `FrostbiteConquest` | `frostbite-conquest` | Multi-team | No | Cycle three rounds | No | `ConquestManager`, `ConquestSession`. Admit 2 to 16 teams with up to four registered seats each. |
| `LaserBox` | `laserbox` | Paired copies | No | Pairings | No | `LaserBoxManager`, `LaserBoxSession`. Retain weapon choices across copies for the event. |
| `SulfurSoccer` | `sulfursoccer` | Final | No | Final | No | `SulfurSoccerManager`, `SulfurSoccerSession`. Require one to four per team. Advance by championship conditions. |
| `CraftingFeast` | `craftingfeast` | Multi-team | Yes | In order | Yes | `CraftingFeastManager`, `CraftingFeastSession`. Assign one restaurant per team. Support first-round `FeastLesson`. |
| `IAmNotARobot` | `iamnotarobot` | Multi-team | Yes | In order | No | `RobotManager`, `RobotSession`. Assign exclusive lanes in team order with up to four seats. |
| `MineHunt` | `minehunt` | Multi-team | No | Daily only | Yes | `MineHuntManager`. Freeze sides and parameters for three private dimensions. |

In order plays each configured map once. First map three times uses the first available map. Cycle three rounds repeats the pool in order until three rounds finish. `FinaleStart` handles finals. Daily only excludes official play.

Pairings use `min(9, teams - 1)` rounds for even counts or `min(9, teams)` with one bye per round for odd counts. Preplan the first half rounded up as a rotation. Recompute the rest from records and prior opponents. A named undersized map can run batches.

DAILY support still requires the game switch, `daily.enabled`, the correct lobby and an available slot. See [free play](../02-games/04-daily-mode.md). `FormalEventMapResolverTest` and `scripts/check-docs.py` parse the seven columns directly. Keep this section free of other tables and update all columns when the catalog changes.

<a id="二十三项游戏场地与会话架构矩阵"></a>

## Arenas and sessions by game

`BoutFlow` controls bouts within one admission. The scheduler separately assigns maps and pairs across tournament rounds.

| Game | Manager and slot | VenueLayout and SubArenaPolicy | BoutFlow | Session and events | Sidebar |
| --- | --- | --- | --- | --- | --- |
| `Bingo` | `BingoManager`, `BingoSlot` / remote `RemoteWorldManager`, `RemoteBingoSlot` | `BingoVenue` / remote `RemoteClusterVenue`, `NONE` | `SingleBoutFlow` (local only) | `BingoSession`, `BingoEvents` / remote `WorkerMatchSession`, `WorkerListener` | `BingoSidebar` / remote `WorkerSidebar` |
| `ParkourTag` | `ParkourTagManager`, `ArenaSlot` | `DualTrackPairedVenue`, `NONE` | `PairedDuelBoutFlow` | `ParkourTagSession`, `ParkourTagEvents` | `ParkourTagSidebar`, pairing |
| `BattleBox` | `BattleBoxManager`, `ArenaSlot` | `PairedCopyVenue`, `NONE` | `PairedDuelBoutFlow` | `BattleBoxSession`, `BattleBoxEvents` | `BattleBoxSidebar`, pairing |
| `TNTRun` | `TNTRunManager`, `ArenaSlot` | `PartitionedGridVenue`, `PARTITIONED_GRID` | `SingleBoutFlow` | `TNTRunSession`, `TNTRunEvents` | `TNTRunSidebar`, survivors and rain timer |
| `LaserShowdown` | `LaserShowdownManager`, `ArenaSlot` | `PartitionedGridVenue`, `PARTITIONED_GRID` | `SingleBoutFlow` | `LaserShowdownSession`, `LaserShowdownEvents` | `LaserShowdownSidebar`, kills |
| `SkyWars` | `SkyIslandManager`, `ArenaSlot` | `SingleArenaVenue`, `NONE` | `SingleBoutFlow` | `SkyIslandSession`, `SkyIslandEvents` | `SkyIslandSidebar`, survivors and teams |
| `SkyBlockle` | `SkyIslandManager`, `ArenaSlot` | `SingleArenaVenue`, `NONE` | `SingleBoutFlow` | `SkyIslandSession`, `SkyIslandEvents` | `SkyIslandSidebar`, survivors and teams |
| `TGTTOS` | `TGTTOSManager`, `ArenaSlot` | `SingleArenaVenue`, `NONE` | `SingleBoutFlow` | `TGTTOSSession`, `TGTTOSEvents` | `TGTTOSSidebar`, finishers |
| `DragonEggCarnival` | `DragonEggCarnivalManager`, `DragonEggCarnivalSlot` | `SingleArenaVenue`, `NONE` | `PairedDuelBoutFlow` | `DragonEggCarnivalSession`, `DragonEggCarnivalEvents` | `DragonEggCarnivalSidebar`, scores |
| `ParkourWarrior` | `ParkourWarriorManager`, `ArenaSlot` | `MultiplexedTrackVenue`, `NONE` | `SingleBoutFlow` | `ParkourWarriorSession`, `ParkourWarriorEvents` | `ParkourWarriorSidebar`, main and side routes |
| `HotyCodyDusky` | `HotyCodyDuskyManager`, `ArenaSlot` | `PartitionedGridVenue`, `PARTITIONED_GRID` | `SingleBoutFlow` | `HotyCodyDuskySession`, `HotyCodyDuskyEvents` | `HotyCodyDuskySidebar`, wave and holder |
| `BuildMart` | `BuildMartManager`, `ArenaSlot` | `HubAndTeamPlotsVenue`, `NONE` | `SingleBoutFlow` | `BuildMartSession`, `BuildMartEvents` | `BuildMartSidebar`, stars and gold design |
| `Dodgebolt` | `DodgeboltManager`, `DodgeboltSlot` | `SingleArenaVenue`, `NONE` | `MultiBoutMatchFlow` | `DodgeboltSession`, `DodgeboltEvents` | `DodgeboltSidebar`, bout and wins |
| `AceRace` | `AceRaceManager`, `ArenaSlot` | `MultiplexedTrackVenue`, `NONE` | `SingleBoutFlow` | `AceRaceSession`, `AceRaceEvents` | `AceRaceSidebar`, laps and checkpoints |
| `RiptideRush` | `RiptideRushManager`, `RiptideRushSlot` | `ProceduralCourseVenue`, `NONE` | `MultiBoutMatchFlow` | `RiptideRushSession`, `RiptideRushEvents`, `RiptideIntroductionSession` | `RiptideRushSidebar`, progress, survivors and stages |
| `FrostbiteShowdown` | `FrostbiteManager`, `ArenaSlot` | `PartitionedGridVenue`, `PARTITIONED_GRID` | `SingleBoutFlow` | `FrostbiteSession`, `FrostbiteEvents` | `FrostbiteSidebar`, kills and freeze status |
| `FrostHunter` | `FrostHunterManager`, `ArenaSlot` | `SingleArenaVenue`, `NONE` | `SingleBoutFlow` | `FrostHunterSession`, `FrostHunterEvents` | `FrostHunterSidebar`, target, heat, survivors and ring |
| `FrostbiteConquest` | `ConquestManager`, `ArenaSlot` | `SingleArenaVenue`, `NONE` | `SingleBoutFlow` | `ConquestSession`, `ConquestEvents` | `ConquestSidebar`, score, state and round |
| `LaserBox` | `LaserBoxManager`, `ArenaSlot` | `PairedCopyVenue`, `NONE` | `PairedDuelBoutFlow` | `LaserBoxSession`, `LaserBoxEvents`, `LaserBoxIntroductionSession` | `LaserBoxSidebar`, progress and kills |
| `SulfurSoccer` | `SulfurSoccerManager`, `SulfurSoccerSlot` | `SingleArenaVenue`, `NONE` | `MultiBoutMatchFlow` | `SulfurSoccerSession`, `SulfurSoccerEvents` | `SulfurSoccerSidebar`, goals, target and state |
| `CraftingFeast` | `CraftingFeastManager`, `ArenaSlot` | `TeamLaneVenue`, `TEAM_LANE` | `SingleBoutFlow` | `CraftingFeastSession`, `CraftingFeastEvents`, `FeastLesson` | `CraftingFeastSidebar`, orders, rating and streak |
| `IAmNotARobot` | `RobotManager`, `ArenaSlot` | `TeamLaneVenue`, `TEAM_LANE` | `SingleBoutFlow` | `RobotSession`, `RobotEvents` | `RobotSidebar`, room and time |
| `MineHunt` | `MineHuntManager`, `MineHuntSlot` / remote `RemoteMineHuntSlot` | `SingleArenaVenue`, `NONE`, three match dimensions | Single elapsed timer | `MineHuntSession`, `MineHuntMatch` / remote `MineHuntWorkerRuntime` | survivors, hunter wait and elapsed time |

For MineHunt, `DailyStarts` opens preferences and `MineHuntFactionPlanner` assigns parties to two temporary sides before freezing the manifest. Local `MineHuntSession` and remote `RemoteMineHuntSlot` share `MineHuntResult` and `MineHuntReplayEngine`. `DailyMatchProgress` aggregates records. `ManagedWorldService` rotates local dimension sets. See [MineHunt options](../03-operations/01-configuration-reference.md#minehunt-options).

For local Bingo, `BingoSlot` drives `BingoSession`. Remote starts create a one-use `RemoteBingoSlot` with `MatchDriver.Remote`. Core owns roster, execution context and scoring without a local session or listeners. `WorkerMatchSession`, `BingoWorkerRuntime`, `WorkerListener`, `WorkerEvents` and `WorkerSidebar` run the match. See [remote commit and release](10-bingo-development.md#remote-commit-and-release).

## Local game structure

| Part | Ownership |
| --- | --- |
| Slot | `ArenaSlotManager<C, S>` manages persistent `ArenaSlot<C>` copies. Each holds configuration, physical ID, layout factory, `SessionFactory` and at most one active session. |
| Session | Create a new `MatchSession<C>` per start with roster, active zones and progress. Choose `MultiTeamMatchSession<C>` or `PairedMatchSession<C>`. |
| Venue | `VenueLayout` supplies boundaries, active zones, spawns and spectator positions. `SubArenaScalingPolicy` resolves zones at admission. After mount, `createVenue()` can derive geometry from the roster. |
| Flow | `SingleBoutFlow` decides a single result, `PairedDuelBoutFlow` adds opponents and `MultiBoutMatchFlow` advances successive bouts. |

Each copy has its own `GameRun`, session and timer. Even shared `MultiplexedTrackVenue` tracks isolate progress and visibility. Zones within one instance share timing and scoring. Neither `DualTrackPairedVenue` halves nor `HubAndTeamPlotsVenue` plots expose zone selection. `ArenaSlot.contributeSidebar` delegates to the current session. `<Game>Sidebar` reads that state without keeping its own copy.

1. Before activation, register hooks with `phase` and add `MechanicTrait` through `attach`. `session.attach()` includes `MatchProtectionTrait` automatically. `EventScope.protect` covers spectators, introductions, countdowns and postgame waits.
2. In `onOpen()` use `events.on`, `events.listen` or `events.onMove`. `ScopedEventRouter` shares Bukkit subscriptions by arena. Register temporary listeners through `phaseEvents(stage)` for automatic removal on exit.
3. Schedule through `RoundTasks`, `eachGameTick` or `laterInGame`. Use `guard` for asynchronous generation checks. Avoid direct Bukkit `runTask*` calls in sessions and slots.
4. Call `finishBout()` at bout end. The flow chooses another bout or settlement.

### Single-copy example

This multi-team example omits imports and packages. Split classes by responsibility in production.

```java
public final class ExampleManager extends ArenaSlotManager<ExampleConfig, ArenaSlot<ExampleConfig>> {
    private static final GameTypeEnum GAME = GameTypeEnum.Example;

    public ExampleManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GAME, this::loadMap);
    }

    private boolean loadMap(String name) {
        if (areas.containsKey(name)) return false;
        var config = new ExampleConfig(plugin, name);
        config.initializeActiveTemplate(GAME);
        if (!loadConfiguredWorld(GAME, config)) return false;
        register(name, config);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String world) {
        return loadMap(name);
    }

    @Override
    protected boolean createAreaDraft(String name, String world) {
        if (areas.containsKey(name)) return false;
        var config = new ExampleConfig(plugin, name);
        if (!createTemplateDraft(GAME, config, world)) return false;
        register(name, config);
        return true;
    }

    private void register(String name, ExampleConfig config) {
        config.setAreaName(name);
        createMapInstances(
                name, 1,
                index -> new ArenaSlot<>(
                        plugin, GAME, config, index,
                        SingleArenaVenue::from, ExampleSession::new));
    }
}

public final class ExampleSession extends MultiTeamMatchSession<ExampleConfig> {
    public ExampleSession(SessionContext<ExampleConfig> request) {
        super(request);
    }

    @Override protected void onOpen() { events.listen(new ExampleEvents(this)); }
    @Override protected void onWorldsReady() { /* Read mounted worlds here. */ }
    @Override public void prepareArena() { /* Set up the venue before the introduction. */ }
    @Override public void prepareBout(int index) { countdownToBout(index, 5); }

    @Override
    protected void onProgress(int index) {
        laterInGame(1200L, this::finishBout);
    }

    @Override protected void beforeSettlement() { /* Finalize outstanding scores. */ }
    @Override public void onSettlementStarted() { /* Restore participant state. */ }
    @Override protected void onClose() { /* Release session resources. */ }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        ExampleSidebar.contribute(this, sidebar);
    }
}

record ExampleEvents(ExampleSession session) {
    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (session.stage() != GameStageEnum.PROGRESS
                || !session.isGameplayParticipant(event.getPlayer())) return;
        // Check that the target belongs to this session before updating progress.
    }
}

public final class ExampleSidebar {
    public static void contribute(ExampleSession session, SidebarContribution sidebar) {
        sidebar.put("example.players", Integer.toString(session.participants().size()));
    }
}
```

### Movement

Confirm connection and eligibility before applying launches, knockback, speed impulses or Riptide movement. Use `MovementAuthority` methods such as `setVelocity`, `launch` and `knockback`. The platform grants limited action-specific ticks through optional `VulcanExemptionBridge`. `VulcanBotExemptionBridge` and external CCAntiCheat require server-confirmed [competition bot identity](11-engineering-constraints-and-standards.md#bots-and-performance). Usernames and team labels cannot qualify.

## Add a game

Define capacity, geometry and [reconnection rules](11-engineering-constraints-and-standards.md#reconnection-by-game) together. `FormalCapacityCheck` tests team count, largest team and total seats. `FormalMapAudit` warns at load. Automatic selection rejects undersized maps. Only an explicit registered map name permits an administrator override.

| Layout | Acceptance target | Negative tests |
| --- | --- | --- |
| Paired copies | Eight copies for 16 teams, warm then admit the batch together | Missing copy, same-tick contention, partial startup failure |
| Exclusive lanes or restaurants | 16 positions for four each | Empty lane, duplicate ID, insufficient positions |
| Partitioned grid | 64 seats across four zones with spawns and spectator points | Mechanisms in disabled zones, incorrect capacity after scaling |
| Shared map or final | 64 safe seats or both finalist limits | Low headroom, missing support, overlapping spawns |

Test [geometry](../02-games/03-map-editing.md#arena-geometry), disconnect on the death tick, disconnect while hidden, reconnect and stale requests across rounds.

1. Give games with independent commands, voting, pools and scores their own `GameTypeEnum` entry, command, layout and display mapping. Register a typed `GameModule` with reverse enum lookup. Use `manager(GameModule.ACE_RACE)` for known types and `getAreaManager(game)` for dynamic ones.
2. Choose a persistent slot and fresh sessions. Register finals in `FinaleGameRegistry`. `FormalScheduleRegistry` collects regular games. Use `GameStartRules` branch `PAIRED_COPIES` for paired batches. For special between-round preparation, follow `RiptideRushScheduleManager` hooks.
3. Add `<game_slug>/map.yml` under `core/core-games/src/main/resources/`. Keep the manager at `games/<game>/` and use `config/`, `runtime/`, `mechanics/`, `geometry/`, `model/` and `presentation/` as needed. Connect `PrepareSessionManager` and `PrepareFlowDefinition`. Collect local points without world selection. Test creation, editing, draft save, publication, rename and deletion.
4. Parse `GameStartArguments` once. Share `GameStartRules` and `GameAdmission` across manual starts, events, `TestSessionManager` and free play. Avoid duplicate count rules in commands, menus or listeners.
5. Implement the needed `spi/game/` interfaces. Options include `MatchDriver`, `SubArenaCapable`, `CustomAdmissionRules`, `FinaleGameAdapter`, `SidebarContributor`, `SpectateMenuDescriptor`, `LocatorBarProvider` and `InteractiveArenaListener`. Keep related player fields in one model. Recheck `isGameplayParticipant` in events, scans and delayed tasks.
6. Update all five resources below, the [game guide](../02-games/01-games.md), both tables above, the reconnection table, enum count assertions and [automation coverage](../06-unattended-testing/03-game-test-progress.md).
7. Test rules, invalid configuration and capacity rejection. Exercise all start modes, stop and immediate reuse. Run [development checks](../../scripts/README.md#development-checks), [admission tests](../05-validation/01-game-start-validation.md) and [lifecycle regression](../05-validation/06-lifecycle-regression.md). Clean after moving classes. Test both endpoints for shared logic.

### Resource review

Keep the managed `dont-edit-this.version` header. Register configuration names in `games.yml`, `rules.yml` and `scoreboards.yml`. Test defaults, unknown games, missing fields and sources for every native `{...}` field.

Fill `catalog.games.<PascalCase>` in `message.yml` with both names, icon material, theme color, category and description for `GameDisplayCatalog`. Use semantic keys without numeric suffixes and `ThemePalette` tags without legacy codes. Expand `%...%` once.

In `gui.yml` reference `buttons.*` with `use:` and override only differences. Write slots as `[0, 1, 2]`. Test empty and paginated votes, daily games, records, spectators and Studio. Use [local coordinates](01-development.md#coordinates). Keep schema, revision and `TemplateWorldFormat` independent.

## Copies and zone scaling

`RoundMap.copies` identifies physical copies. `RoundMap.arenas` retains raw `--arena`. At preflight and every admission, `SubArenaSupport.resolve` invokes `SubArenaScalingPolicy` and the venue's `validateSubArenas`. Store results in `SessionContext.activeSubArenas()`. `ArenaSelection` converts one-based commands to zero-based indices.

| `ArenaSelection.Mode` | Syntax | Resolution |
| --- | --- | --- |
| `AUTO` | Omit or use `--arena auto` | `NONE` selects one. `PARTITIONED_GRID` takes the first `K = clamp(ceilDiv(teams * playable, 16), 1, playable)` usable zones. Reject zero availability and preserve sparse IDs. `TEAM_LANE` assigns one lane per team in order. |
| `ALL` | `--arena all` | Validate every physical zone. Reject any without spawns. |
| `EXPLICIT` | `--arena 2,4` | Keep indices 1 and 3 in order. Reject empty entries, duplicates, out-of-range or unavailable zones. A named overflow map allows `GameStartService` to pass `capacityOverride` so `TeamLaneVenue` cycles `active[i % active.size()]`. |

With four playable zones and four players per team, activate one zone per group of up to four teams. For example, eight teams use two zones and nine use three. Full groups place 16 per active zone. Apply game minimums separately.

- `LaserArenaAssignments` shuffles pools for each team, then sorts stably by used seats. Cycle through pools to spread teammates and keep totals within one. Auto skips empty pools. All or explicit selection rejects them. Daily uses one random valid zone.
- `FrostbiteSession` sorts teams by ID and members by UUID. `FrostbiteRound` uses event round minus one or zero outside events. For incomplete teams, rotate members by round and cycle continuously across teams for at least two teams per zone. For teams of four, use GF(4) multiplication and XOR. For K of 1, 2 or 4 use `(member ^ multiply(team % 4, round)) % K`. For K of 3 use `((member ^ multiply(team % 4, round)) + team) % K`. Map back to physical IDs. Twelve full teams must stay at 16 + 16 + 16 every round.
- `CodyWave.allocate` and `StartAllocation.spread` cap basins at half the players before applying `(team + member) % K`. Shorten the prefix and retry until each has two players or one basin remains, even with `all`.
- TNTRun `assignSpawns()` rotates active towers across teams. Advance one extra tower when the running total divides evenly by tower count. Reshuffle each team's order each round.

Confine `preloadLocations()`, `inside`, bounds, supplies, fish, floors, TNT, meteors and quicksand to `activeSubArenas`. `SpectateMenu` shows active `namedSpectatorLocations()` for LaserShowdown and `spectatorArenaLocations()` elsewhere. Viewers can still fly freely.

Use `ArenaSlotManager` as the only copy index. Reuse `loadTemplateDefinitions`, `createMapInstances`, `registerMapInstances`, `resizeMapInstances`, `getArea`, `getMapInstances`, `getRuntimeInstances` and `onAreaDetached`. `GameMapLifecycle` exposes readiness through `GameManager.whenInitialMapsLoaded()`. Connect Studio through `MapSetupTarget`, `TemplateEditorTarget`, `StudioInspectorGui`, `StudioGeometry`, `StudioReplication`, `MapSettingsTab` and `PrepareWrites`. Drafts stay isolated.

With two independent AceRace copies, Blue can take copy 1 after Red reserves copy 2.

```text
/cc event start acerace trial Red --arena 2
/cc game start acerace auto Blue
```

In LaserShowdown, `--arena 2,4` occupies one instance with two active zones. Another start cannot claim it through `--arena 1`.

## Concurrent tutorials

`GamePreparation.startIntroduction()` and rejoin recovery teleport first. Confirm arrival before mode and equipment changes so WorldGuard lobby exit cannot override state. If teleport fails, leave lobby state intact.

| Entry | Space and isolation |
| --- | --- |
| `FeastLesson` | Team restaurant within the current session without official scoring |
| `RiptideIntroductionRun` | Separate template with shared notifications and no extra match |
| `LaserBoxIntroductionRun` | Four shared lanes across up to eight pairs through `LaserBoxIntroductionSession` |

Share lane loads and spawn occupancy across LaserBox sessions. Confine attacker and target checks, reloads, cooldowns and cleanup to each pair's `participants()`. Test eight pairs simultaneously, one early exit and immediate reuse.

## Introduction format

`config/rules.yml` has `titles`, `voting`, `schedule` and `games`. Titles take 1 to 10 Unicode code points. Each of `goal`, `play`, `score` and `tips` needs one to four plain lines of 1 to 30 code points. Reject outer whitespace, controls, colors and decorative lines. Each nonempty announcement group requires `<accent>`. Both groups are mandatory. Put next-round text in `schedule.next-round-soon`. `GameIntroductions` applies `schedule.border`.

This excerpt goes under the managed header.

```yaml
games:
  AceRace:
    goal: ["Finish as fast as you can."]
    play: ["Pass checkpoints in order."]
    score: ["Place higher for more points."]
    tips: ["Return to any missed gate."]
    announcement:
      introduction: ['<accent>AceRace <primary>Follow the checkpoints.']
      points: ['<accent>Score <primary>Finish position sets points.']
```

After the palette loads, `ConfigurationManager` validates the whole file with `GameIntroductions`. `GameIntroductionsTest` covers unknown keys, missing or extra sections, blank and overlong lines. Keep copy outside `map.yml`. Remote starts freeze introductions in the manifest.

## Implementation examples

### Sky islands, gathering and crafting

`GameModule.SKY_WARS` and `GameModule.SKY_BLOCKLE` create separate `SkyIslandManager` instances with distinct directories, pools, scoring and introductions. Share `SkyIslandSession` and geometry. Read differences from `SkyIslandRules` and map configuration, never names. `SkyIslandBoundaryRules` computes vertical limits and radius from the same remaining seconds for warnings, damage, `SkyIslandBorder` particles and sidebars. `SkyBlockleMounts` resolves harness colors. Test lowercase and underscores.

Before mount, `FeastVanillaRecipes.validate` derives reachable recipes from resources, barrels and stations. Prefer Paper's `data/minecraft/loot_table/blocks/` tables and use fallback rules only if missing. After mount, `validateMounted` inspects actual blocks and heights. `BuildMartResources` manages zones and pads per match. Harvest updates the last tick only. Refill once after 400 idle ticks.

`RiptideNotices` closes puzzle previews for competitors and spectators before side walls and clears expired shield hints. Track puzzles per player and stops per plan. Follow [IAmNotARobot maps](../02-games/03-map-editing.md#iamnotarobot-maps). Release events and work queues after registration failure, failed submission or unload.

### Racing and cross-round records

`AceRacePresentation` and `RacerProximity` scan the longer horizontal axis for same-world players within eight blocks. Reuse bitsets for incremental visibility. Only the initiator sees Riptide acceleration effects. `AceRaceCourseLoader` and `ParkourCourseLoader` align editor and runtime checkpoint ordering. `RaceCompletion` considers current entrants and excludes offline daily players. An entirely offline field cannot finish normally. `ParkourTally` computes main, branch and star results.

`AceRaceEditorPreview` owns jobs, display entities and source line numbers. Accept clicks only from the current editor's entities. Clean up on connection replacement, same-name rebuild and reentrant refresh. Publish one immutable `AceRaceCourse` after construction. `AceRaceLaunchPads` separates pending launches from flight allowance. Leaving a pad cancels only the request. Boosts and Riptide release allowance. Landing, world change, death, finish and exit clear both.

`LaserRoundPlayer` and `LaserShowdownScores` supply points, live standings and daily records. See [weapons](../03-reference/02-laser-weapons.md). Event registration owns LaserBox preferences and `ParkourTagRotation` quotas. Manual, test and daily games keep their own state. Before starting, ensure each team's remaining quota covers all rounds. Deduct after both chasers confirm. HotyCodyDusky tracks holders per basin and awards survival and ties globally.

## DAILY integration

`DailyTeamAllocator` searches party sizes for balanced teams. LaserShowdown parties queue and leave together but compete individually. `DailyStarts` identifies requests, `DailyTeams` owns temporary teams, `DailyLobbyDisplay` publishes snapshots and `DailySession` owns disconnect timers and settlement flags. Reject stale callbacks. Dequeue whole original entries after acquiring a slot. On failure retain order and free only the temporary teams created for the attempt.

1. Register an adapter factory and minimum group count in `DailyGameRegistry`. Bind only plugin and game at construction. Resolve available arenas at start. `DailyGameSettings` reads `games.<PascalCase>.daily` in `config/games.yml`. Gate availability with `daily.enabled`.
2. Define player range, team cap, count and countdown in `DailyRules`. Validate groups and selected players separately. AceRace and ParkourWarrior allow solos. LaserShowdown and MineHunt allow one group with two players. Other adapters require two groups.
3. Share `GameAdmission.isDailyCandidate` across `DailyGameAdapter.availableSlots` and `start` before game-specific zone and capacity checks. Recheck `DailyGameAdapter.Attempt` around async work. Canceled requests must clean up late instances. Never borrow official teams.
4. Connect `DailySession`, `DailyMatchProgress`, menus, PAPI and [daily records](08-data-and-delivery.md#daily-records). For new metrics cover schema migration, rename merges, web snapshots and retries.
