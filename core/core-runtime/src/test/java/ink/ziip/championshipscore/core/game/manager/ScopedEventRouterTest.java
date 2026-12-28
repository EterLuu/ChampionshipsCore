package ink.ziip.championshipscore.core.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.core.game.event.MatchProtectionTrait;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.*;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.world.WorldSaveEvent;
import org.bukkit.plugin.*;
import org.junit.jupiter.api.Test;

import java.util.*;

class ScopedEventRouterTest {
    private static final class Arena extends TestArena {
        private Arena() {
            super(null, null);
        }

        String world;
        Hooks hooks;
        EventScope scope;

        @Override
        public String getWorldName() {
            return world;
        }

        void stage(GameStageEnum stage) {
            transitionTo(stage);
            if (stage == GameStageEnum.LOADING) {
                scope = new EventScope(plugin.getGameManager().getEventRouter(), currentRun());
                scope.listen(hooks);
            }
        }
    }

    private static final class Hooks implements Listener {
        int count;

        @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
        public void move(PlayerMoveEvent event) {
            count++;
        }

        @EventHandler
        public void projectile(ProjectileHitEvent event) {
            count++;
        }

        @EventHandler
        public void world(WorldSaveEvent event) {
            count++;
        }

        @EventHandler
        public void join(PlayerJoinEvent event) {
            count++;
        }

        @EventHandler
        public void quit(PlayerQuitEvent event) {
            count++;
        }

        @EventHandler
        public void respawn(PlayerRespawnEvent event) {
            count++;
        }
    }

    private final UUID id = UUID.randomUUID();
    private final Player player = player(id, GameMode.ADVENTURE);

    private record Route(Class<?> type, EventPriority priority) {}

    private final Map<Route, EventExecutor> routes = new HashMap<>();
    private final GameManager games;
    private final TestPlugin core;
    private final ScopedEventRouter router;
    private final ActorPresenceRegistry actors;

    ScopedEventRouterTest() throws Exception {
        var manager =
                proxy(
                        PluginManager.class,
                        (self, method, args) -> {
                            assertEquals("registerEvent", method.getName());
                            var route = new Route((Class<?>) args[0], (EventPriority) args[2]);
                            assertNull(routes.put(route, (EventExecutor) args[3]));
                            return null;
                        });
        var server = proxy(Server.class, (self, method, args) -> manager);
        var plugin = proxy(Plugin.class, (self, method, args) -> server);
        core = allocate(TestPlugin.class);
        games = allocate(GameManager.class);
        set(core, "gameManager", games);
        set(games, "plugin", core);
        actors = games.presence();
        router = new ScopedEventRouter(plugin, actors);
        set(games, "eventRouter", router);
    }

    private Arena arena(String world, Hooks hooks) throws Exception {
        var area = allocate(Arena.class);
        set(area, "plugin", core);
        area.hooks = hooks;
        set(area, "gameTypeEnum", GameTypeEnum.ParkourWarrior);
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        area.world = world;
        return area;
    }

    private static Player player(UUID id, GameMode mode) {
        return proxy(
                Player.class,
                (self, method, args) ->
                        switch (method.getName()) {
                            case "getUniqueId" -> id;
                            case "getGameMode" -> mode;
                            default -> null;
                        });
    }

    private void fire(Event event) throws EventException {
        boolean subscribed = false;
        for (var priority : EventPriority.values()) {
            var executor = routes.get(new Route(event.getClass(), priority));
            if (executor != null) {
                subscribed = true;
                executor.execute(router, event);
            }
        }
        assertTrue(subscribed);
    }

    private PlayerMoveEvent movement(Player who) {
        return new PlayerMoveEvent(who, new Location(null, 0, 0, 0), new Location(null, 1, 0, 0));
    }

    @Test
    void onlyTheAdmittedRunReceivesEventsAndResetAndDisposalDetachIt() throws Exception {
        var hooks = new Hooks();
        var area = arena("main", hooks);
        actors.claim(area, List.of(id), false);
        assertNull(router.activeArea(id));
        assertTrue(routes.isEmpty());
        var others = new Hooks();
        for (int i = 0; i < 67; i++) arena("copy", others).stage(GameStageEnum.LOADING);
        assertEquals(6, routes.size());
        assertTrue(routes.containsKey(new Route(PlayerMoveEvent.class, EventPriority.HIGH)));
        fire(movement(player));
        assertEquals(0, hooks.count);
        area.stage(GameStageEnum.LOADING);
        var cancelled = movement(player);
        cancelled.setCancelled(true);
        fire(cancelled);
        fire(movement(player));
        assertEquals(1, hooks.count);
        assertEquals(0, others.count);
        area.stage(GameStageEnum.WAITING);
        assertNull(router.activeArea(id));
        fire(movement(player));
        area.stage(GameStageEnum.LOADING);
        fire(movement(player));
        assertEquals(2, hooks.count);
        area.dispose();
        assertNull(router.activeArea(id));
        fire(movement(player));
        fire(world("main"));
        assertEquals(2, hooks.count);
    }

    private WorldSaveEvent world(String name) {
        return new WorldSaveEvent(proxy(World.class, (self, method, args) -> name));
    }

    @Test
    void intermissionProtectionOutlivesTheBindingWithoutCallingIdleHandlers() throws Exception {
        var hooks = new Hooks();
        var area = arena("main", hooks);
        actors.claim(area, List.of(id), false);
        area.stage(GameStageEnum.LOADING);
        area.scope.protect(new MatchProtectionTrait(core, area, area.scope));
        assertTrue(routes.containsKey(new Route(PlayerMoveEvent.class, EventPriority.LOW)));
        actors.release(area, List.of(id), true, Map.of());
        area.stage(GameStageEnum.WAITING);
        var drop =
                new PlayerDropItemEvent(
                        player, proxy(org.bukkit.entity.Item.class, (self, method, args) -> null));
        fire(drop);
        assertTrue(drop.isCancelled());
        fire(movement(player));
        assertEquals(0, hooks.count);
    }

    @Test
    void worldEventsReachOnlyActiveCopiesInThatWorld() throws Exception {
        var hooks = new Hooks();
        var first = arena("race", hooks);
        var second = arena("race", hooks);
        first.stage(GameStageEnum.LOADING);
        second.stage(GameStageEnum.LOADING);
        arena("other", hooks).stage(GameStageEnum.LOADING);
        fire(world("race"));
        assertEquals(2, hooks.count);
        first.stage(GameStageEnum.WAITING);
        fire(world("race"));
        assertEquals(3, hooks.count);
        actors.claim(second, List.of(id), false);
        actors.release(second, List.of(id), false, Map.of());
        fire(movement(player));
        assertEquals(3, hooks.count);
    }

    @Test
    void exclusionIncludesProjectileSourceAndTargetButPreservesRecovery() throws Exception {
        var hooks = new Hooks();
        var area = arena("race", hooks);
        actors.claim(area, List.of(id), false);
        area.stage(GameStageEnum.LOADING);
        var arrow = proxy(Projectile.class, (self, method, args) -> player);
        fire(new ProjectileHitEvent(arrow, null, null, null));
        fire(movement(player(id, GameMode.SPECTATOR)));
        var spectator = player(UUID.randomUUID(), GameMode.ADVENTURE);
        actors.watch(spectator.getUniqueId(), area);
        fire(new ProjectileHitEvent(arrow, spectator, null, null));
        actors.sideline(id, area, SidelineReason.ELIMINATED);
        fire(new ProjectileHitEvent(arrow, null, null, null));
        fire(movement(player));
        assertEquals(1, hooks.count);
        fire(new PlayerJoinEvent(player, (net.kyori.adventure.text.Component) null));
        fire(
                new PlayerQuitEvent(
                        player,
                        (net.kyori.adventure.text.Component) null,
                        org.bukkit.event.player.PlayerQuitEvent.QuitReason.DISCONNECTED));
        fire(
                new PlayerRespawnEvent(
                        player,
                        new Location(null, 0, 0, 0),
                        false,
                        false,
                        false,
                        PlayerRespawnEvent.RespawnReason.DEATH));
        assertEquals(4, hooks.count);
    }
}
