package ink.ziip.championshipscore.core.command.event;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.event.EventTeamImport;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.*;

@ExtendWith(ConfigurationStateExtension.class)
class EventStartCommandTest {
    @TempDir Path directory;
    private TestPlugin plugin;
    private TestSchedule schedule;
    private CommandSender sender;
    private List<String> messages;

    @BeforeEach
    void setup() throws Exception {
        plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", directory.toFile());
        GameManager manager = allocate(GameManager.class);
        set(
                manager,
                "enabledGames",
                Set.of(
                        GameTypeEnum.TNTRun,
                        GameTypeEnum.RiptideRush,
                        GameTypeEnum.FrostbiteShowdown,
                        GameTypeEnum.FrostbiteConquest,
                        GameTypeEnum.LaserBox,
                        GameTypeEnum.SulfurSoccer));
        set(plugin, "gameManager", manager);
        set(
                plugin,
                "server",
                ink.ziip.championshipscore.support.TestObjects.proxy(
                        org.bukkit.Server.class, (p, m, a) -> null));
        schedule = new TestSchedule(plugin);
        set(plugin, "scheduleManager", schedule);
        messages = new ArrayList<>();
        sender =
                (CommandSender)
                        Proxy.newProxyInstance(
                                CommandSender.class.getClassLoader(),
                                new Class<?>[] {CommandSender.class},
                                (p, m, a) -> {
                                    if (m.getName().equals("sendMessage")) {
                                        messages.add((String) a[0]);
                                        return null;
                                    }
                                    throw new AssertionError(m.getName());
                                });
        EventMessages.EVENT_START_STARTED = "started %game%";
        EventMessages.EVENT_START_GAME_OUTSIDE_POOL = "%game% outside pool of %event%";
        EventMessages.EVENT_START_NO_EVENT = "no event";
        EventMessages.EVENT_START_ARCHIVED = "archived";
    }

    @Test
    void completionWorksBeforeImportAndIncludesAllNewEnabledGames() {
        assertEquals(
                Set.of(
                        "tntrun",
                        "riptide",
                        "frostbite-showdown",
                        "frostbite-conquest",
                        "laserbox",
                        "sulfursoccer"),
                Set.copyOf(
                        new EventMainCommand(plugin)
                                .onTabComplete(sender, null, "cc", new String[] {"start", ""})));
        assertEquals(
                List.of("laserbox"),
                new EventMainCommand(plugin)
                        .onTabComplete(sender, null, "cc", new String[] {"start", "La"}));
    }

    @Test
    void importedOrArchivedEventDoesNotHideSupportedGamesFromCompletion() throws Exception {
        saveEvent(List.of(GameTypeEnum.TNTRun));
        new EventStateStore(plugin).markArchived();
        assertTrue(
                EventCommandSupport.enabledFormalGames(plugin)
                        .containsAll(
                                List.of(
                                        "riptide",
                                        "frostbite-showdown",
                                        "frostbite-conquest",
                                        "laserbox")));
        assertFalse(EventCommandSupport.enabledFormalGames(plugin).contains("bingo"));
    }

    @Test
    void newScoringGamesDispatchToFormalSchedules() throws Exception {
        saveEvent(
                List.of(
                        GameTypeEnum.RiptideRush,
                        GameTypeEnum.FrostbiteShowdown,
                        GameTypeEnum.FrostbiteConquest,
                        GameTypeEnum.LaserBox));
        for (GameTypeEnum game :
                List.of(
                        GameTypeEnum.RiptideRush,
                        GameTypeEnum.FrostbiteShowdown,
                        GameTypeEnum.FrostbiteConquest,
                        GameTypeEnum.LaserBox)) {
            schedule.started = null;
            new EventMainCommand(plugin)
                    .onCommand(sender, null, "cc", new String[] {"start", game.commandName()});
            assertEquals(game, schedule.started);
            assertNull(schedule.finale);
        }
    }

    @Test
    void sulfurSoccerUsesFinaleRulesAndCanBeStoppedThroughEvent() throws Exception {
        saveEvent(List.of(GameTypeEnum.LaserBox, GameTypeEnum.SulfurSoccer));
        new EventStartSubCommand(plugin)
                .onCommand(sender, null, "cc", new String[] {"sulfursoccer"});
        assertEquals(GameTypeEnum.SulfurSoccer, schedule.finale);
        assertNull(schedule.started);
        assertTrue(schedule.stopFormalEvent(GameTypeEnum.SulfurSoccer));
        assertEquals(GameTypeEnum.SulfurSoccer, schedule.stoppedFinale);
    }

    @ParameterizedTest(name = "[{index}] starts enabled game without importing an event")
    @EnumSource(GameTypeEnum.class)
    void onlyFormalGamesStartExistingTeamsWithoutImportingAnEvent(GameTypeEnum game)
            throws Exception {
        set(plugin.getGameManager(), "enabledGames", EnumSet.allOf(GameTypeEnum.class));
        assertNull(new EventStateStore(plugin).load());
        if (game == GameTypeEnum.MineHunt) {
            assertFalse(schedule.supportsFormalEvent(game));
            new EventMainCommand(plugin)
                    .onCommand(sender, null, "cc", new String[] {"start", game.commandName()});
            assertNull(schedule.started);
            assertNull(schedule.finale);
            return;
        }
        assertTrue(schedule.supportsFormalEvent(game));
        new EventMainCommand(plugin)
                .onCommand(sender, null, "cc", new String[] {"start", game.commandName()});
        if (FinaleGameRegistry.isRegistered(game)) {
            assertEquals(game, schedule.finale);
            assertNull(schedule.started);
        } else {
            assertEquals(game, schedule.started);
            assertNull(schedule.finale);
            assertTrue(messages.getLast().contains("started"));
        }
    }

    @Test
    void gameOutsideTheImportedPoolStartsWithAWarning() throws Exception {
        var start = new EventStartSubCommand(plugin);
        saveEvent(List.of(GameTypeEnum.TNTRun));
        start.onCommand(sender, null, "cc", new String[] {"laserbox"});
        assertEquals(GameTypeEnum.LaserBox, schedule.started);
        assertTrue(messages.get(messages.size() - 2).contains("started"));
        assertTrue(messages.getLast().contains("LaserBox outside pool of Test"));

        messages.clear();
        schedule.started = null;
        start.onCommand(sender, null, "cc", new String[] {"tntrun"});
        assertEquals(GameTypeEnum.TNTRun, schedule.started);
        assertTrue(messages.stream().noneMatch(message -> message.contains("outside pool")));
    }

    @Test
    void finaleOutsideTheImportedPoolIsStillRequested() throws Exception {
        saveEvent(List.of(GameTypeEnum.TNTRun));
        new EventStartSubCommand(plugin)
                .onCommand(sender, null, "cc", new String[] {"sulfursoccer"});
        assertEquals(GameTypeEnum.SulfurSoccer, schedule.finale);
        assertTrue(messages.getLast().contains("outside pool"));
    }

    @Test
    void failedStartDoesNotWarnAboutThePool() throws Exception {
        EventMessages.EVENT_START_UNAVAILABLE = "%game% unavailable: %detail%";
        saveEvent(List.of(GameTypeEnum.TNTRun));
        schedule.action = ScheduleManager.EventAction.UNAVAILABLE;
        schedule.failure = "busy";
        new EventStartSubCommand(plugin).onCommand(sender, null, "cc", new String[] {"laserbox"});
        assertTrue(messages.stream().noneMatch(message -> message.contains("outside pool")));
    }

    @Test
    void archivedEventStillBlocksFurtherStarts() throws Exception {
        saveEvent(List.of(GameTypeEnum.TNTRun));
        new EventStateStore(plugin).markArchived();
        new EventStartSubCommand(plugin).onCommand(sender, null, "cc", new String[] {"tntrun"});
        assertNull(schedule.started);
        assertTrue(messages.getLast().contains("archived"));
    }

    @Test
    void laserBoxFailureShowsTheGameAndActualReasonInsteadOfBingo() {
        EventMessages.EVENT_START_UNAVAILABLE = "%game%无法启动：%detail%。";
        schedule.action = ScheduleManager.EventAction.UNAVAILABLE;
        schedule.failure = "需要8个空闲场地副本，当前只有1个";
        new EventStartSubCommand(plugin).onCommand(sender, null, "cc", new String[] {"laserbox"});
        assertTrue(messages.getLast().contains("激光方盒"));
        assertTrue(messages.getLast().contains(schedule.failure));
        assertFalse(messages.getLast().contains("宾果"));
    }

    private void saveEvent(List<GameTypeEnum> games) throws Exception {
        var entries =
                games.stream()
                        .map(game -> new EventTeamImport.Game(game.name(), "default", game.name()))
                        .toList();
        long scoring = games.stream().filter(game -> game != GameTypeEnum.SulfurSoccer).count();
        new EventStateStore(plugin)
                .save(
                        new EventTeamImport.Event(
                                UUID.randomUUID().toString(),
                                "test-event",
                                "Test",
                                "READY",
                                entries,
                                Collections.nCopies((int) scoring, 1D)));
    }

    private static final class TestSchedule extends ScheduleManager {
        GameTypeEnum started, finale, stoppedFinale;
        EventAction action;
        String failure;

        private TestSchedule(TestPlugin plugin) {
            super(plugin);
        }

        @Override
        public EventAction startOrStopFormalEvent(
                ink.ziip.championshipscore.core.game.start.GameStartArguments arguments,
                java.util.function.Consumer<String> warning) {
            started = arguments.game();
            return action == null ? EventAction.STARTED : action;
        }

        @Override
        public String getFormalEventStartFailure(GameTypeEnum game) {
            return failure;
        }

        @Override
        public void requestFinale(
                GameTypeEnum game,
                String area,
                ChampionshipTeam right,
                ChampionshipTeam left,
                CommandSender sender,
                boolean force) {
            assertNull(area);
            assertNull(right);
            assertNull(left);
            assertFalse(force);
            finale = game;
        }

        @Override
        public boolean stopFinale(GameTypeEnum game) {
            stoppedFinale = game;
            return true;
        }
    }
}
