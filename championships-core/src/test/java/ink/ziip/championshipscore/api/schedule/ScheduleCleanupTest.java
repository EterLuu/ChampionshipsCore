package ink.ziip.championshipscore.api.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.bukkit.Server;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

class ScheduleCleanupTest {
    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"BattleBox", "ParkourTag", "HotyCodyDusky", "LaserBox"})
    void stoppingCustomScheduleReleasesBothKindsOfHoldsAndCancelsClocks(GameTypeEnum game)
            throws Exception {
        var f = new Fixture(game);
        f.manager.getClass().getMethod("endSchedule").invoke(f.manager);
        f.assertReleased();
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"BattleBox", "ParkourTag"})
    void failedPairingStartUsesTheSameCompleteCleanup(GameTypeEnum game) throws Exception {
        var f = new Fixture(game);
        var reject = RoundSchedule.class.getDeclaredMethod("reject", long.class, Throwable.class);
        reject.setAccessible(true);
        reject.invoke(f.manager, 0L, new IllegalStateException("fixture failed start"));
        f.assertReleased();
    }

    private static final class Fixture {
        final GameTypeEnum game;
        final Object manager;
        final Game games;
        final AtomicInteger cancellations = new AtomicInteger();

        Fixture(GameTypeEnum game) throws Exception {
            this.game = game;
            var plugin = allocate(ChampionshipsCore.class);
            var scheduler = proxy(BukkitScheduler.class, (p, m, a) -> null);
            var server =
                    proxy(
                            Server.class,
                            (p, m, a) -> m.getName().equals("getScheduler") ? scheduler : null);
            set(plugin, "server", server);
            set(plugin, "logger", Logger.getAnonymousLogger());
            games = allocate(Game.class);
            games.spectators = new ArrayList<>();
            var area = allocate(Area.class);
            set(area, "gameTypeEnum", game);
            area.releases = games.spectators;
            gameMode(area, ink.ziip.championshipscore.api.game.model.GameRunMode.EVENT);
            ink.ziip.championshipscore.api.game.spectate.SpectatorFixture.assign(
                    games, UUID.randomUUID(), area);
            games.getSpectatorManager().routes().hold(area);
            games.participants = new ArrayList<>();
            set(plugin, "gameManager", games);
            set(plugin, "scheduleManager", new ScheduleManager(plugin));
            manager = FormalScheduleRegistry.create(plugin).get(game);
            set(manager, "enabled", true);
            BukkitTask task =
                    proxy(
                            BukkitTask.class,
                            (p, m, a) -> {
                                if (m.getName().equals("cancel")) cancellations.incrementAndGet();
                                return null;
                            });
            set(manager, "enabled", true);
            set(manager, "clock", task);
        }

        void assertReleased() throws Exception {
            assertEquals(List.of(game), games.participants);
            assertEquals(List.of(game), games.spectators);
            assertEquals(1, cancellations.get());
            assertFalse((boolean) manager.getClass().getMethod("isEnabled").invoke(manager));
        }
    }

    private static final class Area
            extends ink.ziip.championshipscore.api.game.battlebox.runtime.BattleBoxArea {
        List<GameTypeEnum> releases;

        Area() {
            super(null, null);
        }

        @Override
        public void removeSpectator(UUID id) {
            releases.add(getGameTypeEnum());
        }
    }

    private static final class Game extends GameManager {
        List<GameTypeEnum> spectators, participants;

        private Game() {
            super(null);
        }

        @Override
        public void releaseRoundTransitionHolds(GameTypeEnum game) {
            participants.add(game);
        }
    }
}
