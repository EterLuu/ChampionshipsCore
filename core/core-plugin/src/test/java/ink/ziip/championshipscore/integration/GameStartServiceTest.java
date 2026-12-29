package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertSame;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.team.*;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.GameAdmission;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.manager.ScopedEventRouter;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.GameStartArguments;
import ink.ziip.championshipscore.core.game.start.GameStartRules;
import ink.ziip.championshipscore.core.game.start.GameStartService;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.game.start.StartTargets;
import ink.ziip.championshipscore.core.schedule.FormalEventMapResolver;
import ink.ziip.championshipscore.core.schedule.FormalSchedule;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.games.acerace.AceRaceManager;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.acerace.runtime.AceRaceSession;
import ink.ziip.championshipscore.games.bingo.BingoManager;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.runtime.BingoSlot;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.frostbite.FrostbiteManager;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.prepare.PrepareFixture;
import ink.ziip.championshipscore.games.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.riptiderush.RiptideRushManager;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideRushSlot;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

@org.junit.jupiter.api.extension.ExtendWith(
        ink.ziip.championshipscore.core.config.ConfigurationStateExtension.class)
class GameStartServiceTest {
    @org.junit.jupiter.api.io.TempDir static java.io.File pluginDirectory;
    private final StartTargets targets = new StartTargets(slot -> true);

    @org.junit.jupiter.api.BeforeEach
    void enableGameTestsForFixture() {
        ink.ziip.championshipscore.core.config.CCConfig.TEST_ENABLED = true;
    }

    @org.junit.jupiter.api.Test
    void disabledTestsCannotBypassTheSessionThroughTheSharedStartSurface() {
        ink.ziip.championshipscore.core.config.CCConfig.TEST_ENABLED = false;
        var service = new GameStartService(null);
        for (var mode : List.of(GameRunMode.TEST, GameRunMode.TEST_EVENT)) {
            var result =
                    service.startManual(
                                    new GameStartArguments(
                                            GameTypeEnum.Bingo,
                                            "bingo",
                                            List.of(),
                                            ArenaSelection.all()),
                                    mode,
                                    List.of())
                            .toCompletableFuture()
                            .join();
            assertFalse(result.started());
            assertTrue(result.detail().contains("disabled"));
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = GameRunMode.class,
            names = {"GAME", "EVENT", "DAILY"})
    void disabledTestGatePreservesProductionStartModes(GameRunMode mode) throws Exception {
        ink.ziip.championshipscore.core.config.CCConfig.TEST_ENABLED = false;
        withFixture(
                GameTypeEnum.TNTRun,
                f -> {
                    var arguments =
                            GameStartArguments.parse(
                                    new String[] {"tntrun", "CHOSEN", "#2", "team-1"}, false);
                    var result =
                            new GameStartService(f.plugin)
                                    .startManual(arguments, mode)
                                    .toCompletableFuture()
                                    .join();
                    assertTrue(result.started(), result.detail());
                    assertEquals(mode, f.manager.mode);
                    assertEquals(List.of(f.teams.get(1), f.teams.get(0)), f.manager.requested);
                });
    }

    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void manualGamesCarryTheChosenMapAndMineHuntRejectsManualLaunch(GameTypeEnum game)
            throws Exception {
        withFixture(
                game,
                ink.ziip.championshipscore.core.finale.FinaleGameRegistry.isRegistered(game)
                        ? Set.of(new UUID(1, 1), new UUID(2, 1))
                        : Set.of(),
                f -> {
                    String arena =
                            (game == GameTypeEnum.IAmNotARobot
                                            || game == GameTypeEnum.CraftingFeast)
                                    ? "3,1"
                                    : GameStartRules.internalArenas(game) ? "3" : "1";
                    var arguments =
                            GameStartArguments.parse(
                                    new String[] {
                                        game.commandName(),
                                        "CHOSEN",
                                        "#2",
                                        "team-1",
                                        "--arena",
                                        arena
                                    },
                                    false);
                    var result =
                            new GameStartService(f.plugin)
                                    .startManual(arguments)
                                    .toCompletableFuture()
                                    .join();
                    if (game == GameTypeEnum.MineHunt) {
                        assertFalse(result.started());
                        return;
                    }
                    assertTrue(result.started(), result.detail());
                    assertEquals("Chosen", f.manager.map);
                    assertEquals(List.of(f.teams.get(1), f.teams.get(0)), f.manager.requested);
                    assertFalse(f.manager.requested.contains(f.teams.get(2)));
                    assertEquals(GameRunMode.GAME, f.manager.mode);
                    if (GameStartRules.internalArenas(game))
                        assertEquals(
                                (game == GameTypeEnum.IAmNotARobot
                                                || game == GameTypeEnum.CraftingFeast)
                                        ? List.of(2, 0)
                                        : List.of(2),
                                f.manager.selection.resolve(4));
                    assertEquals(List.of(0, 1, 2, 3), f.area.getSelectedArenaIndices(4));
                });
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"Dodgebolt", "DragonEggCarnival", "SulfurSoccer"})
    void championshipFinalsRejectMissingPlayersBeforeDispatch(GameTypeEnum game) throws Exception {
        withFixture(
                game,
                Set.of(new UUID(1, 1)),
                f -> {
                    var arguments =
                            GameStartArguments.parse(
                                    new String[] {game.commandName(), "Chosen", "#1", "#2"}, false);
                    var service = new GameStartService(f.plugin);
                    var result = service.startManual(arguments).toCompletableFuture().join();
                    assertFalse(result.started());
                    assertTrue(result.detail().contains("team-1：1/1，team-2：0/1"), result.detail());
                    assertNull(f.manager.requested);
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> service.resolveEventTeams(arguments));
                    assertEquals(
                            List.of(f.teams.get(0), f.teams.get(1)),
                            service.resolveTeamSelection(arguments));
                });
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"CraftingFeast", "IAmNotARobot"})
    void onlyExplicitMapsMayShareAnUndersizedLaneSelection(GameTypeEnum game) throws Exception {
        withFixture(
                game,
                f -> {
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    var insufficient =
                            GameStartArguments.parse(
                                    new String[] {
                                        game.commandName(), "Chosen", "#2", "team-1", "--arena", "3"
                                    },
                                    true);
                    assertThrows(
                            IllegalArgumentException.class,
                            () ->
                                    new GameStartService(f.plugin)
                                            .planMap(
                                                    game,
                                                    "Chosen",
                                                    f.teams,
                                                    insufficient.arenas()));
                    var warnings = new java.util.ArrayList<String>();
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(insufficient, warnings::add));
                    assertEquals(1, warnings.size());
                    assertTrue(
                            schedule.selection(game)
                                    .rounds()
                                    .getFirst()
                                    .arenas()
                                    .capacityOverride());
                    schedule.endGameSchedule(game);

                    var enough =
                            GameStartArguments.parse(
                                    new String[] {
                                        game.commandName(),
                                        "Chosen",
                                        "#2",
                                        "team-1",
                                        "--arena",
                                        "3,1"
                                    },
                                    true);
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(enough));
                    var target = schedule.selection(game).rounds().getFirst();
                    assertEquals(List.of(2, 0), target.arenas().indices());
                    assertEquals(List.of(0), target.copies().indices());
                    assertTrue(schedule.reservesCopy(game, "Chosen", 0));
                    assertFalse(schedule.reservesCopy(game, "Chosen", 2));
                });
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"Dodgebolt", "DragonEggCarnival", "SulfurSoccer"},
            mode = EnumSource.Mode.EXCLUDE)
    void formalSelectionPersistsAndInvalidSubarenaNeverDispatches(GameTypeEnum game)
            throws Exception {
        withFixture(
                game,
                f -> {
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    var arguments =
                            GameStartArguments.parse(
                                    new String[] {game.commandName(), "Chosen", "#2", "team-1"},
                                    true);
                    if (game == GameTypeEnum.MineHunt) {
                        assertEquals(
                                ScheduleManager.EventAction.UNSUPPORTED,
                                schedule.startOrStopFormalEvent(arguments));
                        assertFalse(schedule.supportsFormalEvent(game));
                        return;
                    }
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(arguments));
                    assertEquals(
                            List.of(f.teams.get(1), f.teams.get(0)),
                            schedule.participatingTeams(game));
                    assertEquals(
                            Set.of("Chosen"),
                            Set.copyOf(
                                    schedule.selection(game).rounds().stream()
                                            .map(RoundMap::name)
                                            .toList()));
                    assertTrue(schedule.usesMap(game, "Chosen"));
                    schedule.endGameSchedule(game);
                    assertFalse(schedule.usesMap(game, "Chosen"));
                    assertNull(schedule.selection(game));
                    var invalid =
                            GameStartArguments.parse(
                                    new String[] {
                                        game.commandName(),
                                        "Chosen",
                                        "#2",
                                        "team-1",
                                        "--arena",
                                        "99"
                                    },
                                    true);
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> schedule.startOrStopFormalEvent(invalid));
                    assertNull(schedule.selection(game));
                    assertEquals(1, schedule.dispatches);
                });
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {
                "LaserShowdown",
                "TNTRun",
                "BattleBox",
                "ParkourTag",
                "LaserBox",
                "FrostbiteShowdown",
                "FrostbiteConquest",
                "FrostHunter",
                "HotyCodyDusky",
                "RiptideRush"
            })
    void unusedMapsCannotBlockTheScheduledRounds(GameTypeEnum game) throws Exception {
        withFixture(
                game,
                f -> {
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    var config =
                            mapPool(
                                    f.plugin,
                                    game,
                                    List.of("chosen", "Chosen", "CHOSEN", "unpublished"));
                    var args = twoTeamEvent(game);
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(args));
                    config.set(
                            "games." + game.configurationName() + ".formal-maps", List.of("other"));
                    f.plugin
                            .getConfigurationManager()
                            .getGamesConfig()
                            .loadFromConfiguration(config);
                    var expected =
                            GameStartRules.topology(game) == GameStartRules.Topology.PAIRED_COPIES
                                    ? 1
                                    : 3;
                    assertEquals(
                            Collections.nCopies(expected, "Chosen"),
                            schedule.selection(game).rounds().stream()
                                    .map(RoundMap::name)
                                    .toList());
                    assertTrue(schedule.usesMap(game, "Chosen"));
                    assertFalse(schedule.usesMap(game, "unpublished"));
                    assertFalse(schedule.usesMap(game, "other"));
                    assertEquals(1, schedule.dispatches);
                });
    }

    @org.junit.jupiter.api.Test
    void anUnreadyMapStillBlocksTheRoundInWhichItWillBePlayed() throws Exception {
        var game = GameTypeEnum.SkyWars;
        withFixture(
                game,
                f -> {
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    mapPool(f.plugin, game, List.of("chosen", "unpublished"));
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> schedule.startOrStopFormalEvent(twoTeamEvent(game)));
                    assertEquals(0, schedule.dispatches);
                });
    }

    @org.junit.jupiter.api.Test
    void laserBoxChoosesOneViableAutomaticMapButNeverSubstitutesAConfiguredMap() throws Exception {
        var game = GameTypeEnum.LaserBox;
        withFixture(
                game,
                f -> {
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    var maps = (Maps) f.manager.getAreaManager(game);
                    maps.register("A_locked", allocate(RiptideRushSlot.class));
                    mapPool(f.plugin, game, List.of("A_locked", "Chosen"));
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> schedule.startOrStopFormalEvent(twoTeamEvent(game)));
                    assertEquals(0, schedule.dispatches);
                    mapPool(f.plugin, game, List.of());
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(twoTeamEvent(game)));
                    assertEquals(
                            List.of("Chosen"),
                            schedule.selection(game).rounds().stream()
                                    .map(RoundMap::name)
                                    .toList());
                });
    }

    private static GameStartArguments twoTeamEvent(GameTypeEnum game) {
        return new GameStartArguments(
                game, null, List.of("team-1", "team-2"), ArenaSelection.all());
    }

    private static YamlConfiguration mapPool(
            ChampionshipsCore plugin, GameTypeEnum game, List<String> pool) throws Exception {
        var config = new ConfigurationManager(plugin);
        var document = ink.ziip.championshipscore.support.BundledYaml.load("games.yml");
        document.set("games." + game.configurationName() + ".formal-maps", pool);
        config.getGamesConfig().loadFromConfiguration(document);
        set(plugin, "configurationManager", config);
        return document;
    }

    private static List<ArenaSlot<BaseGameConfig>> raceCopies(Fixture f) throws Exception {
        var game = GameTypeEnum.AceRace;
        ArenaSlot<BaseGameConfig> first = allocate(ArenaSlot.class);
        ArenaSlot<BaseGameConfig> second = allocate(ArenaSlot.class);
        for (var copy : List.of(first, second)) {
            set(copy, "gameStageEnum", GameStageEnum.WAITING);
            set(copy, "gameConfig", new AceRaceConfig(f.plugin, "Chosen"));
            set(copy.getGameConfig(), "startSpawnPoint", testSpawns().getFirst());
            set(copy, "gameTypeEnum", game);
            set(copy, "copyIndex", copy == first ? 0 : 1);
        }
        ((Maps) f.manager.getAreaManager(game)).registerCopies(first, second);
        return List.of(first, second);
    }

    @Test
    void anAutomaticEventDoesNotSwitchToAnEarlierCopyWhenItBecomesIdle() throws Exception {
        var game = GameTypeEnum.AceRace;
        withFixture(
                game,
                f -> {
                    var copies = raceCopies(f);
                    var first = copies.getFirst();
                    var second = copies.getLast();
                    set(first, "gameStageEnum", GameStageEnum.PROGRESS);
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    var event =
                            GameStartArguments.parse(
                                    new String[] {"acerace", "Chosen", "team-1"}, true);
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(event));
                    set(first, "gameStageEnum", GameStageEnum.WAITING);
                    var target = schedule.selection(game).rounds().getFirst();
                    assertEquals(List.of(1), target.copies().indices());
                    for (var mode : GameRunMode.values()) {
                        var policy = f.manager.admission().targets(mode);
                        assertEquals(
                                List.of(first), policy.copies(copies, ArenaSelection.all(), 1));
                        if (mode == GameRunMode.EVENT)
                            assertEquals(
                                    List.of(second), policy.copies(copies, target.copies(), 1));
                        else
                            assertThrows(
                                    IllegalArgumentException.class,
                                    () -> policy.copies(copies, target.copies(), 1));
                    }
                    assertTrue(
                            f.manager
                                    .admission()
                                    .startEventRound(game, target, true)
                                    .toCompletableFuture()
                                    .join());
                    assertSame(second, f.manager.selected);
                });
    }

    @Test
    void anAcceptedEventKeepsItsExactCopyWhileTheOtherRemainsAvailable() throws Exception {
        var game = GameTypeEnum.AceRace;
        withFixture(
                game,
                f -> {
                    var copies = raceCopies(f);
                    var first = copies.getFirst();
                    var second = copies.getLast();
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    var event =
                            GameStartArguments.parse(
                                    new String[] {"acerace", "Chosen", "team-1", "--arena", "1"},
                                    true);
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(event));
                    var service = new GameStartService(f.plugin);
                    var firstOnly =
                            GameStartArguments.parse(
                                    new String[] {"acerace", "Chosen", "team-2", "--arena", "1"},
                                    false);
                    var other =
                            GameStartArguments.parse(
                                    new String[] {"acerace", "Chosen", "team-2"}, false);
                    var blocked = service.startManual(firstOnly).toCompletableFuture().join();
                    assertFalse(blocked.started());
                    assertEquals("正式赛已预留副本：1", blocked.detail());
                    assertTrue(service.startManual(other).toCompletableFuture().join().started());
                    assertSame(second, f.manager.selected);
                    schedule.endGameSchedule(game);
                    assertTrue(
                            service.startManual(firstOnly).toCompletableFuture().join().started());
                    assertSame(first, f.manager.selected);
                });
    }

    @Test
    void beforeAdmissionAnEventProtectsItsTeamsAndPlayersWithoutClaimingAnArea() throws Exception {
        var game = GameTypeEnum.AceRace;
        withFixture(
                game,
                f -> {
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    var request =
                            GameStartArguments.parse(
                                    new String[] {"acerace", "Chosen", "team-1", "team-2"}, true);
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(request));
                    var seats = schedule.participatingTeams(game);
                    var player = seats.getFirst().getMembers().iterator().next();
                    var temporary = new RosterTeam(-1, "team-1", Set.of(player));
                    var other = List.of(f.teams.get(2));
                    var admission = f.manager.admission();
                    assertNull(f.manager.getBasePlayerArea(player));
                    assertNull(f.manager.getTeamCurrentArea(seats.getFirst()));
                    assertNull(admission.validateTeams(game, seats, true, GameRunMode.EVENT));
                    assertNull(
                            admission.validateTeams(
                                    GameTypeEnum.SkyWars, other, true, GameRunMode.EVENT));
                    assertNotNull(
                            admission.validateTeams(
                                    GameTypeEnum.SkyWars, seats, true, GameRunMode.EVENT));
                    assertNotNull(admission.validateTeams(game, seats, false, GameRunMode.GAME));
                    assertNotNull(
                            admission.validateTeams(
                                    game, List.of(temporary), false, GameRunMode.DAILY));
                    assertNotNull(
                            admission.validateTeams(
                                    game, List.of(temporary), false, GameRunMode.TEST_EVENT));
                    assertTrue(f.manager.hasGameAssignment(player));
                    assertTrue(f.manager.isTeamInUse(seats.getFirst()));
                    assertFalse(f.manager.isTeamInUse(other.getFirst()));
                    assertFalse(f.manager.isTeamInUse(temporary));
                    schedule.endGameSchedule(game);
                    assertFalse(f.manager.isTeamInUse(seats.getFirst()));
                    assertFalse(f.manager.hasParticipantAssignment(player));
                    assertNull(admission.validateTeams(game, seats, false, GameRunMode.GAME));
                    assertNull(
                            admission.validateTeams(
                                    game, List.of(temporary), false, GameRunMode.DAILY));
                });
    }

    @Test
    void registeredFishMapOutsideTheFormalPoolCanStillStartManually() throws Exception {
        var game = GameTypeEnum.HotyCodyDusky;
        withFixture(
                game,
                f -> {
                    var schedule = new RecordingSchedule(f.plugin, game);
                    set(f.plugin, "scheduleManager", schedule);
                    var config =
                            f.plugin.getConfigurationManager().getGamesConfig().getConfiguration();
                    config.set("games.HotyCodyDusky.formal-maps", List.of("trial_zone"));
                    f.plugin
                            .getConfigurationManager()
                            .getGamesConfig()
                            .loadFromConfiguration(config);
                    var arguments =
                            GameStartArguments.parse(
                                    new String[] {game.commandName(), "Chosen", "#2", "team-1"},
                                    true);
                    assertEquals(
                            List.of("trial_zone"), FormalEventMapResolver.maps(f.plugin, game));
                    assertEquals(
                            List.of("Chosen"),
                            FormalEventMapResolver.selectableMaps(f.plugin, game));
                    assertEquals(
                            ScheduleManager.EventAction.STARTED,
                            schedule.startOrStopFormalEvent(arguments));
                    schedule.endGameSchedule(game);
                    assertTrue(
                            new GameStartService(f.plugin)
                                    .startManual(arguments)
                                    .toCompletableFuture()
                                    .join()
                                    .started());
                    config.set("games.HotyCodyDusky.formal-maps", List.of());
                    f.plugin
                            .getConfigurationManager()
                            .getGamesConfig()
                            .loadFromConfiguration(config);
                    assertEquals(List.of("Chosen"), FormalEventMapResolver.maps(f.plugin, game));
                });
    }

    @Test
    void bingoExecutionFailureReturnsACompletedRejection() throws Exception {
        withFixture(
                GameTypeEnum.Bingo,
                f -> {
                    f.manager.failBingo = true;
                    var result =
                            new GameStartService(f.plugin)
                                    .startManual(
                                            GameStartArguments.parse(
                                                    new String[] {"bingo", "Chosen", "#1", "#2"},
                                                    false))
                                    .toCompletableFuture()
                                    .join();
                    assertFalse(result.started());
                    assertTrue(result.detail().contains("失败"));
                });
    }

    private static final String ROSTER_MAP = "sample_a";
    private static final UUID ADMIN = new UUID(0, 1);
    private static final UUID RED_ONLINE = new UUID(1, 1);
    private static final UUID RED_OFFLINE = new UUID(1, 2);
    private static final UUID BLUE_ONLINE = new UUID(2, 1);
    private static final UUID BLUE_OFFLINE = new UUID(2, 2);
    private static final Set<UUID> ROSTER =
            Set.of(RED_ONLINE, RED_OFFLINE, BLUE_ONLINE, BLUE_OFFLINE);

    /**
     * Uses the real {@link GameManager} admission path: outsiders are rejected before any match
     * ownership changes and {@code all} enrolls every team member, including offline ones.
     */
    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"FrostbiteShowdown", "RiptideRush", "AceRace"})
    void allTeamsStartEnrollsOfflineMembersAndRejectsOutsiders(GameTypeEnum game) throws Exception {
        Field serverField = field(Bukkit.class, "server");
        Object previousServer = serverField.get(null);
        try {
            Map<UUID, Player> online =
                    Map.of(RED_ONLINE, player(RED_ONLINE), BLUE_ONLINE, player(BLUE_ONLINE));
            BukkitTask task = proxy(BukkitTask.class, (p, m, a) -> null);
            BukkitScheduler scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (m.getName().equals("runTask")) return task;
                                throw new AssertionError(
                                        "Unexpected scheduler call: " + m.getName());
                            });
            serverField.set(
                    null,
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getPlayer" -> online.get(a[0]);
                                        case "getPluginManager" ->
                                                proxy(
                                                        org.bukkit.plugin.PluginManager.class,
                                                        (p2, m2, a2) -> null);
                                        case "getWorld" -> null;
                                        case "isPrimaryThread" -> false;
                                        case "getScheduler" -> scheduler;
                                        default ->
                                                throw new AssertionError(
                                                        "Unexpected server call: " + m.getName());
                                    }));

            ChampionshipsCore plugin = allocate(ChampionshipsCore.class);
            set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
            set(plugin, "server", serverField.get(null));
            set(
                    plugin,
                    "pluginMeta",
                    proxy(
                            io.papermc.paper.plugin.configuration.PluginMeta.class,
                            (p, m, a) -> "championshipscore"));
            GameManager manager = allocate(GameManager.class);
            set(manager, "plugin", plugin);
            set(manager, "enabledGames", Set.of(game));
            new ParticipantFixture(manager);
            set(plugin, "gameManager", manager);
            set(plugin, "visibilityManager", new PlayerVisibilityManager(plugin));

            ChampionshipTeam red = new RosterTeam(1, "red", Set.of(RED_ONLINE, RED_OFFLINE));
            ChampionshipTeam blue = new RosterTeam(2, "blue", Set.of(BLUE_ONLINE, BLUE_OFFLINE));
            TeamManager teamManager = allocate(TeamManager.class);
            set(
                    teamManager,
                    "cachedTeams",
                    new ConcurrentHashMap<>(Map.of("red", red, "blue", blue)));
            set(teamManager, "pendingTeamIds", Set.of());
            set(plugin, "teamManager", teamManager);

            BaseGameConfig config =
                    switch (game) {
                        case FrostbiteShowdown -> new FrostbiteConfig(plugin, ROSTER_MAP);
                        case RiptideRush -> new RiptideRushConfig(plugin, ROSTER_MAP);
                        case AceRace -> new AceRaceConfig(plugin, ROSTER_MAP);
                        default -> throw new AssertionError(game);
                    };
            set(config, "preparePublished", true);
            set(config, "prepareDirty", false);
            ArenaSlot<?> area =
                    switch (game) {
                        case FrostbiteShowdown ->
                                new FrostbiteManager(plugin).createSlot((FrostbiteConfig) config);
                        case RiptideRush -> new RiptideRushSlot(plugin, (RiptideRushConfig) config);
                        case AceRace ->
                                new ArenaSlot<>(
                                        plugin, game, (AceRaceConfig) config, AceRaceSession::new);
                        default -> throw new AssertionError(game);
                    };
            set(area, "plugin", plugin);
            set(area, "scheduler", scheduler);
            set(area, "gameConfig", config);
            set(area, "gameTypeEnum", game);
            set(area, "gameStageEnum", GameStageEnum.WAITING);
            set(area, "mapLifecycle", null);
            set(manager, "eventRouter", new ScopedEventRouter(plugin, manager.presence()));
            ArenaSlotManager<?, ?> gameAreas =
                    switch (game) {
                        case FrostbiteShowdown -> new FrostbiteManager(plugin);
                        case RiptideRush -> new RiptideRushManager(plugin);
                        case AceRace -> new AceRaceManager(plugin);
                        default -> throw new AssertionError(game);
                    };
            if (game == GameTypeEnum.AceRace)
                set(
                        gameAreas,
                        "instancesByMap",
                        new ConcurrentHashMap<>(Map.of(ROSTER_MAP, List.of(area))));
            @SuppressWarnings("unchecked")
            Map<String, ArenaSlot<?>> maps =
                    (Map<String, ArenaSlot<?>>)
                            field(ArenaSlotManager.class, "areas").get(gameAreas);
            maps.put(ROSTER_MAP, area);
            set(manager, "areaManagers", Map.of(game, gameAreas));
            PrepareSessionManager prepare = PrepareFixture.create();
            set(prepare, "plugin", plugin);
            set(prepare, "mapLocks", Map.of());
            set(plugin, "prepareSessionManager", prepare);

            // Reject outsiders before detaching spectators or changing any match ownership.
            ink.ziip.championshipscore.core.game.spectate.SpectatorFixture.assign(
                    manager, ADMIN, area);
            assertFalse(area.tryStartGame(List.of(red, blue), List.of(ADMIN)));
            assertFalse(area.tryStartGame(List.of(red, blue), List.of(RED_ONLINE, ADMIN)));
            assertEquals(GameStageEnum.WAITING, area.getGameStageEnum());
            assertTrue(area.getParticipantUniqueIds().isEmpty());
            assertNull(manager.getBasePlayerArea(ADMIN));
            assertSame(area, manager.getPlayerSpectatorStatus(ADMIN));

            var result =
                    new GameStartService(plugin)
                            .startManual(
                                    GameStartArguments.parse(
                                            new String[] {game.commandName(), ROSTER_MAP, "all"},
                                            false))
                            .toCompletableFuture()
                            .join();
            assertTrue(result.started(), result.detail());
            assertEquals(GameStageEnum.LOADING, area.getGameStageEnum());
            assertEquals(ROSTER, Set.copyOf(area.getParticipantUniqueIds()));
            assertEquals(Set.of(red, blue), Set.copyOf(area.getGameTeams()));
            for (UUID id : ROSTER) assertSame(area, manager.getBasePlayerArea(id));
            assertNull(manager.getBasePlayerArea(ADMIN));
            assertSame(area, manager.getPlayerSpectatorStatus(ADMIN));
        } finally {
            serverField.set(null, previousServer);
        }
    }

    private static Player player(UUID id) {
        return proxy(
                Player.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> id;
                            case "isOnline" -> true;
                            case "sendMessage" -> null;
                            default ->
                                    throw new AssertionError(
                                            "Unexpected player call: " + m.getName());
                        });
    }

    private static final class RosterTeam extends ChampionshipTeam {
        RosterTeam(int id, String name, Set<UUID> members) {
            super(id, name, name, "#FFFFFF", members, null);
        }
    }

    private record Fixture(
            ChampionshipsCore plugin,
            RecordingManager manager,
            ArenaSlot<?> area,
            List<ChampionshipTeam> teams) {}

    @Test
    void remoteBingoStartReadsPublishedConfigWithoutALocalArea() throws Exception {
        withFixture(
                GameTypeEnum.Bingo,
                f -> {
                    var config = registerRemote(f);
                    var prepare = PrepareFixture.create();
                    set(prepare, "plugin", f.plugin);
                    set(prepare, "mapLocks", Map.of());
                    set(config, "preparePublished", true);
                    set(config, "prepareDirty", false);
                    assertTrue(prepare.canStart(GameTypeEnum.Bingo, "Chosen"));
                    assertFalse(prepare.canStart(GameTypeEnum.Bingo, "missing"));
                    set(config, "prepareDirty", true);
                    assertFalse(prepare.canStart(GameTypeEnum.Bingo, "Chosen"));
                    set(config, "prepareDirty", false);
                    set(config, "preparePublished", false);
                    assertFalse(prepare.canStart(GameTypeEnum.Bingo, "Chosen"));
                    set(config, "preparePublished", true);
                    set(
                            prepare,
                            "mapLocks",
                            Map.of(GameTypeEnum.Bingo.name() + "\u0000chosen", UUID.randomUUID()));
                    assertFalse(prepare.canStart(GameTypeEnum.Bingo, "Chosen"));
                });
    }

    @ParameterizedTest
    @EnumSource(GameRunMode.class)
    void unpublishedRemoteBingoIsAdmittedOnlyForTests(GameRunMode mode) throws Exception {
        withFixture(
                GameTypeEnum.Bingo,
                f -> {
                    var prepare = allocate(UnreadyPrepare.class);
                    set(prepare, "plugin", f.plugin);
                    set(f.plugin, "prepareSessionManager", prepare);
                    registerRemote(f);
                    var arguments =
                            GameStartArguments.parse(
                                    new String[] {"bingo", "Chosen", "#1", "#2"}, false);
                    var service = new GameStartService(f.plugin);
                    boolean test = mode == GameRunMode.TEST || mode == GameRunMode.TEST_EVENT;
                    assertEquals(
                            test,
                            service.startManual(arguments, mode)
                                    .toCompletableFuture()
                                    .join()
                                    .started());
                    assertEquals(test ? "Chosen" : null, f.manager.map);
                    assertThrows(
                            IllegalArgumentException.class,
                            () ->
                                    service.planMap(
                                            GameTypeEnum.Bingo,
                                            "Chosen",
                                            f.teams.subList(0, 2),
                                            ArenaSelection.all()));
                    // Auto map selection must use the same gate as an explicit map.
                    assertEquals(
                            test,
                            service.startManual(
                                            GameStartArguments.parse(
                                                    new String[] {"bingo", "auto", "#1", "#2"},
                                                    false),
                                            mode)
                                    .toCompletableFuture()
                                    .join()
                                    .started());
                });
    }

    @ParameterizedTest
    @EnumSource(GameRunMode.class)
    void unpublishedLocalBingoIsRejectedInEveryMode(GameRunMode mode) throws Exception {
        withFixture(
                GameTypeEnum.Bingo,
                f -> {
                    var prepare = allocate(UnreadyPrepare.class);
                    set(prepare, "plugin", f.plugin);
                    set(f.plugin, "prepareSessionManager", prepare);
                    var result =
                            new GameStartService(f.plugin)
                                    .startManual(
                                            GameStartArguments.parse(
                                                    new String[] {"bingo", "Chosen", "#1", "#2"},
                                                    false),
                                            mode)
                                    .toCompletableFuture()
                                    .join();
                    assertFalse(result.started());
                    assertNull(f.manager.map);
                });
    }

    private static BingoConfig registerRemote(Fixture f) throws ReflectiveOperationException {
        var remote = new BingoMaps(f.plugin, null);
        var config = new BingoConfig(f.plugin, "Chosen");
        set(remote, "remoteAreaConfigs", Map.of("Chosen", config));
        set(f.manager, "areaManagers", Map.of(GameTypeEnum.Bingo, remote));
        assertSame(
                f.manager.getAreaManager(GameTypeEnum.Bingo), f.manager.manager(GameModule.BINGO));
        return config;
    }

    private static final class BingoMaps extends BingoManager {
        private final boolean remote;

        BingoMaps(ChampionshipsCore plugin, BingoSlot local) {
            super(plugin);
            remote = local == null;
            if (!remote) registerMapInstances("Chosen", List.of(local));
        }

        @Override
        public boolean remoteExecutionConfigured() {
            return remote;
        }
    }

    private static final class UnreadyPrepare extends PrepareSessionManager {
        private UnreadyPrepare() {
            super(null);
        }

        @Override
        public boolean canStart(GameTypeEnum game, String map) {
            return false;
        }
    }

    private interface Action {
        void run(Fixture f) throws Exception;
    }

    private static void withFixture(GameTypeEnum game, Action action) throws Exception {
        withFixture(game, Set.of(), action);
    }

    private static void withFixture(GameTypeEnum game, Set<UUID> online, Action action)
            throws Exception {
        var sf = field(Bukkit.class, "server");
        Object previous = sf.get(null);
        try {
            Server server =
                    (Server)
                            Proxy.newProxyInstance(
                                    Server.class.getClassLoader(),
                                    new Class<?>[] {Server.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getWorld" ->
                                                        proxy(
                                                                World.class,
                                                                (self, method, args) ->
                                                                        switch (method.getName()) {
                                                                            case "hashCode" ->
                                                                                    System
                                                                                            .identityHashCode(
                                                                                                    self);
                                                                            case "equals" ->
                                                                                    self == args[0];
                                                                            default -> "laser";
                                                                        });
                                                case "getPlayer" ->
                                                        online.contains(a[0])
                                                                ? player((UUID) a[0])
                                                                : null;
                                                case "getScheduler" ->
                                                        Proxy.newProxyInstance(
                                                                BukkitScheduler.class
                                                                        .getClassLoader(),
                                                                new Class<?>[] {
                                                                    BukkitScheduler.class
                                                                },
                                                                (p2, m2, a2) -> null);
                                                default -> throw new AssertionError(m.getName());
                                            });
            sf.set(null, server);
            var plugin = allocate(ChampionshipsCore.class);
            set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
            set(plugin, "server", server);
            set(plugin, "dataFolder", pluginDirectory);
            var manager = allocate(RecordingManager.class);
            set(manager, "admission", manager.recording());
            set(manager, "plugin", plugin);
            set(manager, "enabledGames", Set.of(game));
            new ParticipantFixture(manager);
            set(plugin, "gameManager", manager);
            List<ChampionshipTeam> teams =
                    List.of(new TestTeam(1, game), new TestTeam(2, game), new TestTeam(3, game));
            var teamManager = allocate(TeamManager.class);
            set(
                    teamManager,
                    "cachedTeams",
                    new ConcurrentHashMap<>(
                            Map.of(
                                    "team-1",
                                    teams.get(0),
                                    "team-2",
                                    teams.get(1),
                                    "team-3",
                                    teams.get(2))));
            set(teamManager, "pendingTeamIds", Set.of());
            set(plugin, "teamManager", teamManager);
            ArenaSlot<?> area;
            BaseGameConfig config;
            switch (game) {
                case CraftingFeast -> {
                    var c =
                            new ink.ziip.championshipscore.games.craftingfeast.config
                                    .CraftingFeastConfig(plugin, "Chosen");
                    set(c, "restaurants", 4);
                    config = c;
                    area =
                            new ink.ziip.championshipscore.games.craftingfeast.CraftingFeastManager(
                                            plugin)
                                    .createSlot((CraftingFeastConfig) config);
                }
                case IAmNotARobot -> {
                    var c =
                            new ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig(
                                    plugin, "Chosen");
                    c.setLanes(4);
                    config = c;
                    area =
                            new ink.ziip.championshipscore.games.iamnotarobot.RobotManager(plugin)
                                    .createSlot((RobotConfig) config);
                }
                case TNTRun -> {
                    var c = new TNTRunConfig(plugin, "Chosen");
                    set(c, "spawnPoints", testSpawns());
                    config = c;
                    area =
                            new ink.ziip.championshipscore.games.tntrun.TNTRunManager(plugin)
                                    .createSlot((TNTRunConfig) config);
                }
                case HotyCodyDusky -> {
                    var configs = new ConfigurationManager(plugin);
                    var document = ink.ziip.championshipscore.support.BundledYaml.load("games.yml");
                    document.set("games.HotyCodyDusky.formal-maps", List.of("chosen"));
                    configs.getGamesConfig().loadFromConfiguration(document);
                    set(plugin, "configurationManager", configs);

                    var c = new HotyCodyDuskyConfig(plugin, "Chosen");
                    c.setCopies(4);
                    set(c, "spawnPoints", testSpawns());
                    config = c;
                    area =
                            new ink.ziip.championshipscore.games.hotycodydusky.HotyCodyDuskyManager(
                                            plugin)
                                    .createSlot((HotyCodyDuskyConfig) config);
                }
                case Bingo -> {
                    area = allocate(BingoSlot.class);
                    config = new BingoConfig(plugin, "Chosen");
                }
                case LaserShowdown -> {
                    var c =
                            new ink.ziip.championshipscore.games.lasershowdown.config
                                    .LaserShowdownConfig(plugin, "Chosen");
                    var document = new org.bukkit.configuration.file.YamlConfiguration();
                    var spawns = document.createSection("player-spawn-points");
                    for (String arena : List.of("area1", "area2", "area3", "area4"))
                        spawns.set(
                                arena,
                                List.of(
                                        java.util.Map.of(
                                                "x", 4, "y", 64, "z", 3, "yaw", 0, "pitch", 0)));
                    c.setPlayerSpawnPoints(spawns);
                    config = c;
                    area =
                            new ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager(
                                            plugin)
                                    .createSlot((LaserShowdownConfig) config);
                }
                case FrostbiteShowdown -> {
                    config =
                            new ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig(
                                    plugin, "Chosen");
                    area =
                            new ink.ziip.championshipscore.games.frostbite.FrostbiteManager(plugin)
                                    .createSlot((FrostbiteConfig) config);
                    set(config, "spawnPoints", testSpawns());
                }
                default -> {
                    area = allocate(RiptideRushSlot.class);
                    config = new RiptideRushConfig(plugin, "Chosen");
                    set(config, "startPoint", testSpawns().getFirst());
                    set(config, "finishPoint", testSpawns().getLast());
                    set(config, "raftWidth", 7);
                    set(config, "raftLength", 9);
                }
            }
            set(area, "gameConfig", config);
            set(area, "gameStageEnum", GameStageEnum.WAITING);
            set(area, "gameTypeEnum", game);
            if (area instanceof BingoSlot bingo) {
                set(manager, "areaManagers", Map.of(game, new BingoMaps(plugin, bingo)));
            } else {
                var maps = new Maps(plugin);
                maps.register(area);
                set(manager, "areaManagers", Map.of(game, maps));
            }
            var prepare = allocate(ReadyPrepare.class);
            set(prepare, "plugin", plugin);
            set(plugin, "prepareSessionManager", prepare);
            action.run(new Fixture(plugin, manager, area, teams));
        } finally {
            sf.set(null, previous);
        }
    }

    @Test
    void onlySelectedLaserArenasRequireSpawnsAndFailurePrecedesAdmission() throws Exception {
        var game = GameTypeEnum.LaserShowdown;
        withFixture(
                game,
                f -> {
                    var area = (ArenaSlot<LaserShowdownConfig>) f.area;
                    area.getGameConfig().getPlayerSpawnPoints().set("area3", List.of());
                    var selected = ArenaSelection.parse("3");
                    var valid = ArenaSelection.parse("2,4");
                    assertEquals(
                            List.of(area),
                            targets.forGame(game, List.of(area), 2, ArenaSelection.auto()));
                    assertEquals(
                            List.of(0),
                            ink.ziip.championshipscore.core.game.start.SubArenaSupport.resolve(
                                    area, ArenaSelection.auto(), 2));
                    assertEquals(List.of(area), targets.forGame(game, List.of(area), 2, valid));
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> targets.forGame(game, List.of(area), 2, selected));
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> targets.forGame(game, List.of(area), 2, ArenaSelection.all()));
                    var starts = new GameAdmission(f.manager) {};
                    assertThrows(
                            IllegalArgumentException.class,
                            () ->
                                    starts.startMulti(
                                            game, area, true, GameRunMode.TEST, f.teams, selected));
                    assertEquals(GameStageEnum.WAITING, area.getGameStageEnum());
                    assertEquals(GameRunMode.GAME, area.getRunMode());
                    assertEquals(List.of(0, 1, 2, 3), area.getSelectedArenaIndices(4));
                    for (var team : f.teams) assertNull(f.manager.getTeamCurrentArea(team));
                });
    }

    @Test
    void dailyAdmissionRetainsTheSlotsSingleArenaEvenWhenAutoWouldOpenTwo() throws Exception {
        var game = GameTypeEnum.LaserShowdown;
        withFixture(
                game,
                f -> {
                    var slot = f.area;
                    set(slot, "mapLifecycle", null);
                    set(
                            f.manager,
                            "eventRouter",
                            new ScopedEventRouter(f.plugin, f.manager.presence()));
                    var selection =
                            new java.util.concurrent.atomic.AtomicReference<List<Integer>>();
                    var stop = new IllegalStateException("Stop at the session boundary");
                    ink.ziip.championshipscore.core.game.session.SessionFactory<LaserShowdownConfig>
                            capture =
                                    request -> {
                                        selection.set(request.activeSubArenas());
                                        throw stop;
                                    };
                    set(slot, "factory", capture);
                    var teams =
                            java.util.stream.IntStream.rangeClosed(1, 8)
                                    .mapToObj(i -> (ChampionshipTeam) new TestTeam(i, game))
                                    .toList();
                    var admission = new GameAdmission(f.manager) {};
                    assertSame(
                            stop,
                            assertThrows(
                                    IllegalStateException.class,
                                    () ->
                                            admission.startMulti(
                                                    game,
                                                    slot,
                                                    false,
                                                    GameRunMode.DAILY,
                                                    teams,
                                                    ArenaSelection.auto())));
                    assertEquals(1, selection.get().size());
                    assertTrue(slot.playableSubArenaIndices().containsAll(selection.get()));
                    assertEquals(GameRunMode.GAME, slot.getRunMode());
                    assertEquals(GameStageEnum.WAITING, slot.getGameStageEnum());
                    assertNull(slot.activeSession());
                });
    }

    @Test
    void rejectedDetachedSlotAndFailedStartCannotLeaveSelectionOrOwnership() throws Exception {
        withFixture(
                GameTypeEnum.LaserShowdown,
                f -> {
                    var game = GameTypeEnum.LaserShowdown;
                    var slot = allocate(RejectingArena.class);
                    set(
                            slot,
                            "layout",
                            (java.util.function.Function<
                                            LaserShowdownConfig,
                                            ink.ziip.championshipscore.core.game.venue.VenueLayout>)
                                    ink.ziip.championshipscore.games.lasershowdown
                                                    .LaserShowdownManager
                                            ::layout);
                    set(slot, "gameStageEnum", GameStageEnum.WAITING);
                    set(slot, "gameTypeEnum", game);
                    set(slot, "plugin", f.plugin);
                    set(slot, "gameConfig", f.area.getGameConfig());
                    var starts = new GameAdmission(f.manager) {};
                    var selection = ArenaSelection.parse("3");
                    assertFalse(
                            starts.startMulti(
                                    game, slot, true, GameRunMode.TEST, f.teams, selection));
                    assertEquals(0, slot.calls);
                    assertEquals(List.of(0, 1, 2, 3), slot.getSelectedArenaIndices(4));
                    var maps = new Maps(f.plugin);
                    maps.register(slot);
                    set(f.manager, "areaManagers", Map.of(game, maps));
                    assertFalse(
                            starts.startMulti(
                                    game, slot, true, GameRunMode.TEST, f.teams, selection));
                    assertEquals(1, slot.calls);
                    assertEquals(GameRunMode.GAME, slot.getRunMode());
                    assertEquals(List.of(0, 1, 2, 3), slot.getSelectedArenaIndices(4));
                    slot.throwing = true;
                    assertThrows(
                            IllegalStateException.class,
                            () ->
                                    starts.startMulti(
                                            game,
                                            slot,
                                            true,
                                            GameRunMode.TEST,
                                            f.teams,
                                            selection));
                    assertEquals(2, slot.calls);
                    assertEquals(GameRunMode.GAME, slot.getRunMode());
                    assertEquals(List.of(0, 1, 2, 3), slot.getSelectedArenaIndices(4));
                    for (var team : f.teams) assertNull(f.manager.getTeamCurrentArea(team));
                });
    }

    private static final class RejectingArena extends ArenaSlot<LaserShowdownConfig> {
        private RejectingArena() {
            super(null, null, null, null);
        }

        int calls;
        boolean throwing;

        @Override
        public boolean tryStartGame(List<ChampionshipTeam> teams) {
            calls++;
            assertEquals(List.of(2), getSelectedArenaIndices(4));
            if (throwing) throw new IllegalStateException("failed start");
            return false;
        }
    }

    private static final class RecordingSchedule extends ScheduleManager {
        EventStartSelection selected;
        int dispatches;
        private final GameExecutionContext firstRound =
                GameExecutionContext.formalRun(UUID.randomUUID(), UUID.randomUUID(), 1);

        @Override
        public GameExecutionContext formalRound(GameTypeEnum game) {
            return selection(game) == null ? null : firstRound;
        }

        RecordingSchedule(ChampionshipsCore p, GameTypeEnum game) throws Exception {
            super(p);
            var schedule =
                    ink.ziip.championshipscore.support.TestObjects.proxy(
                            FormalSchedule.class,
                            (self, method, args) ->
                                    switch (method.getName()) {
                                        case "startGame" -> {
                                            dispatches++;
                                            selected = (EventStartSelection) args[0];
                                            yield true;
                                        }
                                        case "selection" -> selected;
                                        case "isEnabled" -> selected != null;
                                        case "usesMap" ->
                                                selected != null
                                                        && selected.usesMap((String) args[0]);
                                        case "endSchedule" -> {
                                            selected = null;
                                            yield null;
                                        }
                                        default -> throw new AssertionError(method.getName());
                                    });
            set(this, "schedules", Map.of(game, schedule));
        }
    }

    private static final class RecordingManager extends GameManager {
        String map;
        List<ChampionshipTeam> requested;
        GameRunMode mode;
        boolean failBingo;
        ArenaSlot<?> selected;
        ArenaSelection selection;

        private RecordingManager() {
            super(null, GameModule::createAll);
        }

        private boolean record(String map, List<ChampionshipTeam> teams, GameRunMode mode) {
            this.map = map;
            this.requested = List.copyOf(teams);
            this.mode = mode;
            return true;
        }

        GameAdmission recording() {
            return new GameAdmission(this) {
                @Override
                public boolean startMulti(
                        GameTypeEnum g,
                        ArenaSlot<?> area,
                        boolean intro,
                        GameRunMode mode,
                        List<ChampionshipTeam> teams,
                        ArenaSelection selection) {
                    RecordingManager.this.selection = selection;
                    RecordingManager.this.selected = area;
                    return record(area.getGameConfig().getConfigName(), teams, mode);
                }

                @Override
                public List<ArenaSlot<?>> startPaired(
                        GameTypeEnum g,
                        String map,
                        List<TwoVTwoVector> pairs,
                        ArenaSelection selection,
                        boolean intro,
                        GameRunMode mode) {
                    record(
                            map,
                            pairs.stream()
                                    .flatMap(
                                            p ->
                                                    java.util.stream.Stream.of(
                                                            p.getTeamOne(), p.getTeamTwo()))
                                    .toList(),
                            mode);
                    return List.of();
                }

                @Override
                public boolean startFinale(
                        GameTypeEnum game,
                        String map,
                        ChampionshipTeam right,
                        ChampionshipTeam left,
                        ChampionshipTeam seed,
                        boolean intro,
                        boolean force,
                        GameRunMode mode) {
                    return record(map, List.of(right, left), mode);
                }

                @Override
                public CompletionStage<Boolean> startBingo(
                        String map, boolean intro, GameRunMode mode, List<ChampionshipTeam> teams) {
                    record(map, teams, mode);
                    return failBingo
                            ? CompletableFuture.failedFuture(
                                    new IllegalStateException("worker down"))
                            : CompletableFuture.completedFuture(true);
                }

                @Override
                public boolean canStartBingo(
                        String map, boolean intro, GameRunMode mode, List<ChampionshipTeam> teams) {
                    return true;
                }
            };
        }
    }

    private static final class ReadyPrepare extends PrepareSessionManager {
        ReadyPrepare(ChampionshipsCore p) {
            super(p);
        }

        @Override
        public boolean canStart(GameTypeEnum g, String map) {
            return map.equals("Chosen");
        }
    }

    private static final class Maps
            extends ArenaSlotManager<BaseGameConfig, ArenaSlot<BaseGameConfig>> {
        Maps(ChampionshipsCore p) {
            super(p);
        }

        void registerCopies(ArenaSlot<BaseGameConfig>... areas) {
            registerMapInstances("Chosen", List.of(areas));
        }

        void register(ArenaSlot<?> area) {
            register("Chosen", area);
        }

        void register(String name, ArenaSlot<?> area) {
            registerMapInstances(name, List.of((ArenaSlot<BaseGameConfig>) area));
        }

        @Override
        public void load() {}

        @Override
        protected boolean loadAreaAfterRename(String name, String worldName) {
            return false;
        }

        @Override
        protected boolean createAreaDraft(String name, String worldName) {
            return false;
        }
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id, GameTypeEnum game) {
            super(
                    id,
                    "team-" + id,
                    "red",
                    "#FFFFFF",
                    game == GameTypeEnum.IAmNotARobot
                            ? Set.of(
                                    new UUID(id, 1),
                                    new UUID(id, 2),
                                    new UUID(id, 3),
                                    new UUID(id, 4))
                            : Set.of(new UUID(id, 1)),
                    null);
        }
    }

    private static List<ConfiguredLocation> testSpawns() {
        return java.util.stream.IntStream.range(0, 4)
                .mapToObj(i -> new ConfiguredLocation(null, i * 100, 70, 0, 0, 0))
                .toList();
    }
}
