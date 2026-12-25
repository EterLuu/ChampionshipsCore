package ink.ziip.championshipscore.games.lasershowdown.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.core.game.event.MatchProtectionTrait;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ScopedEventRouter;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.schedule.FormalRoundFixture;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.runtime.LaserChoices;
import ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class LaserShowdownPreparationTest {
    @Test
    void firstPreparationUsesFifteenSecondsAndOnlyOneEquipmentReset() throws Exception {
        var area = InstanceFixture.isolated(TestArea.class, allocate(LaserSlot.class));
        InstanceFixture.stage(area.slot(), GameStageEnum.PREPARATION);

        set(
                area,
                "areaLocations",
                new ArrayList<>(List.of(new ArrayList<>(List.of(new Location(null, 0, 0, 0))))));
        set(area, "teams", List.of());
        InstanceFixture.roster(area, List.of());
        var id = UUID.randomUUID();
        var plugin = allocate(TestPlugin.class);
        InstanceFixture.plugin(area, plugin);
        set(area.slot(), "gameTypeEnum", GameTypeEnum.LaserShowdown);
        var series = new FormalRoundFixture(plugin, GameTypeEnum.LaserShowdown);

        area.startFixture();
        assertEquals(15, area.countdownSeconds);
        assertEquals(GameStageEnum.COUNTDOWN, area.stage());
        assertTrue(field(area.getClass(), "firstRoundGunSelectionWindow").getBoolean(area));
        assertEquals(1, area.equipmentResets);
        assertEquals(0, area.modeChanges, "No roster-wide reveal before per-seat placement");

        choices(area).select(id, LaserGun.SMG);
        for (var mode :
                List.of(
                        GameRunMode.GAME,
                        GameRunMode.TEST,
                        GameRunMode.TEST_EVENT,
                        GameRunMode.DAILY)) {
            area.fixtureStage(GameStageEnum.WAITING);
            area.slot().prepareRunMode(mode);
            area.fixtureStage(GameStageEnum.PREPARATION);
            area.startFixture();
            assertEquals(15, area.countdownSeconds);
            assertEquals(LaserGun.RIFLE, choices(area).selected(id));
            choices(area).select(id, LaserGun.SMG);
        }

        for (int round : List.of(1, 2, 3, 1)) {
            area.fixtureStage(GameStageEnum.WAITING);
            area.slot().prepareRunMode(GameRunMode.EVENT);
            area.slot().applyExecutionContext(round == 1 ? series.reopen() : series.round(round));
            area.fixtureStage(GameStageEnum.PREPARATION);
            area.startFixture();
            assertEquals(round == 1 ? 15 : 5, area.countdownSeconds);
            assertEquals(round == 1 ? LaserGun.RIFLE : LaserGun.SMG, choices(area).selected(id));
            choices(area).select(id, LaserGun.SMG);
        }
        assertEquals(9, area.equipmentResets);
    }

    private static LaserChoices choices(TestArea area) throws Exception {
        return (LaserChoices) field(area.getClass(), "choices").get(area);
    }

    @Test
    void configuredSpawnListsCanBeShuffledForBothLegacyAndGeneratedMaps() throws Exception {
        withFixture(
                fixture -> {
                    var config = fixture.area.slot().getGameConfig();
                    var doc =
                            (YamlConfiguration)
                                    field(config.getClass(), "configuration").get(config);
                    doc.set(
                            "player-spawn-points.area1",
                            List.of(
                                    java.util.Map.of("x", 5, "y", 20, "z", 5, "yaw", 0, "pitch", 0),
                                    java.util.Map.of(
                                            "x", 6, "y", 20, "z", 5, "yaw", 0, "pitch", 0)));
                    config.setPlayerSpawnPoints(doc.getConfigurationSection("player-spawn-points"));
                    set(fixture.area, "teams", List.of());
                    InstanceFixture.roster(fixture.area, List.of());
                    set(fixture.area, "areaLocations", new ArrayList<>());

                    for (boolean generated : List.of(true, false)) {
                        if (!generated) config.setCopyLayoutOrigin(null);
                        fixture.area.onWorldsReady();
                        fixture.area.assignSpawnLocations();
                        @SuppressWarnings("unchecked")
                        var arenas =
                                (List<List<Location>>)
                                        field(fixture.area.getClass(), "areaLocations")
                                                .get(fixture.area);
                        assertEquals(generated ? 4 : 1, arenas.size());
                        assertTrue(arenas.stream().allMatch(spawns -> spawns.size() == 2));
                        assertEquals(
                                LocationConfig.readList(
                                        List.of(
                                                java.util.Map.of(
                                                        "x", 5, "y", 20, "z", 5, "yaw", 0, "pitch",
                                                        0),
                                                java.util.Map.of(
                                                        "x", 6, "y", 20, "z", 5, "yaw", 0, "pitch",
                                                        0))),
                                config.templateSpawns());
                        LocationConfig.writeList(
                                doc, "player-spawn-points.area1", config.templateSpawns());
                    }
                });
    }

    @Test
    void countdownAllowsRepeatedFallingAndWalkingWithinTheAssignedArena() throws Exception {
        withFixture(
                fixture -> {
                    fixture.area.fixtureStage(GameStageEnum.COUNTDOWN);
                    Location from = new Location(fixture.world, 5, 20, 5);
                    for (int step = 1; step <= 10; step++) {
                        Location to = new Location(fixture.world, 5 + step / 10D, 20 - step, 5);
                        var event = new PlayerMoveEvent(fixture.player, from, to);
                        fixture.common.onPlayerMove(event);
                        fixture.game.handleRoutedPlayerMoveHigh(event);
                        assertFalse(
                                event.isCancelled(), "normal landing must not cause a rollback");
                        assertEquals(to, event.getTo());
                        from = to;
                    }
                    assertEquals(0, fixture.area.teleports);
                    assertEquals(0, fixture.area.respawns);
                });
    }

    @Test
    void introductionOutsideTheAssignedArenaDoesNotLoopBackToItsAirborneViewpoint()
            throws Exception {
        withFixture(
                fixture -> {
                    set(fixture.area.slot(), "introductionPhase", true);
                    for (int y = 40; y > 25; y--) {
                        var event =
                                new PlayerMoveEvent(
                                        fixture.player,
                                        new Location(fixture.world, 50, y, 50),
                                        new Location(fixture.world, 50, y - 1, 50));
                        fixture.common.onPlayerMove(event);
                        fixture.game.handleRoutedPlayerMoveHigh(event);
                        assertFalse(event.isCancelled());
                    }
                    assertEquals(0, fixture.area.teleports);
                    set(fixture.area.slot(), "introductionPhase", false);
                    fixture.game.handleRoutedPlayerMoveHigh(
                            new PlayerMoveEvent(
                                    fixture.player,
                                    new Location(fixture.world, 5, 10, 5),
                                    new Location(fixture.world, 50, 10, 50)));
                    assertEquals(1, fixture.area.teleports);
                });
    }

    @Test
    void leavingTheArenaReturnsPlayersWithoutRespawningDuringCombat() throws Exception {
        withFixture(
                fixture -> {
                    var event =
                            new PlayerMoveEvent(
                                    fixture.player,
                                    new Location(fixture.world, 5, 10, 5),
                                    new Location(fixture.world, 50, 10, 50));
                    fixture.area.fixtureStage(GameStageEnum.COUNTDOWN);
                    fixture.common.onPlayerMove(event);
                    fixture.game.handleRoutedPlayerMoveHigh(event);
                    assertEquals(1, fixture.area.teleports);
                    fixture.area.fixtureStage(GameStageEnum.PROGRESS);
                    fixture.game.handleRoutedPlayerMoveHigh(event);
                    assertEquals(1, fixture.area.respawns);
                });
    }

    private record Fixture(
            TestArea area,
            Player player,
            World world,
            MatchProtectionTrait common,
            LaserShowdownEvents game) {}

    private static void withFixture(CheckedConsumer action) throws Exception {
        var serverField = field(Bukkit.class, "server");
        Object previous = serverField.get(null);
        try {
            UUID id = UUID.randomUUID();
            Player player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getGameMode" -> GameMode.ADVENTURE;
                                        default -> throw new AssertionError(m.getName());
                                    });
            World world =
                    proxy(
                            World.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getName" -> "laser";
                                        case "getMinHeight" -> -64;
                                        case "equals" -> p == a[0];
                                        case "hashCode" -> System.identityHashCode(p);
                                        default -> throw new AssertionError(m.getName());
                                    });
            serverField.set(
                    null,
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getPlayer" -> player;
                                        case "getWorld" -> world;
                                        default -> throw new AssertionError(m.getName());
                                    }));
            var plugin = allocate(TestPlugin.class);
            var manager = allocate(GameManager.class);
            set(plugin, "gameManager", manager);
            set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
            var area = InstanceFixture.isolated(TestArea.class, allocate(LaserSlot.class));
            InstanceFixture.plugin(area, plugin);
            InstanceFixture.roster(area, List.of(id));
            InstanceFixture.stage(area.slot(), GameStageEnum.PREPARATION);
            var config = allocate(LaserShowdownConfig.class);
            set(config, "configuration", new YamlConfiguration());
            config.bindActiveRuntimeWorld("laser");
            config.setArenaMin(new Vector(0, 0, 0));
            config.setArenaMax(new Vector(19, 29, 19));
            config.setCopyLayoutOrigin(new Vector(0, 0, 0));
            config.setCopyLayoutStep(new Vector(100, 0, 100));
            config.setCopySize(new Vector(20, 30, 20));
            InstanceFixture.configure(area, config);
            config.ensurePlayerSpawnPoints()
                    .set(
                            "area1",
                            List.of(
                                    java.util.Map.of(
                                            "x", 5, "y", 20, "z", 5, "yaw", 0, "pitch", 0)));
            var spawn = new Location(world, 5, 20, 5);
            set(area, "areaLocations", List.of(List.of(spawn)));

            set(area, "assignments", new LaserArenaAssignments());
            var game = new LaserShowdownEvents(area);
            action.accept(
                    new Fixture(
                            area,
                            player,
                            world,
                            new MatchProtectionTrait(
                                    plugin,
                                    area.slot(),
                                    new EventScope(
                                            new ScopedEventRouter(plugin, manager.presence()),
                                            area.run())),
                            game));
        } finally {
            serverField.set(null, previous);
        }
    }

    private interface CheckedConsumer {
        void accept(Fixture fixture) throws Exception;
    }

    private static class TestArea extends LaserShowdownSession {
        int countdownSeconds, equipmentResets, modeChanges, teleports, respawns;

        private TestArea() {
            super(null);
        }

        void fixtureStage(GameStageEnum stage) {
            InstanceFixture.stage(slot(), stage);
        }

        void startFixture() throws Exception {
            set(this, "run", slot.currentRun());
            set(this, "context", slot.getExecutionContext());
            set(
                    this,
                    "recovery",
                    InstanceFixture.recordingRecovery(
                            slot, () -> modeChanges++, () -> equipmentResets++));
            set(
                    this,
                    "audience",
                    new ink.ziip.championshipscore.core.game.instance.GameAudience(slot) {
                        @Override
                        public void preparation(String message) {}
                    });
            prepare();
        }

        @Override
        public synchronized void teleportPlayerToSpawnLocation(Player player) {
            teleports++;
        }

        @Override
        public void returnToArena(Player player) {
            respawns++;
        }
    }

    private static class LaserSlot extends ArenaSlot<LaserShowdownConfig> {
        boolean introductionPhase;

        @Override
        protected void startFinalCountdown(
                int seconds, String title, String startTitle, String subtitle, Runnable onStart) {
            ((TestArea) activeSession()).countdownSeconds = seconds;
            InstanceFixture.stage(this, GameStageEnum.COUNTDOWN);
        }

        LaserSlot() {
            super(null, null, null, null);
        }

        @Override
        public boolean isIntroductionPhase() {
            return introductionPhase;
        }

        @Override
        public ink.ziip.championshipscore.core.game.venue.VenueLayout venue() {
            return LaserShowdownManager.layout(getGameConfig());
        }
    }
}
