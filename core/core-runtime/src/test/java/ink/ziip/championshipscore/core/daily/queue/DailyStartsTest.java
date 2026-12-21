package ink.ziip.championshipscore.core.daily.queue;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.daily.DailyGameAdapter;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.core.daily.DailySessionRegistry;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.minehunt.rules.MineHuntPreference;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.ServerMode;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;

class DailyStartsTest {
    private static final class Teams extends TeamManager {
        int created, released;

        Teams() {
            super(null);
        }

        @Override
        public ChampionshipTeam createTransientTeam(
                String key, String display, String color, String code, Set<UUID> members) {
            return new ChampionshipTeam(-(++created), display, color, code, members, null) {};
        }

        @Override
        public void removeTransientTeams(Collection<ChampionshipTeam> teams) {
            released += teams.size();
        }
    }

    private static final class Games extends GameManager {
        Games() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        @Override
        public ArenaSlot<?> getActiveTeamInstance(ChampionshipTeam team) {
            return null;
        }
    }

    private static final class Adapter implements DailyGameAdapter {
        GameTypeEnum game = GameTypeEnum.AceRace;
        Attempt latest;
        CompletableFuture<StartResult> response;

        public GameTypeEnum game() {
            return game;
        }

        public int availableSlots() {
            return 1;
        }

        public CompletionStage<StartResult> start(Attempt request) {
            latest = request;
            return response = new CompletableFuture<>();
        }
    }

    @Test
    void cancelledAndFailedAttemptsReleaseOnlyTheirOwnTeamsAndKeepTheQueue() throws Exception {
        var server = field(Bukkit.class, "server");
        var previous = server.get(null);
        try {
            server.set(
                    null,
                    proxy(
                            Server.class,
                            (p, m, a) -> m.getName().equals("isPrimaryThread") ? true : null));
            var plugin = allocate(TestPlugin.class);
            var teams = allocate(Teams.class);
            set(plugin, "teamManager", teams);
            set(plugin, "gameManager", allocate(Games.class));
            set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
            var daily = new DailyManager(plugin, null);
            var starts = new DailyStarts(plugin, daily, new DailySessionRegistry());
            var adapter = new Adapter();
            var queue = new DailyQueue(adapter.game());
            var rules = new DailyRules(2, 2, 1, 2, 3);
            var id = UUID.randomUUID();
            assertTrue(queue.add(id, Set.of(id), rules));
            assertTrue(queue.add(UUID.randomUUID(), Set.of(UUID.randomUUID()), rules));
            starts.start(queue, rules, adapter);
            var retired = adapter.latest;
            var old = adapter.response;
            assertTrue(retired.active());
            starts.cancelPendingGroup(adapter.game(), id);
            assertFalse(retired.active());
            assertEquals(teams.created, teams.released);
            starts.start(queue, rules, adapter);
            old.complete(null);
            assertTrue(adapter.latest.active());
            assertTrue(starts.pending(adapter.game()));
            assertEquals(2, queue.size());
            adapter.response.complete(null);
            assertFalse(adapter.latest.active());
            assertFalse(starts.pending(adapter.game()));
            assertEquals(teams.created, teams.released);
            assertEquals(2, queue.size());
        } finally {
            server.set(null, previous);
        }
    }

    @Test
    void mineHuntAbortsBeforeTeamsThenHandsOffExactlyTwoFactionsAfterFifteenSeconds()
            throws Exception {
        var server = field(Bukkit.class, "server");
        var previous = server.get(null);
        try {
            server.set(
                    null,
                    proxy(
                            Server.class,
                            (p, m, a) -> m.getName().equals("isPrimaryThread") ? true : null));
            var plugin = allocate(TestPlugin.class);
            var teams = allocate(Teams.class);
            set(plugin, "teamManager", teams);
            set(plugin, "gameManager", allocate(Games.class));
            set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
            var daily = new DailyManager(plugin, null);
            var adapter = new Adapter();
            adapter.game = GameTypeEnum.MineHunt;
            var queue = new DailyQueue(adapter.game());
            set(daily, "serverMode", ServerMode.DAILY);
            set(daily, "queues", Map.of(adapter.game(), queue));
            var starts = (DailyStarts) field(DailyManager.class, "starts").get(daily);
            var rules = new DailyRules(2, 8, 4, 2, 5);
            var first = UUID.randomUUID();
            var second = UUID.randomUUID();
            var runner = UUID.randomUUID();
            assertTrue(queue.add(first, Set.of(first, second), rules));
            assertTrue(queue.add(runner, Set.of(runner), rules));
            starts.start(queue, rules, adapter);
            assertTrue(starts.selecting(adapter.game()));
            starts.cancelPendingGroup(adapter.game(), second);
            queue.removePlayer(second);
            assertFalse(starts.pending(adapter.game()));
            assertEquals(0, teams.created);
            assertEquals(Set.of(runner), queue.players());

            assertTrue(queue.add(first, Set.of(first, second), rules));
            starts.start(queue, rules, adapter);
            var window =
                    (DailyMineHuntPreferences) field(DailyStarts.class, "preferences").get(starts);
            assertTrue(window.choose(runner, MineHuntPreference.RUNNER));
            for (int tick = 0; tick < 14; tick++) starts.tickPreferences(queue, rules, adapter);
            assertNull(adapter.latest);
            assertEquals(0, teams.created);
            starts.tickPreferences(queue, rules, adapter);
            assertFalse(starts.selecting(adapter.game()));
            assertTrue(starts.pending(adapter.game()));
            assertEquals(2, teams.created);
            assertEquals(2, adapter.latest.teams().size());
            assertEquals(Set.of(runner), adapter.latest.teams().getFirst().getMembers());
            assertEquals(Set.of(first, second), adapter.latest.teams().getLast().getMembers());
            assertEquals(3, queue.size());
            starts.cancelPendingStarts();
            assertFalse(adapter.latest.active());
            assertEquals(2, teams.released);
            starts.start(queue, rules, adapter);
            starts.cancelPendingStarts();
            assertFalse(starts.pending(adapter.game()));
            assertEquals(2, teams.created);
        } finally {
            server.set(null, previous);
        }
    }
}
