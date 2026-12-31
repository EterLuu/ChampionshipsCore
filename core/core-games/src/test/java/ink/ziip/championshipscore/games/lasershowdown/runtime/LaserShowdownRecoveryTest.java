package ink.ziip.championshipscore.games.lasershowdown.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.runtime.LaserChoices;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponSelection;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.lasershowdown.mechanics.LaserSpawnSelector;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.*;
import java.util.*;

class LaserShowdownRecoveryTest {
    @Test
    void rejoinWaitsHiddenThenMovesBeforeEquippingExactlyOnce() throws Exception {
        try (Fixture f = new Fixture();
                var messages =
                        mockStatic(
                                ink.ziip.championshipscore.games.laser.presentation
                                        .LaserCombatMessages.class)) {
            var respawns =
                    mock(
                            ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait
                                    .class);
            set(
                    f.area,
                    "kits",
                    mock(
                            ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait
                                    .class));
            set(f.area, "respawns", respawns);
            doAnswer(
                            invocation -> {
                                f.mode = GameMode.SPECTATOR;
                                return null;
                            })
                    .when(respawns)
                    .sideline(f.player, SidelineReason.RESPAWNING, null);
            f.state.die(100);
            set(f.area, "laserTick", 179);
            f.area.handlePlayerJoin(f.player);
            assertEquals(GameMode.SPECTATOR, f.mode);
            assertEquals(0, f.area.presentations);
            f.mode = GameMode.ADVENTURE;
            set(f.area, "laserTick", 181);
            f.area.handlePlayerJoin(f.player);
            assertEquals(GameMode.SPECTATOR, f.area.modeWhenMoved);
            assertEquals(GameMode.ADVENTURE, f.mode);
            assertEquals(1, f.area.presentations);
            assertNull(f.state.respawnAt());
        }
    }

    @Test
    void boundaryReturnPreservesHealthAmmoProtectionAndLife() throws Exception {
        try (Fixture f = new Fixture()) {
            f.area.returnToArena(f.player);
            assertEquals(1, f.area.teleports);
            f.assertPreserved();
        }
    }

    @Test
    void directRespawnCannotRefreshALivingPlayerOrSkipDeathWait() throws Exception {
        try (Fixture f = new Fixture()) {
            f.area.respawnPlayer(f.player);
            assertEquals(0, f.area.teleports);
            f.assertPreserved();
            f.state.die(100);
            f.mode = GameMode.SPECTATOR;
            f.area.respawnPlayer(f.player);
            assertEquals(180, f.state.respawnAt());
            assertEquals(GameMode.SPECTATOR, f.mode);
            assertEquals(0, f.area.teleports);
            f.assertPreserved();
        }
    }

    @Test
    void nativeSpectatorModeMustEndBeforeTheEligibilityCheckAtTheDeadline() throws Exception {
        try (Fixture f = new Fixture()) {
            f.state.die(100);
            f.mode = GameMode.SPECTATOR;
            set(f.area, "laserTick", 180);
            f.area.respawnPlayer(f.player);
            assertEquals(GameMode.ADVENTURE, f.mode);
            assertEquals(GameMode.SPECTATOR, f.area.modeWhenMoved);
            assertNull(f.state.respawnAt());
            assertEquals(1, f.area.teleports);
            assertEquals(1, f.area.presentations);
            f.area.respawnPlayer(f.player);
            assertEquals(1, f.area.presentations);
        }
    }

    @Test
    void rejectedRespawnKeepsTheDeadlineAndDoesNotPresentALife() throws Exception {
        try (Fixture f = new Fixture()) {
            f.state.die(100);
            f.mode = GameMode.SPECTATOR;
            set(f.area, "laserTick", 180);
            f.area.rejectMove = true;
            f.area.respawnPlayer(f.player);
            assertEquals(GameMode.SPECTATOR, f.area.modeWhenMoved);
            assertEquals(GameMode.SPECTATOR, f.mode);
            assertEquals(180, f.state.respawnAt());
            assertEquals(0, f.area.presentations);
            f.area.rejectMove = false;
            f.area.respawnPlayer(f.player);
            assertEquals(1, f.area.presentations);
        }
    }

    @Test
    void spectatorsDisposedEndedAndReplacedConnectionsCannotReturn() throws Exception {
        for (String state : List.of("spectator", "disposed", "ended", "connection", "waiting")) {
            try (Fixture f = new Fixture()) {
                switch (state) {
                    case "spectator" -> f.mode = GameMode.SPECTATOR;
                    case "disposed" -> set(f.area.slot(), "disposed", true);
                    case "ended" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.END);
                    case "connection" -> f.connected = false;
                    case "waiting" -> f.state.die(100);
                }
                f.area.returnToArena(f.player);
                f.area.respawnPlayer(f.player);
                assertEquals(0, f.area.teleports, state);
                f.assertPreserved();
            }
        }
    }

    @Test
    void menuAdmissionRequiresTheOriginalConnectionRunAndLife() throws Exception {
        var select =
                LaserShowdownSession.class.getDeclaredMethod(
                        "canSelectGun", Player.class, long.class, LaserWeaponSelection.class);
        select.setAccessible(true);
        for (String state :
                List.of(
                        "spectator",
                        "disposed",
                        "ended",
                        "connection",
                        "new-run",
                        "new-life",
                        "introduction")) {
            try (Fixture f = new Fixture()) {
                assertEquals(true, select.invoke(f.area, f.player, 0L, f.life));
                switch (state) {
                    case "spectator" -> f.mode = GameMode.SPECTATOR;
                    case "disposed" -> set(f.area.slot(), "disposed", true);
                    case "ended" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.END);
                    case "connection" -> f.connected = false;
                    case "new-run" -> set(f.area.slot(), "startGeneration", 1L);
                    case "new-life" -> f.state.beginLife(100);
                    case "introduction" -> set(f.area.slot(), "introductionPhase", true);
                }
                assertEquals(false, select.invoke(f.area, f.player, 0L, f.life), state);
            }
        }
    }

    @Test
    void menuGraceAndOldCloseCannotAffectTheNextLife() throws Exception {
        try (Fixture f = new Fixture()) {
            var select =
                    LaserShowdownSession.class.getDeclaredMethod(
                            "canSelectGun", Player.class, long.class, LaserWeaponSelection.class);
            select.setAccessible(true);
            assertTrue(f.life.openMenu(159));
            set(f.area, "laserTick", 200);
            assertEquals(true, select.invoke(f.area, f.player, 0L, f.life));
            f.state.beginLife(200);
            var next = f.state.life();
            assertTrue(next.openMenu(201));
            var close =
                    LaserShowdownSession.class.getDeclaredMethod(
                            "closeGunMenu", Player.class, long.class, LaserWeaponSelection.class);
            close.setAccessible(true);
            close.invoke(f.area, f.player, 0L, f.life);
            assertTrue(next.canSelect(400), "old close must not remove the new menu's grace");
            assertEquals(false, select.invoke(f.area, f.player, 0L, f.life));
        }
    }

    @Test
    void expiredOfflineSeatDropsAllPersonalStateAndCannotRespawn() throws Exception {
        try (Fixture f = new Fixture()) {
            f.choices.select(f.id, LaserGun.SMG);
            f.scores.elimination(f.id, f.team);
            f.state.die(100);
            f.connected = false;
            f.area.removeRuntimePlayers(Set.of(f.id));
            f.connected = true;
            f.area.removeRuntimePlayers(Set.of(f.id));
            assertTrue(f.area.participants().isEmpty());
            assertNull(f.assignments.seat(f.id));
            assertEquals(1, f.area.getTeamScore(f.team));
            assertEquals(0, f.area.getPlayerIndividualKills(f.player));
            assertEquals(LaserGun.RIFLE, f.choices.selected(f.id));
            assertEquals(LaserGun.RIFLE.magazine(), f.weapons.ammo(f.id, LaserGun.RIFLE));
            set(f.area, "laserTick", 250);
            f.area.respawnPlayer(f.player);
            assertEquals(0, f.area.teleports);
        }
    }

    @Test
    void deathWaitCannotBeExtendedByDuplicateEventsAndNextLifeDoesNotInheritEffects() {
        var state = new LaserRoundPlayer();
        state.beginLife(10);
        var first = state.life();
        assertTrue(state.alive());
        assertEquals(1, state.protection(89));
        assertEquals(0, state.protection(90));
        state.takeHit(90, 100);
        state.aimUntil(120);
        state.die(90);
        state.die(92);
        assertFalse(state.alive());
        assertEquals(170, state.respawnAt());
        assertTrue(state.slowed(91));
        state.beginLife(170);
        assertTrue(state.alive());
        assertNull(state.respawnAt());
        assertFalse(state.aiming(91));
        assertFalse(state.slowed(91));
        assertEquals(80, state.protection(170));
        assertEquals(100D, state.health());
        assertNotSame(first, state.life());
    }

    private static class Area extends LaserShowdownSession {
        int teleports, presentations;
        GameMode modeWhenMoved;
        boolean rejectMove;

        @Override
        public boolean notInPlayerArena(Player player, Location location) {
            return false;
        }

        @Override
        void presentRespawn(Player player) {
            presentations++;
        }

        private Area() {
            super(null);
        }

        @Override
        synchronized boolean moveToSpawn(Player player) {
            modeWhenMoved = player.getGameMode();
            teleports++;
            return !rejectMove;
        }
    }

    private static class Fixture implements AutoCloseable {
        final Object oldServer;
        final UUID id = UUID.randomUUID();
        final Area area;
        final Player player;
        final LaserArenaAssignments assignments;
        final LaserRoundPlayer state;
        final LaserWeaponSelection life;
        final ChampionshipTeam team =
                new ChampionshipTeam(1, "one", "red", "#ff0000", Set.of(id), null) {};
        final LaserChoices choices = new LaserChoices();
        final LaserShowdownScores scores = new LaserShowdownScores();
        final LaserWeaponState weapons = new LaserWeaponState();
        GameMode mode = GameMode.ADVENTURE;
        boolean connected = true;

        Fixture() throws Exception {
            oldServer = field(Bukkit.class, "server").get(null);
            player =
                    (Player)
                            Proxy.newProxyInstance(
                                    Player.class.getClassLoader(),
                                    new Class<?>[] {Player.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getUniqueId" -> id;
                                                case "getHealth" -> 1.0;
                                                case "isDead" -> false;
                                                case "getAttribute", "setExp" -> null;
                                                case "getGameMode" -> mode;
                                                case "setGameMode" -> {
                                                    mode = (GameMode) a[0];
                                                    yield null;
                                                }
                                                case "setVelocity",
                                                        "setFallDistance",
                                                        "setLevel",
                                                        "getLocation" ->
                                                        null;
                                                default ->
                                                        throw new AssertionError(
                                                                "Unexpected recovery mutation: "
                                                                        + m.getName());
                                            });
            field(Bukkit.class, "server")
                    .set(
                            null,
                            Proxy.newProxyInstance(
                                    Server.class.getClassLoader(),
                                    new Class<?>[] {Server.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getPlayer" -> connected ? player : null;
                                                default -> throw new AssertionError(m.getName());
                                            }));
            var plugin = allocate(TestPlugin.class);
            set(plugin, "movementAuthority", new MovementAuthority());
            set(plugin, "loaded", true);
            var manager = allocate(GameManager.class);
            set(plugin, "gameManager", manager);
            set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
            area = InstanceFixture.isolated(Area.class, allocate(LaserSlot.class));
            InstanceFixture.plugin(area, plugin);
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
            InstanceFixture.roster(area, new ArrayList<>(List.of(id)));
            new ParticipantFixture(manager).claim(area.slot(), id);
            var rival = UUID.randomUUID();
            assignments =
                    LaserArenaAssignments.assign(
                            List.of(
                                    List.of(
                                            new Location(null, 1, 2, 3),
                                            new Location(null, 2, 2, 3))),
                            List.of(0),
                            List.of(
                                    team,
                                    new ChampionshipTeam(
                                            2, "two", "blue", "#0000ff", Set.of(rival), null) {}),
                            Set.of(id, rival));
            state = assignments.player(id);
            state.beginLife(0);
            life = state.life();
            state.takeHit(90, 63);
            set(area, "assignments", assignments);
            set(area, "weapons", weapons);
            set(area, "scores", scores);
            set(area, "choices", choices);
            set(area, "spawnSelector", new LaserSpawnSelector());
            set(area, "laserTick", 100);
            weapons.setAmmo(id, 3);
        }

        void assertPreserved() {
            assertEquals(40, state.protection(40));
            assertEquals(37D, state.health());
            assertEquals(3, weapons.ammo(id, LaserGun.RIFLE));
            assertSame(life, state.life());
        }

        @Override
        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
        }
    }

    private static class LaserSlot extends ArenaSlot<LaserShowdownConfig> {
        boolean introductionPhase;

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
