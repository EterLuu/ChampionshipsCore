package ink.ziip.championshipscore.core;

import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.chat.PublicChatMuteManager;
import ink.ziip.championshipscore.core.command.CommandManager;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsManager;
import ink.ziip.championshipscore.core.daily.web.WebLeaderboardManager;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.gui.AnvilInputMenu;
import ink.ziip.championshipscore.core.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.core.listener.ListenerManager;
import ink.ziip.championshipscore.core.logging.CCLogManager;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.presentation.sidebar.CoreSidebarManager;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.core.util.glow.GlowingEntities;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.core.vote.VoteManager;
import ink.ziip.championshipscore.core.vote.VotePoolStore;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.platform.bukkit.anticheat.VulcanBotExemptionBridge.BotSessionPolicy;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.ScopedLocatorBar;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.spi.CorePlugin;
import ink.ziip.championshipscore.spi.game.MapPreparation;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldControl;

import org.bukkit.entity.Player;

import java.net.SocketAddress;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Bukkit host and read-only engine services shared with installed game definitions. */
public abstract class RuntimePlugin extends CorePlugin implements BotSessionPolicy {
    private static final long PREJOIN_BOT_TTL_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final long AUTH_WINDOW_SECONDS = 120;

    private record PreJoinBotStamp(String name, SocketAddress peer, long expires) {}

    private record BotSession(Player player, long generation, long expires) {
        boolean confirmed() {
            return generation != 0;
        }
    }

    private Map<UUID, PreJoinBotStamp> preJoinedFormalBots;
    private Map<UUID, BotSession> formalBots;
    private long formalBotGeneration;
    private volatile java.util.function.Predicate<String> botUsernameLookup;

    public PluginPaths paths() {
        return PluginPaths.of(getFolder());
    }

    @Override
    public final void onTestLoginConfirmed(Player player) {
        getListenerManager().onTestLoginConfirmed(player);
    }

    @Override
    public void registerBotAccountLookup(java.util.function.Predicate<String> usernameIsBot) {
        this.botUsernameLookup = usernameIsBot;
    }

    @Override
    public boolean isKnownBotUsername(String username) {
        var lookup = botUsernameLookup;
        return username != null && lookup != null && lookup.test(username);
    }

    @Override
    public synchronized void onFormalBotPreJoin(UUID playerId, String username) {
        if (playerId == null || username == null) return;
        long now = System.nanoTime();
        if (preJoinedFormalBots == null) preJoinedFormalBots = new HashMap<>();
        preJoinedFormalBots.values().removeIf(stamp -> now - stamp.expires() >= 0);
        preJoinedFormalBots.put(
                playerId, new PreJoinBotStamp(username, null, now + PREJOIN_BOT_TTL_NANOS));
    }

    public synchronized boolean bindFormalBotPreJoin(UUID id, String name, SocketAddress peer) {
        var stamp = stamp(id);
        if (stamp == null || peer == null) return false;
        if (stamp.peer() != null || !stamp.name().equalsIgnoreCase(name)) {
            cancelFormalBotPreJoin(id, peer);
            return false;
        }
        preJoinedFormalBots.put(id, new PreJoinBotStamp(name, peer, stamp.expires()));
        return true;
    }

    private PreJoinBotStamp stamp(UUID id) {
        var stamp = preJoinedFormalBots == null ? null : preJoinedFormalBots.get(id);
        if (stamp != null && System.nanoTime() - stamp.expires() >= 0) {
            preJoinedFormalBots.remove(id);
            return null;
        }
        return stamp;
    }

    public synchronized void cancelFormalBotPreJoin(UUID id, SocketAddress peer) {
        var stamp = stamp(id);
        if (stamp != null && (stamp.peer() == null || stamp.peer().equals(peer)))
            preJoinedFormalBots.remove(id);
    }

    public void consumeFormalBotPreJoin(Player player, SocketAddress peer, boolean formal) {
        UUID id = player.getUniqueId();
        String name = player.getName();
        synchronized (this) {
            if (formalBots != null) formalBots.remove(id);
            var stamp = stamp(id);
            if (stamp == null || stamp.peer() == null || !stamp.peer().equals(peer)) return;
            preJoinedFormalBots.remove(id);
            if (!formal || !stamp.name().equalsIgnoreCase(name)) return;
            if (formalBots == null) formalBots = new HashMap<>();
            formalBots.put(
                    id,
                    new BotSession(
                            player,
                            0,
                            System.nanoTime() + TimeUnit.SECONDS.toNanos(AUTH_WINDOW_SECONDS)));
        }
    }

    private BotSession session(UUID id) {
        var session = formalBots == null ? null : formalBots.get(id);
        if (session != null && !session.confirmed() && System.nanoTime() - session.expires() >= 0) {
            formalBots.remove(id);
            return null;
        }
        return session;
    }

    @Override
    public long authenticationWindowTicks() {
        return AUTH_WINDOW_SECONDS * 20;
    }

    @Override
    public boolean ownsBotSession(Player player) {
        UUID id = player.getUniqueId();
        synchronized (this) {
            var active = session(id);
            return active != null && active.player() == player;
        }
    }

    @Override
    public void onFormalBotLoginConfirmed(Player player) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        synchronized (this) {
            var active = session(id);
            if (active == null || active.player() != player || active.confirmed()) return;
            formalBots.put(id, new BotSession(player, ++formalBotGeneration, 0));
        }
        var listeners = getListenerManager();
        if (listeners != null) listeners.onFormalBotLoginConfirmed(player);
    }

    @Override
    public synchronized boolean isFormalBot(UUID playerId) {
        return formalBotSessionGeneration(playerId) != 0;
    }

    @Override
    public synchronized long formalBotSessionGeneration(UUID playerId) {
        var active = session(playerId);
        return active == null ? 0 : active.generation();
    }

    public synchronized boolean isPreJoinedOrConfirmedBot(UUID playerId) {
        return session(playerId) != null || stamp(playerId) != null;
    }

    public synchronized boolean hasOnlineFormalBots() {
        return formalBots != null && formalBots.values().stream().anyMatch(BotSession::confirmed);
    }

    public void clearFormalBotSession(Player player) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        synchronized (this) {
            var active = session(id);
            if (active != null && active.player() == player) formalBots.remove(id);
            if (active == null) cancelFormalBotPreJoin(id, null);
        }
    }

    public synchronized void clearFormalBotSession(UUID playerId) {
        if (preJoinedFormalBots != null) preJoinedFormalBots.remove(playerId);
        if (formalBots != null) formalBots.remove(playerId);
    }

    public synchronized void clearAllFormalBotSessions() {
        if (preJoinedFormalBots != null) preJoinedFormalBots.clear();
        if (formalBots != null) formalBots.clear();
    }

    @Override
    public abstract TestSessionManager getTestSessionManager();

    public abstract MovementAuthority getMovementAuthority();

    public abstract TeamManager getTeamManager();

    public abstract PlayerManager getPlayerManager();

    public abstract EventStateStore getEventStateStore();

    public abstract VotePoolStore getVotePoolStore();

    public abstract PublicChatMuteManager getPublicChatMuteManager();

    public abstract ListenerManager getListenerManager();

    public abstract ConfigurationManager getConfigurationManager();

    public abstract DatabaseManager getDatabaseManager();

    public abstract RedisManager getRedisManager();

    public abstract CommandManager getCommandManager();

    public abstract WorldEditManager getWorldEditManager();

    public abstract GameManager getGameManager();

    public abstract PlayerVisibilityManager getVisibilityManager();

    public abstract ScopedLocatorBar getLocatorBar();

    public abstract SpectatorProtocolGateway getPlayerPackets();

    public abstract RemoteWorldControl getRemoteWorldManager();

    public abstract RankManager getRankManager();

    public abstract WorldManager getWorldManager();

    public abstract GlowingEntities getGlowingEntities();

    public abstract VoteManager getVoteManager();

    public abstract ScheduleManager getScheduleManager();

    public abstract MapPreparation<RuntimePlugin, SetupTarget> getPrepareSessionManager();

    public abstract AnvilInputMenu getAnvilInputMenu();

    public abstract CoreSidebarManager getSidebarManager();

    public abstract DailyManager getDailyManager();

    public abstract DailyStatsManager getDailyStatsManager();

    public abstract WebLeaderboardManager getWebLeaderboardManager();

    public abstract CCLogManager getLogManager();
}
