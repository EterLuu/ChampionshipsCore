package ink.ziip.championshipscore.api.game.spectate;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideRushArea;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

class SpectatorScopeTest {
    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void nativeModeNeverCreatesOwnershipEvenForARegisteredCompetitor(GameTypeEnum game)
            throws Exception {
        UUID id = UUID.randomUUID();
        Player nativeSpectator =
                proxy(Player.class, Map.of("getUniqueId", id, "getGameMode", GameMode.SPECTATOR));
        var server = field(Bukkit.class, "server");
        Object previous = server.get(null);
        try {
            server.set(null, proxy(Server.class, Map.of("getPlayer", nativeSpectator)));
            var plugin = allocate(ChampionshipsCore.class);
            var games = allocate(GameManager.class);
            var players = new ParticipantFixture(games);
            Map<UUID, BaseGameInstance> observers = new HashMap<>();
            set(games, "playerSpectatorStatus", observers);
            var spectators = new SpectatorManager(plugin, games);
            set(spectators, "loaded", true);
            var area = allocate(RiptideRushArea.class);
            set(area, "gameTypeEnum", game);
            assertFalse(spectators.isGameSpectator(id));
            assertTrue(spectators.isExcludedFromGameplay(id));
            for (boolean onRoster : new boolean[] {false, true}) {
                if (onRoster) players.claim(area, id);
                spectators.onGameModeChange(
                        new PlayerGameModeChangeEvent(nativeSpectator, GameMode.SPECTATOR));
                assertNull(spectators.areaOf(id));
                assertFalse(spectators.isGameSpectator(id));
                assertTrue(spectators.isExcludedFromGameplay(id));
            }
            players.clear();
            observers.put(id, area);
            assertSame(area, spectators.areaOf(id));
            assertTrue(spectators.isGameSpectator(id));
            observers.remove(id);
            assertFalse(spectators.isGameSpectator(id));
            assertTrue(spectators.isExcludedFromGameplay(id));
            assertTrue(
                    ((Map<?, ?>) field(SpectatorManager.class, "sessions").get(spectators))
                            .isEmpty());
        } finally {
            server.set(null, previous);
        }
    }

    private static <T> T proxy(Class<T> type, Map<String, ?> responses) {
        return type.cast(
                Proxy.newProxyInstance(
                        type.getClassLoader(),
                        new Class<?>[] {type},
                        (self, method, arguments) -> {
                            if (responses.containsKey(method.getName()))
                                return responses.get(method.getName());
                            if (method.getName().equals("equals")) return self == arguments[0];
                            if (method.getName().equals("hashCode"))
                                return System.identityHashCode(self);
                            throw new AssertionError(method.getName());
                        }));
    }
}
