package ink.ziip.championshipscore.core.listener;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.core.test.*;
import ink.ziip.championshipscore.core.test.TestRoster;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.core.test.TestSessionMode;
import ink.ziip.championshipscore.support.TestLeaseFixture;
import ink.ziip.championshipscore.support.TestPlugin;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.*;
import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class PlayerListenerTest {
    private final UUID id = UUID.randomUUID();
    private final String name = "autobot00";
    private final InetSocketAddress peer = new InetSocketAddress("127.0.0.1", 12345);
    private final List<Runnable> scheduled = new ArrayList<>();
    private final List<Player> kicked = new ArrayList<>();
    private final TestSessionManager tests = new TestSessionManager(null);
    private final PendingLogins logins = new PendingLogins();
    private Object previousServer;
    private TestPlugin plugin;
    private Player current;
    private ListenerManager listeners;
    private PlayerListener listener;
    private Games games;

    @BeforeEach
    void setup() throws Exception {
        previousServer = field(Bukkit.class, "server").get(null);
        CCConfig.TEST_ENABLED = true;
        ScoreMessages.PLACEHOLDER_SPECTATOR = "spectator";
        AdminMessages.IDENTITY_VERIFICATION_FAILED = "rejected";
        plugin = allocate(TestPlugin.class);
        var scheduler =
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            if (!m.getName().equals("runTaskLater")
                                    && !m.getName().equals("runTask"))
                                throw new AssertionError(m.getName());
                            scheduled.add((Runnable) a[1]);
                            return proxy(
                                    BukkitTask.class,
                                    (t, method, args) -> {
                                        if (method.getName().equals("cancel")) return null;
                                        throw new AssertionError(method.getName());
                                    });
                        });
        var server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getScheduler" -> scheduler;
                                    case "getPlayer" -> current;
                                    case "getOnlinePlayers" -> List.of();
                                    case "recipeIterator" -> Collections.emptyIterator();
                                    case "isPrimaryThread" -> true;
                                    default -> throw new AssertionError(m.getName());
                                });
        field(Bukkit.class, "server").set(null, server);
        set(plugin, "server", server);
        set(plugin, "logger", Logger.getAnonymousLogger());
        set(plugin, "redisManager", allocate(RedisManager.class));
        set(plugin, "testSessionManager", tests);
        set(plugin, "teamManager", allocate(Teams.class));
        set(plugin, "playerManager", new PlayerManager(plugin));
        games = allocate(Games.class);
        set(plugin, "gameManager", games);
        listeners = new ListenerManager(plugin);
        listener = new PlayerListener(plugin);
        set(listener, "pending", logins);
        set(listeners, "playerListener", listener);
        tests.createSession(
                TestSessionMode.SINGLE_GAME,
                TestRoster.fromBotUsernames(TestRoster.defaultBotUsernames()));
        var now = Instant.now();
        TestLeaseFixture.grant(tests, name, id, now.plusSeconds(600), now);
    }

    @AfterEach
    void restore() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    private Player joinFormalBot(boolean stamped) throws Exception {
        if (stamped) {
            plugin.onFormalBotPreJoin(id, name);
            assertTrue(plugin.bindFormalBotPreJoin(id, name, peer));
        }
        var joined = player(name);
        logins.accept(
                id,
                peer,
                new PendingLogins.Formal(
                        new PlayerIdentityMigrationResult(
                                name, id, Set.of(), null, 0, false, true, null)),
                System.nanoTime());
        listener.onPlayerJoin(new PlayerJoinEvent(joined, Component.empty()));
        return joined;
    }

    @Test
    void preJoinStampIsConsumedOnceAndQuitInvalidatesPendingAuth() throws Exception {
        var bot = joinFormalBot(true);
        assertTrue(plugin.ownsBotSession(bot));
        assertFalse(plugin.isFormalBot(id));
        assertFalse(plugin.bindFormalBotPreJoin(id, name, peer));
        listener.onPlayerQuit(
                new PlayerQuitEvent(
                        bot, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertFalse(plugin.isPreJoinedOrConfirmedBot(id));
        var ordinary = joinFormalBot(false);
        plugin.onFormalBotLoginConfirmed(bot);
        plugin.onFormalBotLoginConfirmed(ordinary);
        assertFalse(plugin.ownsBotSession(ordinary));
        assertFalse(plugin.isFormalBot(id));
    }

    @Test
    void lateAuthAndQuitCannotAffectReplacementBot() throws Exception {
        var old = joinFormalBot(true);
        var next = joinFormalBot(true);
        plugin.onFormalBotLoginConfirmed(old);
        assertFalse(plugin.isFormalBot(id));
        assertFalse(plugin.ownsBotSession(old));
        plugin.onFormalBotLoginConfirmed(next);
        plugin.clearFormalBotSession(old);
        assertTrue(plugin.isFormalBot(id));
        assertTrue(plugin.ownsBotSession(next));
        plugin.clearFormalBotSession(next);
        assertFalse(plugin.isPreJoinedOrConfirmedBot(id));
    }

    @Test
    void replacingAPreLoginCannotReuseThePreviousStampEvenOnTheSameSocket() throws Exception {
        plugin.onFormalBotPreJoin(id, name);
        assertTrue(plugin.bindFormalBotPreJoin(id, name, peer));
        assertFalse(plugin.bindFormalBotPreJoin(id, name, peer));
        var replacement = joinFormalBot(false);
        assertFalse(plugin.ownsBotSession(replacement));
        assertFalse(plugin.isPreJoinedOrConfirmedBot(id));
    }

    @Test
    void deniedLoginReleasesItsSeatAndBotStamp() throws Exception {
        var rejected = player(name);
        plugin.onFormalBotPreJoin(id, name);
        assertTrue(plugin.bindFormalBotPreJoin(id, name, peer));
        var login =
                new PendingLogins.Formal(
                        new PlayerIdentityMigrationResult(
                                name, id, Set.of(), null, 0, false, true, null));
        assertTrue(logins.reserve(id, peer, login, System.nanoTime(), 1, false));
        var event = new PlayerLoginEvent(rejected, "localhost", peer.getAddress());
        event.setResult(PlayerLoginEvent.Result.KICK_OTHER);
        listener.releaseRejectedLogin(event);
        assertFalse(plugin.isPreJoinedOrConfirmedBot(id));
        assertNull(logins.consume(id, peer, name, System.nanoTime()));
    }

    @Test
    void onlyTheJoinedAndConfirmedConnectionEntersTheGameOnce() throws Exception {
        var bot = join();
        assertNull(games.entered);
        assertFalse(tests.isAuthenticatedTestIdentity(name, id));
        listeners.onTestLoginConfirmed(bot);
        assertNull(games.entered);
        scheduled.getLast().run();
        assertTrue(tests.isAuthenticatedTestIdentity(name, id));
        assertSame(bot, games.entered);
        listener.confirmTestLogin(bot);
        scheduled.getFirst().run();
        assertTrue(kicked.isEmpty());
        assertEquals(1, games.entries);
    }

    @Test
    void oldApprovalAndTimeoutCannotAdmitOrKickAReplacementConnection() throws Exception {
        var first = join();
        listeners.onTestLoginConfirmed(first);
        listener.onPlayerQuit(
                new PlayerQuitEvent(
                        first, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        var second = join();
        scheduled.getFirst().run();
        scheduled.get(1).run();
        assertNull(games.entered);
        assertTrue(kicked.isEmpty());
        listener.confirmTestLogin(second);
        assertSame(second, games.entered);
        assertEquals(1, games.entries);
    }

    @Test
    void timeoutOrRevocationPreventsLateConfirmationFromRestoringTheGame() throws Exception {
        var first = join();
        scheduled.getFirst().run();
        listener.confirmTestLogin(first);
        assertSame(first, kicked.getFirst());
        var second = join();
        tests.closeActiveSessionAsync();
        listener.confirmTestLogin(second);
        assertSame(second, kicked.getLast());
        assertNull(games.entered);
    }

    @Test
    void verifiedFormalIdentityEntersImmediatelyAndMissingPreloginNeverEnters() throws Exception {
        var formal = player("ordinary");
        listener.onPlayerJoin(new PlayerJoinEvent(formal, Component.empty()));
        assertSame(formal, kicked.getFirst());
        assertNull(games.entered);
        var other = player("ordinary");
        logins.accept(
                id,
                peer,
                new PendingLogins.Formal(
                        new PlayerIdentityMigrationResult(
                                "ordinary", id, Set.of(), null, 0, false, true, null)),
                System.nanoTime());
        listener.onPlayerJoin(new PlayerJoinEvent(other, Component.empty()));
        assertSame(other, games.entered);
        assertEquals(1, games.entries);
    }

    private Player join() throws Exception {
        var bot = player(name);
        var binding = tests.observePreLogin(name, id, Instant.now()).binding();
        logins.accept(id, peer, new PendingLogins.Test(binding), System.nanoTime());
        listener.onPlayerJoin(new PlayerJoinEvent(bot, Component.empty()));
        return bot;
    }

    private Player player(String username) throws Exception {
        var connection =
                proxy(
                        Player.class.getMethod("getConnection").getReturnType(),
                        (p, m, a) -> {
                            if (m.getName().equals("getAddress")) return peer;
                            throw new AssertionError(m.getName());
                        });
        current =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getName" -> username;
                                    case "getUniqueId" -> id;
                                    case "getConnection" -> connection;
                                    case "isOnline" -> true;
                                    case "hasPermission" -> false;
                                    case "kick" -> {
                                        kicked.add((Player) p);
                                        yield null;
                                    }
                                    case "discoverRecipes" -> 0;
                                    default -> throw new AssertionError(m.getName());
                                });
        return current;
    }

    private static class Teams extends TeamManager {
        Teams() {
            super(null);
        }

        @Override
        public ChampionshipTeam getTeamByPlayer(UUID uuid) {
            return null;
        }

        @Override
        public void applyIdentityMigration(PlayerIdentityMigrationResult migration) {}
    }

    private static class Games extends GameManager {
        private int entries;
        private Player entered;

        Games() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        @Override
        public ArenaSlot<?> getBasePlayerArea(UUID uuid) {
            return null;
        }

        @Override
        public void initializeOnlinePlayer(Player player) {
            entered = player;
            entries++;
        }
    }
}
