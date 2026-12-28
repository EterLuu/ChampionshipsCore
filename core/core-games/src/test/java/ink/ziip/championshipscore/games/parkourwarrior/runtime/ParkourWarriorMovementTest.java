package ink.ziip.championshipscore.games.parkourwarrior.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsManager;
import ink.ziip.championshipscore.core.game.instance.GameAudience;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.model.*;
import ink.ziip.championshipscore.games.parkourwarrior.model.CCSelection;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckPointTypeEnum;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckpoint;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWFinalCheckPointTypeEnum;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginLoader;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.util.*;
import java.util.Map;
import java.util.logging.Level;

class ParkourWarriorMovementTest {

    @Test
    void suddenDeathBonusClearReturnsAliveAndCanContinue() throws Exception {
        try (var f = new Fixture(directory)) {
            set(f.area, "suddenDeath", true);
            f.move(10);
            f.move(13);
            assertFalse(f.progress.terminal());
            assertEquals(List.of(f.branch.getSpawn()), f.runner.teleports);
            f.move(0);
            f.move(1);
            assertEquals(0, f.progress.reached(f.main));
            assertEquals(0, f.slot.ends);
        }
    }

    @Test
    void previewIsReadOnlyAndDailyTimeoutStillHalvesTheFinalSnapshot() throws Exception {
        try (var f = new Fixture(directory)) {
            gameMode(f.slot, GameRunMode.DAILY);
            f.move(0);
            f.move(2);
            f.move(10);
            f.move(11);
            assertEquals(Map.of(f.runner.id, 40d), f.area.provisionalScores().orElseThrow());
            assertTrue(f.slot.getPlayerPointsSnapshot().isEmpty());
            set(f.area, "timedOut", true);
            assertEquals(Map.of(f.runner.id, 20d), f.area.provisionalScores().orElseThrow());
            f.area.calculatePoints();
            assertEquals(Map.of(f.runner.id, 20d), f.slot.getPlayerPointsSnapshot());
        }
    }

    @TempDir Path directory;

    @Test
    void missingPreparationCannotCreateProgressOrThrow() throws Exception {
        try (var f = new Fixture(directory)) {
            ((Map<?, ?>) field(ParkourWarriorSession.class, "runners").get(f.area)).clear();
            f.move(0);
            f.area.backToMainSpawnPoint(f.runner.player);
            assertNull(f.progress.current());
            assertTrue(f.runner.messages.isEmpty());
            assertEquals(0, f.area.backTools);
        }
    }

    @Test
    void ordinaryMovementDoesNotResolveNamesOrTeams() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(-100);
            f.move(-99);
            assertEquals(0, f.runner.nameReads);
            assertEquals(0, f.teams.lookups);
            assertTrue(f.runner.messages.isEmpty());
        }
    }

    @Test
    void mainCheckpointAdvancesOnceAndAudienceOnlyHearsItsCompletion() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(0);
            f.move(0);
            assertEquals(-1, f.progress.reached(f.main));
            assertEquals(1, f.runner.messages.size());
            f.move(1);
            f.move(1);
            assertEquals(0, f.progress.reached(f.main));
            f.move(2);
            f.move(2);
            assertEquals(1, f.area.getPlayerProgress(f.runner.id).completedMain());
            assertEquals(2, f.area.getPlayerProgress(f.runner.id).mainSections());
            assertEquals(2, f.runner.messages.size());
            assertEquals(List.of(f.runner.messages.getLast()), f.slot.messages);
            assertTrue(
                    f.runner.messages.stream()
                            .allMatch(message -> message.contains("runner%checkpoint%")));
            assertEquals(List.of(false, false, true), f.area.soundEvents);
            assertEquals(0, f.runner.teleports.size());
            assertEquals(0, f.slot.ends);
        }
    }

    @Test
    void starsAndScoresUseTheSameMixedRouteAndIncreaseEachDifficultyIndependently()
            throws Exception {
        try (var f = new Fixture(directory)) {
            var config = f.slot.getGameConfig();

            f.checkpoints.add(f.checkpoint("second", "second", PKWCheckPointTypeEnum.sub, 30, 3));
            f.checkpoints.add(f.checkpoint("third", "third", PKWCheckPointTypeEnum.sub, 40, 3));
            f.move(0);
            f.move(2);
            f.move(10);
            f.move(13);
            var before = f.area.getPlayerProgress(f.runner.id);
            assertEquals(16, before.stars());
            f.move(30);
            f.move(32);
            f.move(40);
            f.move(41);
            var tally = f.area.getPlayerProgress(f.runner.id);
            assertEquals(26, tally.stars());
            assertEquals(20 + (20 + 25 + 30) + (30 + 35) + 40, tally.points(config));
            assertEquals(2, tally.mainSections());
            assertEquals(3, tally.threeStar());
            assertEquals(2, tally.fourStar());
            assertEquals(1, tally.fiveStar());
            assertEquals(1, tally.branch("third"));
            assertEquals(0, before.branch("third"));
            assertThrows(UnsupportedOperationException.class, () -> before.branches().clear());
            f.area.calculatePoints();
            assertEquals(200D, f.slot.getPlayerPointsSnapshot().get(f.runner.id));
        }
    }

    @Test
    void subCheckpointCompletionReturnsToBranchSpawnOnlyOnce() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(10);
            assertEquals(1, f.area.backTools);
            f.move(11);
            f.move(12);
            f.move(13);
            f.move(13);
            assertEquals(3, f.area.getPlayerProgress(f.runner.id).branch("branch"));
            assertEquals(List.of(f.branch.getSpawn()), f.runner.teleports);
            int messages = f.runner.messages.size();
            f.move(0);
            f.move(10);
            assertEquals(messages + 1, f.runner.messages.size());
            assertEquals(2, f.progress.reached(f.branch));
        }
    }

    @Test
    void returningFromAnUnfinishedBranchPreservesScoreUntilReentry() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(10);
            f.move(11);
            f.area.backToMainSpawnPoint(f.runner.player);
            f.area.backToMainSpawnPoint(f.runner.player);
            assertEquals(List.of(f.branch.getSpawn()), f.runner.teleports);
            assertEquals(0, f.progress.reached(f.branch));
            f.move(11);
            assertEquals(0, f.progress.reached(f.branch));
            assertEquals(3, f.area.getPlayerProgress(f.runner.id).stars());
            f.move(10);
            assertEquals(0, f.area.getPlayerProgress(f.runner.id).stars());
            assertEquals(-1, f.progress.reached(f.branch));
            assertEquals(2, f.area.backTools);
        }
    }

    @Test
    void overlappingEntranceTakesPriorityAndOnlyOneSectionAdvancesPerMove() throws Exception {
        try (var f = new Fixture(directory)) {
            f.main.getSubCheckpoints().set(0, f.branch.getEnter());
            f.move(0);
            f.move(10);
            assertEquals(-1, f.progress.reached(f.main));
            assertEquals(-1, f.progress.reached(f.branch));
            f.branch.getSubCheckpoints().set(1, f.branch.getSubCheckpoints().getFirst());
            f.move(11);
            assertEquals(0, f.progress.reached(f.branch));
            f.move(11);
            assertEquals(1, f.progress.reached(f.branch));
        }
    }

    @Test
    void checkpointsWithSameDisplayNameRemainDistinct() throws Exception {
        try (var f = new Fixture(directory)) {
            var second = f.checkpoint("main", "other", PKWCheckPointTypeEnum.main, 30, 1);
            assertNotEquals(f.main, second);
            f.checkpoints.add(second);
            f.move(0);
            f.move(30);
            f.move(31);
            assertEquals(-1, f.progress.reached(f.main));
            assertEquals(0, f.progress.reached(second));
        }
    }

    @Test
    void matchingCoordinatesInAnotherWorldCannotAdvance() throws Exception {
        try (var f = new Fixture(directory)) {
            f.runner.location = new Location(world(), 0, 0, 0);
            f.area.handlePlayerMove(f.runner.player);
            assertNull(f.progress.current());
            f.move(0);
            f.runner.location = new Location(world(), 1, 0, 0);
            f.area.handlePlayerMove(f.runner.player);
            assertEquals(-1, f.progress.reached(f.main));
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = GameStageEnum.class,
            names = {"WAITING", "LOADING", "PREPARATION", "COUNTDOWN", "STOPPING", "END"})
    void directCallsOutsideProgressCannotAdvanceOrReturn(GameStageEnum stage) throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(10);
            InstanceFixture.stage(f.slot, stage);
            f.move(11);
            f.area.backToMainSpawnPoint(f.runner.player);
            assertEquals(-1, f.progress.reached(f.branch));
            assertTrue(f.runner.teleports.isEmpty());
        }
    }

    @Test
    void spectatorAndNonParticipantCannotAdvanceOrUseReturnTool() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(10);
            f.runner.mode = GameMode.SPECTATOR;
            f.move(11);
            f.area.backToMainSpawnPoint(f.runner.player);
            assertEquals(-1, f.progress.reached(f.branch));
            assertTrue(f.runner.teleports.isEmpty());
            f.runner.mode = GameMode.ADVENTURE;
            f.roster.clear();
            f.move(11);
            f.area.backToMainSpawnPoint(f.runner.player);
            assertEquals(-1, f.progress.reached(f.branch));
            assertTrue(f.runner.teleports.isEmpty());
        }
    }

    @Test
    void finalCompletionKeepsFormalOfflineRosterAndAwardsMultiplierOnce() throws Exception {
        try (var f = new Fixture(directory)) {
            f.roster.add(UUID.randomUUID());
            ChampionshipTeam originalTeam = f.teams.team;
            f.area.onFinishVisibility = () -> f.teams.team = null;
            f.move(0);
            f.move(2);
            f.move(20);
            f.move(21);
            assertTrue(f.area.isFinishedPlayer(f.runner.id));
            assertEquals(0, f.slot.ends);
            int messages = f.runner.messages.size();
            // Even an incorrectly restored mode cannot award this runner a second multiplier.
            f.runner.mode = GameMode.ADVENTURE;
            f.move(21);
            f.area.backToMainSpawnPoint(f.runner.player);
            assertEquals(messages, f.runner.messages.size());
            f.teams.team = originalTeam;
            assertEquals(Map.of(f.runner.id, 30d), f.area.provisionalScores().orElseThrow());
            assertTrue(f.slot.getPlayerPointsSnapshot().isEmpty());
            f.area.calculatePoints();
            assertEquals(30D, f.slot.getPlayerPointsSnapshot().get(f.runner.id));
        }
    }

    @Test
    void dailyCompletionIgnoresOfflineRunnerAndUsesPersonalMultiplier() throws Exception {
        try (var f = new Fixture(directory)) {
            gameMode(f.slot, GameRunMode.DAILY);
            f.roster.add(UUID.randomUUID());
            f.move(0);
            f.move(2);
            f.move(20);
            f.move(21);
            assertEquals(1, f.slot.ends);
            f.move(21);
            assertEquals(1, f.slot.ends);
            f.area.calculatePoints();
            assertEquals(50D, f.slot.getPlayerPointsSnapshot().get(f.runner.id));
        }
    }

    @Test
    void lastUnfinishedDailyRunnerExpiringEndsTheRaceAndReleasesOnlyTheirVisibility()
            throws Exception {
        try (var f = new Fixture(directory)) {
            gameMode(f.slot, GameRunMode.DAILY);
            var other = new Runner();
            f.present.put(other.id, other.player);
            f.roster.add(other.id);
            var visibility = new PlayerVisibilityManager(f.plugin);
            set(f.plugin, "visibilityManager", visibility);
            String owner =
                    field(ParkourWarriorSession.class, "visibilityOwner").get(f.area).toString();
            var defaultState = visibility.getState(other.id);
            visibility.seeTeammates(other.id, owner, "race");
            f.move(20);
            f.move(21);
            assertEquals(0, f.slot.ends);
            f.present.clear();
            f.area.removeRuntimePlayers(Set.of(other.id));
            assertAll(
                    () -> assertEquals(defaultState, visibility.getState(other.id)),
                    () -> assertEquals(1, f.slot.ends));
            visibility.seeSelf(other.id, "new run", "test");
            f.area.removeRuntimePlayers(Set.of(other.id));
            assertEquals(1, f.slot.ends);
            assertEquals("new run", visibility.getState(other.id).owner());
        }
    }

    @Test
    void formalRunEndsOnceWhenItsWholeRosterFinishes() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(20);
            f.move(21);
            f.move(21);
            assertEquals(1, f.slot.ends);
            assertTrue(f.area.isFinishedPlayer(f.runner.id));
        }
    }

    @Test
    void disposedAreaCannotAdvanceRetainedProgress() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(10);
            f.slot.dispose();
            f.move(11);
            f.area.backToMainSpawnPoint(f.runner.player);
            assertEquals(-1, f.progress.reached(f.branch));
            assertTrue(f.runner.teleports.isEmpty());
        }
    }

    @Test
    void barrierBackToolRequiresDoubleClickConfirmationWithinWindow() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(10);
            f.area.requestBackToMainSpawnPoint(f.runner.player);
            assertTrue(f.runner.teleports.isEmpty());
            assertNotNull(f.progress.current());
            f.currentTick += 61;
            f.area.requestBackToMainSpawnPoint(f.runner.player);
            assertTrue(f.runner.teleports.isEmpty());
            f.currentTick += 60;
            f.area.requestBackToMainSpawnPoint(f.runner.player);
            assertEquals(1, f.runner.teleports.size());
            assertNull(f.progress.current());
        }
    }

    @Test
    void suddenDeathBarrierEliminatesOnceAndRetainsProgress() throws Exception {
        try (var f = new Fixture(directory)) {
            f.move(10);
            f.move(11);
            var tally = f.progress.tally();
            set(f.area, "suddenDeath", true);
            f.area.requestBackToMainSpawnPoint(f.runner.player);
            f.area.teleportPlayerToSpawnPoint(f.runner.player, false);
            assertTrue(f.progress.eliminated());
            assertFalse(f.progress.finish(f.main));
            assertSame(tally, f.progress.tally());
            assertEquals(1, f.slot.ends);
            assertTrue(f.runner.teleports.isEmpty());
        }
    }

    private static World world() {
        return proxy(
                World.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getName" -> "rawarrior";
                            case "equals" -> p == a[0];
                            case "hashCode" -> System.identityHashCode(p);
                            default -> throw new AssertionError(m.getName());
                        });
    }

    private static final class Runner {
        final UUID id = UUID.randomUUID();
        final List<String> messages = new ArrayList<>();
        final List<Location> teleports = new ArrayList<>();
        Location location;
        GameMode mode = GameMode.ADVENTURE;
        int nameReads;
        final PlayerInventory inventory =
                proxy(
                        PlayerInventory.class,
                        (p, m, a) -> {
                            if (!m.getName().equals("remove"))
                                throw new AssertionError(m.getName());
                            return null;
                        });
        final Player player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getLocation" -> location;
                                    case "getGameMode" -> mode;
                                    case "getName" -> {
                                        nameReads++;
                                        yield "runner%checkpoint%";
                                    }
                                    case "getInventory" -> inventory;
                                    case "sendMessage" -> {
                                        messages.add((String) a[0]);
                                        yield null;
                                    }
                                    case "sendActionBar" -> null;
                                    case "playSound" -> null;
                                    case "teleport" -> {
                                        teleports.add(((Location) a[0]).clone());
                                        yield true;
                                    }
                                    default -> throw new AssertionError(m.getName());
                                });
    }

    private static final class Fixture implements AutoCloseable {
        final Object oldServer = field(Bukkit.class, "server").get(null);
        final Map<String, Object> oldMessages = new HashMap<>();
        // Bukkit's loader and unrelated managers are fixtures; the area runs its real constructor.
        final TestPlugin plugin = allocate(TestPlugin.class);
        final GameManager manager = allocate(GameManager.class);
        final Teams teams = allocate(Teams.class);
        final Runner runner = new Runner();
        final Map<UUID, Player> present = new HashMap<>();
        final World world = world();
        final SpectatorManager spectators;
        final Area area;
        final Track slot;
        final Set<UUID> roster;
        final List<PKWCheckpoint> checkpoints;
        final ParkourRunner progress = new ParkourRunner(new Location(world, -100, 0, 0));
        final PKWCheckpoint main;
        final PKWCheckpoint branch;
        int currentTick;

        @SuppressWarnings("unchecked")
        Fixture(Path root) throws Exception {
            var scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                throw new AssertionError(m.getName());
                            });
            var plugins = proxy(PluginManager.class, (p, m, a) -> null);
            var loader =
                    proxy(
                            PluginLoader.class,
                            (p, m, a) -> {
                                if (m.getName().equals("createRegisteredListeners"))
                                    return Map.of();
                                throw new AssertionError(m.getName());
                            });
            var server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getWorld" -> world;
                                        case "getCurrentTick" -> currentTick;
                                        case "getScheduler" -> scheduler;
                                        case "getPluginManager" -> plugins;
                                        case "isPrimaryThread" -> true;
                                        case "getPlayer" ->
                                                runner.id.equals(a[0])
                                                        ? runner.player
                                                        : present.get(a[0]);
                                        default -> throw new AssertionError(m.getName());
                                    });
            set(plugin, "server", server);
            set(plugin, "loader", loader);
            set(plugin, "dataFolder", root.toFile());
            set(plugin, "loaded", true);
            set(plugin, "isEnabled", true);
            set(plugin, "gameManager", manager);
            teams.team = new Team();
            set(plugin, "teamManager", teams);
            // Native spectator presentation is covered by the spectator contract tests.
            spectators = new SpectatorManager(plugin, manager);
            new ParticipantFixture(manager);
            set(manager, "spectatorManager", spectators);
            var daily = new DailyManager(plugin, new DailyStatsManager(plugin));
            set(plugin, "dailyManager", daily);
            field(Bukkit.class, "server").set(null, server);
            for (String key :
                    List.of(
                            "PARKOUR_WARRIOR_SUB_CHECKPOINT_ENTERED",
                            "PARKOUR_WARRIOR_SUB_CHECKPOINT_ARRIVED",
                            "PARKOUR_WARRIOR_SUB_CHECKPOINT_COMPLETED",
                            "PARKOUR_WARRIOR_END_CHECKPOINT_COMPLETED")) {
                var message =
                        field(
                                ink.ziip.championshipscore.core.config.message
                                        .ParkourWarriorMessages.class,
                                key);
                oldMessages.put(key, message.get(null));
                message.set(null, key + ": %player% %checkpoint% %sub-checkpoint%");
            }
            var config = new ParkourWarriorConfig(plugin, "test");
            config.setSpectatorSpawnPoint(new Location(world, -50, 0, 0));
            config.setPlayerSpawnPoint(new Location(world, -100, 0, 0));
            BundledYaml.settings(
                    config,
                    Map.of(
                            "ParkourWarrior.scoring.2star",
                            10,
                            "ParkourWarrior.scoring.3star",
                            20,
                            "ParkourWarrior.scoring.4star",
                            30,
                            "ParkourWarrior.scoring.5star",
                            40,
                            "ParkourWarrior.scoring.gradient",
                            5,
                            "ParkourWarrior.scoring.final-multipliers.hard",
                            0.5D));
            slot = new Track(plugin, config);
            area =
                    new Area(
                            InstanceFixture.request(slot, List.of(), List.of(runner.id)),
                            new ArrayList<>());
            InstanceFixture.bind(area, GameStageEnum.PROGRESS);
            roster = (Set<UUID>) field(Area.class, "roster").get(area);
            ((Map<UUID, ParkourRunner>) field(ParkourWarriorSession.class, "runners").get(area))
                    .put(runner.id, progress);
            checkpoints = new ArrayList<>();
            set(area, "checkpoints", checkpoints);
            main = checkpoint("main", "main", PKWCheckPointTypeEnum.main, 0, 2);
            branch = checkpoint("branch", "branch", PKWCheckPointTypeEnum.sub, 10, 3);
            checkpoints.addAll(
                    List.of(
                            main,
                            branch,
                            checkpoint("final", "final", PKWCheckPointTypeEnum.fin, 20, 1)));
        }

        PKWCheckpoint checkpoint(
                String name, String key, PKWCheckPointTypeEnum type, int x, int count) {
            List<CCSelection> sections = new ArrayList<>();
            for (int i = 1; i <= count; i++) sections.add(selection(x + i));
            return new PKWCheckpoint(
                    name,
                    key,
                    type,
                    sections,
                    selection(x),
                    new Location(world, x - 1, 2, 0),
                    PKWFinalCheckPointTypeEnum.hard);
        }

        CCSelection selection(int x) {
            return new CCSelection(new Vector(x, 0, 0), new Vector(x, 0, 0), world);
        }

        void move(int x) {
            runner.location = new Location(world, x, 0, 0);
            area.handlePlayerMove(runner.player);
        }

        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
            for (var entry : oldMessages.entrySet())
                field(
                                ink.ziip.championshipscore.core.config.message
                                        .ParkourWarriorMessages.class,
                                entry.getKey())
                        .set(null, entry.getValue());
        }
    }

    private static final class Teams extends TeamManager {
        ChampionshipTeam team;
        int lookups;

        private Teams() {
            super(null);
        }

        @Override
        public ChampionshipTeam getTeamByPlayer(Player player) {
            lookups++;
            return team;
        }

        @Override
        public ChampionshipTeam getTeamByPlayer(UUID id) {
            return team;
        }
    }

    private static final class Team extends ChampionshipTeam {
        Team() {
            super(1, "test", "RED", "#ff5555", null);
        }
    }

    private static final class Track extends ArenaSlot<ParkourWarriorConfig> {
        final List<String> messages = new ArrayList<>();
        int ends;

        Track(TestPlugin plugin, ParkourWarriorConfig config) {
            super(plugin, GameTypeEnum.ParkourWarrior, config, ParkourWarriorSession::new);
        }

        @Override
        public GameAudience audience() {
            return new GameAudience(this) {
                @Override
                public void spectatorMessage(String message) {
                    messages.add(message);
                }
            };
        }

        @Override
        protected void logGame(Level level, String event, String message) {}

        @Override
        public void addPlayerPoints(UUID id, double points) {
            InstanceFixture.award(this, id, points);
        }
    }

    private static final class Area extends ParkourWarriorSession {
        int backTools;
        Runnable onFinishVisibility = () -> {};
        final List<Boolean> soundEvents;

        Area(SessionContext<ParkourWarriorConfig> request, List<Boolean> sounds) {
            super(request, (player, completed) -> sounds.add(completed));
            soundEvents = sounds;
        }

        @Override
        protected void beforeSettlement() {
            ((Track) slot).ends++;
            InstanceFixture.beginSettlement(slot);
        }

        @Override
        public void onSettlementStarted() {}

        @Override
        protected void publishResult() {}

        @Override
        public void giveBackToolToPlayer(Player player) {
            backTools++;
        }

        @Override
        public void hideAndShowPlayer(Player player) {
            onFinishVisibility.run();
        }
    }
}
