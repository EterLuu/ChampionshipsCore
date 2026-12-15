package ink.ziip.championshipscore.games.laserbox.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponSelection;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class LaserBoxSelectionTest {
    @Test
    void eightSecondAdmissionAndOpenMenuGraceUseTheCurrentLife() throws Exception {
        try (var f = new Fixture()) {
            set(f.round, "tick", 159);
            assertTrue(f.canSelect());
            assertTrue(f.life.openMenu(159));
            set(f.round, "tick", 200);
            assertTrue(f.canSelect());
            f.life.closeMenu(200);
            assertFalse(f.canSelect());
        }
        try (var f = new Fixture()) {
            set(f.round, "tick", 160);
            assertFalse(f.canSelect());
        }
    }

    @Test
    void preparationAllowsSelectionOnLaterRoundsWithoutACombatLife() throws Exception {
        try (var f = new Fixture()) {
            set(f.area, "round", null);
            for (var stage : List.of(GameStageEnum.PREPARATION, GameStageEnum.COUNTDOWN)) {
                InstanceFixture.stage(f.slot, stage);
                assertTrue(f.area.isGunSelectionStage());
                assertTrue(f.canSelect(null, null));
            }
        }
    }

    @Test
    void staleConnectionRunRoundLifeAndSpectatorCannotUseAnOldMenu() throws Exception {
        for (String state :
                List.of(
                        "spectator",
                        "disconnect",
                        "new-run",
                        "new-round",
                        "new-life",
                        "disposed",
                        "end",
                        "introduction")) {
            try (var f = new Fixture()) {
                assertTrue(f.canSelect());
                switch (state) {
                    case "spectator" -> f.mode = GameMode.SPECTATOR;
                    case "disconnect" -> f.connected = false;
                    case "new-run" -> set(f.slot, "startGeneration", 1L);
                    case "new-round" -> set(f.area, "round", new LaserBoxRound());
                    case "new-life" -> {
                        f.round.disconnect(f.id);
                        set(f.round, "tick", 80);
                        assertTrue(f.round.respawn(f.id));
                    }
                    case "disposed" -> set(f.slot, "disposed", true);
                    case "end" -> InstanceFixture.stage(f.slot, GameStageEnum.END);
                    case "introduction" -> markIntroduction(f.area);
                }
                assertFalse(f.canSelect(), state);
            }
        }
    }

    private static void markIntroduction(LaserBoxSession area) throws Exception {
        // This admission fixture does not run the teaching arena; GamePreparationTest owns ticks.
        Object preparation =
                ink.ziip.championshipscore.core.game.instance.InstanceFixture.preparation(
                        area.slot());
        var active = field(preparation.getClass(), "introduction");
        var constructor =
                active.getType().getDeclaredConstructor(long.class, long.class, int.class);
        constructor.setAccessible(true);
        active.set(preparation, constructor.newInstance(0L, 0L, 90));
    }

    private static final class Fixture implements AutoCloseable {
        final Object oldServer = field(Bukkit.class, "server").get(null);
        final ArenaSlot<LaserBoxConfig> slot = allocate(ArenaSlot.class);
        final LaserBoxSession area;
        final LaserBoxRound round = new LaserBoxRound();
        final UUID id = UUID.randomUUID();
        final LaserWeaponSelection life;
        final Player player;
        GameMode mode = GameMode.ADVENTURE;
        boolean connected = true;

        Fixture() throws Exception {
            World world =
                    proxy(
                            World.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getName" -> "laser";
                                        default -> throw new AssertionError(m.getName());
                                    });
            player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getGameMode" -> mode;
                                        case "getLocation" -> new Location(world, 5, 5, 5);
                                        default -> throw new AssertionError(m.getName());
                                    });
            field(Bukkit.class, "server")
                    .set(
                            null,
                            proxy(
                                    Server.class,
                                    (p, m, a) -> {
                                        if (m.getName().equals("getPlayer"))
                                            return connected ? player : null;
                                        throw new AssertionError(m.getName());
                                    }));
            var plugin = allocate(TestPlugin.class);
            var manager = allocate(GameManager.class);
            set(plugin, "loaded", true);
            set(plugin, "gameManager", manager);
            new ParticipantFixture(manager).claim(slot, id);
            set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
            set(
                    plugin,
                    "pluginMeta",
                    proxy(
                            io.papermc.paper.plugin.configuration.PluginMeta.class,
                            (p, m, a) -> "championshipscore"));
            set(slot, "plugin", plugin);
            var config = new LaserBoxConfig(plugin, "laser");
            set(config, "configuration", new org.bukkit.configuration.file.YamlConfiguration());
            config.bindActiveRuntimeWorld("laser");
            config.setAreaPos1(new Vector());
            config.setAreaPos2(new Vector(10, 10, 10));
            set(slot, "gameConfig", config);
            var right = new ChampionshipTeam(1, "right", "red", "#ffffff", Set.of(id), null) {};
            var left =
                    new ChampionshipTeam(
                            2, "left", "blue", "#ffffff", Set.of(UUID.randomUUID()), null) {};
            area =
                    new LaserBoxSession(
                            InstanceFixture.request(slot, List.of(right, left), List.of(id)));
            set(area, "round", round);
            set(
                    area,
                    "venue",
                    ink.ziip.championshipscore.core.game.venue.SingleArenaVenue.from(config));
            InstanceFixture.bind(area, GameStageEnum.PROGRESS);
            round.beginLife(id);
            life = round.selection(id);
        }

        boolean canSelect() throws Exception {
            return canSelect(round, life);
        }

        boolean canSelect(LaserBoxRound originalRound, LaserWeaponSelection originalLife)
                throws Exception {
            return new LaserBoxLoadout(area, null, null)
                    .canSelectGun(player, 0L, originalRound, originalLife);
        }

        @Override
        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
        }
    }
}
