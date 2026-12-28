package ink.ziip.championshipscore.games.frostbite.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait;
import ink.ziip.championshipscore.core.game.framework.SpatialTriggerTrait;
import ink.ziip.championshipscore.core.game.instance.GameAudience;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.util.glow.TimedPlayerGlow;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.MessageConfigurations;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

class FrostbiteRecoveryTest {
    @Test
    void interRoundResetClearsRuntimeWithoutUnloadingTheOccupiedWorld() throws Exception {
        try (var f = new Fixture()) {
            InstanceFixture.roster(f.area, new ArrayList<>());
            set(field(FrostbiteSession.class, "run").get(f.area), "nextRound", true);
            ink.ziip.championshipscore.core.game.instance.InstanceFixture.remaining(
                    f.area.slot(), 45);
            // No map lifecycle is installed: attempting to reload or unload the world fails this
            // fixture. The actual round/runtime cleanup must still run.
            f.area.resetArena();
            assertNull(field(FrostbiteSession.class, "round").get(f.area));
            assertEquals(0, f.area.remainingSeconds());
            assertTrue(f.area.slot().isRoundTransitionPending());
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = GameRunMode.class,
            names = {"GAME", "DAILY", "TEST", "TEST_EVENT"})
    void nonFormalDisconnectKeepsTheSeatAndDoesNotPayAPreStartKill(GameRunMode mode)
            throws Exception {
        for (var stage :
                List.of(
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN,
                        GameStageEnum.PROGRESS)) {
            try (var f = new Fixture()) {
                ink.ziip.championshipscore.support.TestObjects.gameMode(f.area.slot(), mode);
                InstanceFixture.stage(f.area.slot(), stage);
                f.connected = false;
                f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
                f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
                assertFalse(f.round.active(f.id), stage.name());
                assertFalse(f.round.freeze(f.other, f.id, 0, 100), stage.name());
                assertFalse(f.round.freeze(f.id, f.other, 0, 100), stage.name());
                assertTrue(f.round.kills().isEmpty());
                assertTrue(f.round.reconnect(f.id));
                assertTrue(f.round.active(f.id));
            }
        }
    }

    @Test
    void formalDisconnectKeepsSeatAndAllowsSameRoundRecoveryInEveryPreparedPhase()
            throws Exception {
        for (var stage :
                List.of(
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN,
                        GameStageEnum.PROGRESS)) {
            try (var f = new Fixture()) {
                ink.ziip.championshipscore.support.TestObjects.gameMode(
                        f.area.slot(), GameRunMode.EVENT);
                InstanceFixture.stage(f.area.slot(), stage);
                f.round.heat(f.id, 60);
                f.connected = false;
                f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
                f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
                assertFalse(f.round.active(f.id));
                assertTrue(f.round.reconnect(f.id), stage.name());
                assertTrue(f.round.active(f.id));
                assertTrue(f.round.heated(f.id, 59));
                assertFalse(f.round.heated(f.id, 60));
            }
        }
    }

    @Test
    void formalRoundContinuesWhenEveryoneIsTemporarilyDisconnected() throws Exception {
        try (var f = new Fixture()) {
            ink.ziip.championshipscore.support.TestObjects.gameMode(
                    f.area.slot(), GameRunMode.EVENT);
            f.connected = false;
            f.tick(1);
            assertEquals(GameStageEnum.PROGRESS, f.area.stage());
            assertFalse(f.round.active(f.id));
            assertFalse(f.round.active(f.other));
            assertTrue(f.round.reconnect(f.id));
            assertTrue(f.round.reconnect(f.other));
        }
    }

    @Test
    void sharedSpectatorIdentityBlocksGameplayEvenWithAdventureMode() throws Exception {
        try (var f = new Fixture()) {
            assertTrue(f.area.playing(f.player));
            f.plugin
                    .getGameManager()
                    .presence()
                    .sideline(f.id, f.area.slot(), SidelineReason.RESPAWNING);
            assertFalse(f.area.playing(f.player));
            f.plugin.getGameManager().presence().returnToField(f.id, f.area.slot());
            f.mode = GameMode.SPECTATOR;
            assertFalse(f.area.playing(f.player));
            f.mode = GameMode.ADVENTURE;
            assertTrue(f.area.playing(f.player));
            f.round.leave(f.id);
            assertFalse(f.area.playing(f.player));
        }
    }

    @Test
    void obsoleteJoinCannotTouchOldRoundOrPlayer() throws Exception {
        for (String state :
                List.of("disconnected", "disposed", "ended", "waiting", "unloaded", "new-area")) {
            try (var f = new Fixture()) {
                switch (state) {
                    case "disconnected" -> f.connected = false;
                    case "disposed" -> set(f.area.slot(), "disposed", true);
                    case "ended" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.END);
                    case "waiting" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.WAITING);
                    case "unloaded" -> set(f.plugin, "loaded", false);
                    case "new-area" -> f.owners.clear();
                }
                f.area.handlePlayerJoin(f.player);
                assertTrue(f.round.active(f.id), state);
            }
        }
    }

    @BeforeAll
    static void loadResources() throws Exception {
        MessageConfigurations.defaults();
    }

    @Test
    void eliminationGoesStraightToOneProtectedArrival() throws Exception {
        try (var f = new RespawnFixture()) {
            f.kill();
            verify(f.respawns, never()).sideline(any(), any(), any());
            verify(f.player, never()).setGameMode(GameMode.SPECTATOR);
            var order = inOrder(f.player, f.world);
            order.verify(f.player).playHurtAnimation(0F);
            order.verify(f.world).playSound(f.death, Sound.ENTITY_PLAYER_DEATH, .65F, .95F);
            order.verify(f.player).teleport(f.spawn);
            order.verify(f.player)
                    .sendTitle(contains("重新出发"), contains("Killer"), eq(0), eq(30), eq(10));
            verify(f.player).teleport(any(Location.class));
            verify(f.player).playSound(f.spawn, Sound.BLOCK_GLASS_BREAK, .5F, .7F);
            verify(f.player).playSound(f.spawn, Sound.ENTITY_PLAYER_LEVELUP, .3F, 1.35F);
            verify(f.glow).show(eq(f.player), anyCollection(), eq(60L));
            assertEquals(
                    new PotionEffect(PotionEffectType.BLINDNESS, 20, 0, false, false, false),
                    f.effects.get(PotionEffectType.BLINDNESS));
            f.assertArrival(0);
        }
    }

    @Test
    void refusedTeleportKeepsTheKillerAndStartsHeatOnlyOnRetry() throws Exception {
        try (var f = new RespawnFixture()) {
            f.refuse = true;
            f.kill();
            verify(f.respawns).sideline(f.player, SidelineReason.RESPAWNING, f.death);
            assertFalse(f.area.playing(f.player));
            assertTrue(f.pending.containsKey(f.id));
            assertFalse(f.round.heated(f.id, 0));
            verify(f.player, never())
                    .sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
            f.refuse = false;
            f.tick(10);
            f.assertArrival(10);
        }
    }

    @Test
    void pendingArrivalWaitsForReconnectionAndKeepsTheOriginalAward() throws Exception {
        try (var f = new RespawnFixture()) {
            f.refuse = true;
            f.kill();
            f.connected = false;
            f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
            f.refuse = false;
            f.tick(10);
            assertTrue(f.pending.containsKey(f.id));
            f.connected = true;
            f.area.handlePlayerJoin(f.player);
            verify(f.respawns).sideline(f.player, SidelineReason.RESPAWNING, f.spawn);
            f.tick(10);
            f.assertArrival(20);
        }
    }

    @Test
    void settlementDuringTeleportCannotReopenTheRespawn() throws Exception {
        try (var f = new RespawnFixture()) {
            doAnswer(
                            call -> {
                                InstanceFixture.stage(f.area.slot(), GameStageEnum.END);
                                f.area.beforeSettlement();
                                return true;
                            })
                    .when(f.player)
                    .teleport(any(Location.class));
            assertTrue(f.round.freeze(f.other, f.id, 0, 1));
            f.tick(1);
            assertTrue(f.pending.isEmpty());
            assertFalse(f.round.heated(f.id, 1));
            verify(f.respawns, never()).sideline(any(), any(), any());
            verify(f.player, never())
                    .sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
        }
    }

    @Test
    void unsafeSpawnsKeepRetryingWithoutRepeatedWarnings() throws Exception {
        try (var f = new RespawnFixture()) {
            when(f.air.isPassable()).thenReturn(false);
            assertDoesNotThrow(f::kill);
            assertDoesNotThrow(() -> f.tick(20));
            assertTrue(f.pending.containsKey(f.id));
            assertFalse(f.area.playing(f.player));
            verify(f.logger).log(eq(Level.WARNING), anyString());
            verify(f.player, never()).teleport(any(Location.class));
            verify(f.player, never())
                    .sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
            when(f.air.isPassable()).thenReturn(true);
            f.tick(10);
            f.assertArrival(30);
        }
    }

    @Test
    void eliminationRemovesOnlyTheVictimsProjectiles() throws Exception {
        try (var f = new RespawnFixture()) {
            Entity arrow = f.shot(f.id, FrostbiteItem.BOW);
            Entity snowball = f.shot(f.id, FrostbiteItem.AVALANCHE);
            Entity rival = f.shot(f.other, FrostbiteItem.BOW);
            f.kill();
            verify(arrow).remove();
            verify(snowball).remove();
            verify(rival, never()).remove();
            assertEquals(Set.of(rival.getUniqueId()), f.area.shots.keySet());
        }
    }

    @Test
    void cachedWaterDoesNotKillAgainUntilTheSecondTickAfterArrival() throws Exception {
        try (var f = new RespawnFixture()) {
            when(f.player.isInWater()).thenReturn(true);
            assertTrue(f.round.freeze(f.other, f.id, 0, 1));
            f.tick(2);
            f.assertArrival(1);
            f.tick(1);
            verify(f.player, times(2)).teleport(f.spawn);
            verify(f.player).sendTitle(anyString(), contains("失温倒下"), anyInt(), anyInt(), anyInt());
            assertEquals(1, f.round.kills(f.other));
        }
    }

    private static final class RespawnFixture extends Fixture {
        final World world = mock(World.class);
        final Block air = mock(Block.class);
        final Location spawn = new Location(world, 12, 64, 3);
        final Location death = new Location(world, 0, 64, 0);
        final Logger logger = mock(Logger.class);
        final TimedPlayerGlow glow = mock(TimedPlayerGlow.class);
        final RespawnAndSpectateTrait respawns =
                spy(new RespawnAndSpectateTrait(area.slot(), plugin));
        final Map<PotionEffectType, PotionEffect> effects = new HashMap<>();

        Location at = death;
        boolean refuse;

        RespawnFixture() throws Exception {
            super(mock(Player.class));
            when(player.getUniqueId()).thenReturn(id);
            when(player.getName()).thenReturn("Victim");
            when(player.getGameMode()).thenAnswer(call -> mode);
            doAnswer(call -> mode = call.getArgument(0)).when(player).setGameMode(any());
            when(player.getLocation()).thenAnswer(call -> at);
            when(player.getInventory()).thenReturn(mock(PlayerInventory.class));
            when(player.getActivePotionEffects()).thenAnswer(call -> List.copyOf(effects.values()));
            when(player.addPotionEffect(any()))
                    .thenAnswer(
                            call -> {
                                PotionEffect effect = call.getArgument(0);
                                effects.put(effect.getType(), effect);
                                return true;
                            });
            doAnswer(call -> effects.remove(call.getArgument(0)))
                    .when(player)
                    .removePotionEffect(any());
            when(player.teleport(any(Location.class)))
                    .thenAnswer(
                            call -> {
                                if (refuse) return false;
                                at = call.getArgument(0);
                                return true;
                            });
            Block floor = mock(Block.class);
            when(air.isPassable()).thenReturn(true);
            when(world.getBlockAt(any(Location.class)))
                    .thenAnswer(
                            call -> call.<Location>getArgument(0).getBlockY() >= 64 ? air : floor);

            set(plugin, "logger", logger);
            set(plugin, "teamManager", mock(TeamManager.class));
            set(plugin, "playerManager", mock(PlayerManager.class));
            when(plugin.getPlayerManager().getPlayerName(other)).thenReturn("Killer");
            set(plugin, "movementAuthority", mock(MovementAuthority.class));
            var config = mock(FrostbiteConfig.class);
            when(config.games()).thenReturn(GamesConfig.defaults());
            when(config.contains(any(), eq(0))).thenReturn(true);
            when(config.getArenaMin()).thenReturn(new org.bukkit.util.Vector());
            InstanceFixture.configure(area, config);
            set(area, "roundTeams", List.of(mock(ChampionshipTeam.class)));
            set(area, "roundSpawns", Map.of(0, List.of(spawn)));
            set(area, "triggers", new SpatialTriggerTrait());
            set(area, "audience", mock(GameAudience.class));
            set(area, "respawnGlow", glow);
            set(area, "respawns", respawns);
            // Stand in for spectator presentation and release only on the managed fallback.
            var presence = plugin.getGameManager().presence();
            doAnswer(
                            call -> {
                                presence.sideline(id, area.slot(), call.getArgument(1));
                                player.setGameMode(GameMode.SPECTATOR);
                                return null;
                            })
                    .when(respawns)
                    .sideline(eq(player), any(), any());
            doAnswer(
                            call -> {
                                if (mode != GameMode.SPECTATOR) return call.callRealMethod();
                                if (call.<BooleanSupplier>getArgument(1).getAsBoolean()) {
                                    player.setGameMode(call.getArgument(2));
                                    call.<Runnable>getArgument(3).run();
                                    presence.returnToField(id, area.slot());
                                }
                                return null;
                            })
                    .when(respawns)
                    .restore(eq(player), any(), any(), any());
        }

        void kill() {
            area.handleElimination(round.instantKill(other, id, area.tick), id);
        }

        Entity shot(UUID owner, FrostbiteItem type) {
            var entity = mock(Entity.class);
            UUID key = UUID.randomUUID();
            when(entity.getUniqueId()).thenReturn(key);
            entities.put(key, entity);
            area.shots.put(key, new FrostbiteSession.Shot(owner, type, 0, 100));
            return entity;
        }

        void assertArrival(int tick) {
            assertTrue(area.playing(player));
            assertEquals(GameMode.ADVENTURE, mode);
            assertEquals(spawn, at);
            assertFalse(pending.containsKey(id));
            assertEquals(1, round.kills(other));
            var game = GamesConfig.defaults().frostbiteShowdown();
            assertEquals(game.scoring().kill(), area.slot().playerPoints(other));
            int seconds = game.rules().heatSeconds();
            assertTrue(round.heated(id, tick + seconds * 20 - 1));
            assertFalse(round.heated(id, tick + seconds * 20));
            var subtitle = ArgumentCaptor.forClass(String.class);
            verify(player).sendTitle(anyString(), subtitle.capture(), anyInt(), anyInt(), anyInt());
            assertTrue(subtitle.getValue().contains("Killer"));
            assertTrue(subtitle.getValue().contains("保温 " + seconds + " 秒"));
        }
    }

    private static class Fixture implements AutoCloseable {
        final Object oldServer;
        final Map<UUID, Entity> entities = new HashMap<>();
        final Map<UUID, UUID> pending = new HashMap<>();
        final UUID id = UUID.randomUUID();
        final UUID other = UUID.randomUUID();
        final List<List<UUID>> teams = List.of(List.of(id), List.of(other));
        final FrostbiteRound round = new FrostbiteRound(teams, 0);
        final FrostbiteSession area = InstanceFixture.isolated(FrostbiteSession.class);
        final TestPlugin plugin = allocate(TestPlugin.class);
        final ParticipantFixture owners;

        final Player player;
        GameMode mode = GameMode.ADVENTURE;
        boolean connected = true;

        Fixture() throws Exception {
            this(null);
        }

        Fixture(Player competitor) throws Exception {
            oldServer = field(Bukkit.class, "server").get(null);
            player = competitor != null ? competitor : proxy(Player.class, this::strictPlayer);
            field(Bukkit.class, "server")
                    .set(
                            null,
                            Proxy.newProxyInstance(
                                    Server.class.getClassLoader(),
                                    new Class<?>[] {Server.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getEntity" -> entities.get(a[0]);
                                                case "createBlockData" -> null;
                                                case "getPlayer" ->
                                                        connected && id.equals(a[0])
                                                                ? player
                                                                : null;
                                                default -> throw new AssertionError(m.getName());
                                            }));
            set(plugin, "loaded", true);
            var manager = allocate(GameManager.class);
            set(plugin, "gameManager", manager);
            owners = new ParticipantFixture(manager);
            var spectators = new SpectatorManager(plugin, manager);

            set(spectators, "loaded", true);
            set(manager, "spectatorManager", spectators);
            InstanceFixture.plugin(area, plugin);
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
            ink.ziip.championshipscore.support.TestObjects.gameMode(area.slot(), GameRunMode.GAME);
            InstanceFixture.roster(area, List.of(id, other));
            set(area, "round", round);
            set(area, "pendingRespawns", pending);
            owners.claim(area.slot(), id);
            for (String name :
                    List.of(
                            "ignoreLiquidsThrough",
                            "pickupArenaOffsets",
                            "freezeLocations",
                            "invisibleUntil",
                            "collisionBefore",
                            "meleeCooldown",
                            "useCooldown",
                            "fullPickupHintAt",
                            "avalancheClouds")) set(area, name, new HashMap<>());
            set(area, "props", new ArrayList<>());
            set(area, "shots", new HashMap<>());
            set(area, "zones", new ArrayList<>());
            set(area, "pickups", new ArrayList<>());
            set(area, "supplyHints", new GamePickup.Hints());
        }

        void tick(int count) throws Exception {
            Method tick = FrostbiteSession.class.getDeclaredMethod("tickRound");
            tick.setAccessible(true);
            for (int i = 0; i < count; i++) tick.invoke(area);
        }

        private Object strictPlayer(Object player, Method method, Object[] args) {
            return switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getGameMode" -> mode;
                default ->
                        throw new AssertionError("Unexpected player mutation: " + method.getName());
            };
        }

        @Override
        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
        }
    }

    @Test
    void unexpectedDeathKeepsSeatAndSchedulesAutoRespawn() throws Exception {
        for (var phase :
                List.of(
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN,
                        GameStageEnum.PROGRESS)) {
            try (var f = new Fixture()) {
                InstanceFixture.stage(f.area.slot(), phase);
                f.connected = false;
                var scheduler =
                        org.mockito.Mockito.mock(org.bukkit.scheduler.BukkitScheduler.class);
                set(f.area.slot(), "scheduler", scheduler);
                var event =
                        org.mockito.Mockito.mock(org.bukkit.event.entity.PlayerDeathEvent.class);
                org.mockito.Mockito.when(event.getEntity()).thenReturn(f.player);
                f.area.handlePlayerDeath(event);
                org.mockito.Mockito.verify(scheduler)
                        .runTaskLater(
                                org.mockito.Mockito.eq(f.plugin),
                                org.mockito.Mockito.any(Runnable.class),
                                org.mockito.Mockito.eq(1L));
                assertTrue(f.round.reconnect(f.id));
                assertTrue(f.round.kills().isEmpty());
            }
        }
    }
}
