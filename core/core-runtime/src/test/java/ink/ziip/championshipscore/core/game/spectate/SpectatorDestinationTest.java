package ink.ziip.championshipscore.core.game.spectate;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;

class SpectatorDestinationTest {
    @Test
    void dodgeboltUsesStandsWhileOtherGamesPreferLivePlayers() throws Exception {
        var serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object previous = serverField.get(null);
        var modes = new HashMap<UUID, GameMode>();
        Player viewer = player("Viewer", 0, modes);
        Player live = player("Live", 10, modes);
        Player other = player("OtherArena", 20, modes);
        Player eliminated = player("Eliminated", 30, modes);
        Player spectator = player("Spectator", 40, modes);
        List<Player> online = List.of(viewer, live, other, eliminated, spectator);
        try {
            serverField.set(
                    null,
                    Proxy.newProxyInstance(
                            Server.class.getClassLoader(),
                            new Class<?>[] {Server.class},
                            (self, method, args) ->
                                    switch (method.getName()) {
                                        case "getOnlinePlayers" -> online;
                                        case "getPlayer" ->
                                                online.stream()
                                                        .filter(
                                                                p ->
                                                                        p.getUniqueId()
                                                                                .equals(args[0]))
                                                        .findFirst()
                                                        .orElse(null);
                                        default -> null;
                                    }));
            var plugin = allocate(TestPlugin.class);
            var game = allocate(GameManager.class);
            var manager = new SpectatorManager(plugin, game);
            set(SpectatorManager.class, manager, "gameManager", game);
            set(SpectatorManager.class, manager, "sessions", new HashMap<>());
            ink.ziip.championshipscore.support.TestObjects.set(plugin, "gameManager", game);
            set(GameManager.class, game, "spectatorManager", manager);
            for (var type : GameTypeEnum.values()) {
                var area = allocate(TestArea.class);
                set(
                        ink.ziip.championshipscore.core.game.instance.SlotLifecycle.class,
                        area,
                        "plugin",
                        plugin);
                set(
                        ink.ziip.championshipscore.core.game.instance.SlotLifecycle.class,
                        area,
                        "gameTypeEnum",
                        type);
                area.roster = Set.of(live.getUniqueId(), eliminated.getUniqueId());
                var registry = new ParticipantFixture(game);
                registry.claim(area, live.getUniqueId(), eliminated.getUniqueId());
                registry.claim(allocate(TestArea.class), other.getUniqueId());
                manager.routes().reset();
                manager.routes().assign(viewer.getUniqueId(), area);
                manager.routes().assign(spectator.getUniqueId(), area);
                modes.put(live.getUniqueId(), GameMode.ADVENTURE);
                modes.put(eliminated.getUniqueId(), GameMode.SPECTATOR);
                area.world = "arena";
                assertEquals(
                        area.getSpectatorSpawnLocation(), manager.defaultDestination(viewer, area));
                area.world = "lobby";
                var expected =
                        type == GameTypeEnum.Dodgebolt
                                ? area.getSpectatorSpawnLocation()
                                : live.getLocation();
                assertEquals(expected, manager.defaultDestination(viewer, area));
                registry.spectating(eliminated.getUniqueId(), area, true);
                assertEquals(expected, manager.defaultDestination(eliminated, area));
                game.presence().release(area, List.of(eliminated.getUniqueId()), true, Map.of());
                assertEquals(
                        area.getSpectatorSpawnLocation(),
                        manager.defaultDestination(eliminated, area));
                modes.put(live.getUniqueId(), GameMode.SPECTATOR);
                assertEquals(
                        area.getSpectatorSpawnLocation(), manager.defaultDestination(viewer, area));
            }
        } finally {
            serverField.set(null, previous);
        }
    }

    private static final class TestArea extends TestArena {
        Set<UUID> roster;
        String world;

        @Override
        public String getWorldName() {
            return world;
        }

        private TestArea() {
            super(null, null);
        }

        @Override
        public boolean notAreaPlayer(Player player) {
            return !roster.contains(player.getUniqueId());
        }

        @Override
        public Location getSpectatorSpawnLocation() {
            return new Location(null, 99, 0, 0);
        }
    }

    private static Player player(String name, int x, Map<UUID, GameMode> modes) {
        UUID id = UUID.randomUUID();
        modes.put(id, GameMode.ADVENTURE);
        World world = org.mockito.Mockito.mock(World.class);
        org.mockito.Mockito.when(world.getName()).thenReturn("lobby");
        return (Player)
                Proxy.newProxyInstance(
                        Player.class.getClassLoader(),
                        new Class<?>[] {Player.class},
                        (self, method, args) ->
                                switch (method.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getName" -> name;
                                    case "getWorld" -> world;
                                    case "getLocation" -> new Location(world, x, 0, 0);
                                    case "getGameMode" -> modes.get(id);
                                    case "isDead" -> false;
                                    default -> null;
                                });
    }

    private static void set(Class<?> type, Object target, String name, Object value)
            throws Exception {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
