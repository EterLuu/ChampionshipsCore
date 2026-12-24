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
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.ScopedLocatorBar;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.spi.CorePlugin;
import ink.ziip.championshipscore.spi.game.MapPreparation;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldControl;

import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Bukkit host and read-only engine services shared with installed game definitions. */
public abstract class RuntimePlugin extends CorePlugin {
    private static final long PREJOIN_BOT_TTL_NANOS = 60_000_000_000L;

    private record PreJoinBotStamp(long generation, long expiresAtNanos) {}

    private record ConfirmedBotSession(Player player, long generation) {}

    private volatile Map<UUID, PreJoinBotStamp> preJoinedFormalBots;
    private volatile Map<UUID, ConfirmedBotSession> confirmedFormalBots;
    private volatile AtomicLong formalBotGeneration;
    private volatile java.util.function.Predicate<String> botUsernameLookup;

    private Map<UUID, PreJoinBotStamp> preJoinedMap() {
        Map<UUID, PreJoinBotStamp> map = preJoinedFormalBots;
        if (map == null) {
            synchronized (this) {
                map = preJoinedFormalBots;
                if (map == null) preJoinedFormalBots = map = new ConcurrentHashMap<>();
            }
        }
        return map;
    }

    private Map<UUID, ConfirmedBotSession> confirmedMap() {
        Map<UUID, ConfirmedBotSession> map = confirmedFormalBots;
        if (map == null) {
            synchronized (this) {
                map = confirmedFormalBots;
                if (map == null) confirmedFormalBots = map = new ConcurrentHashMap<>();
            }
        }
        return map;
    }

    private AtomicLong generationCounter() {
        AtomicLong counter = formalBotGeneration;
        if (counter == null) {
            synchronized (this) {
                counter = formalBotGeneration;
                if (counter == null) formalBotGeneration = counter = new AtomicLong();
            }
        }
        return counter;
    }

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
    public void onFormalBotPreJoin(UUID playerId, String username) {
        if (playerId == null) return;
        long now = System.nanoTime();
        Map<UUID, PreJoinBotStamp> map = preJoinedMap();
        map.entrySet().removeIf(entry -> entry.getValue().expiresAtNanos() <= now);
        map.put(
                playerId,
                new PreJoinBotStamp(
                        generationCounter().incrementAndGet(), now + PREJOIN_BOT_TTL_NANOS));
    }

    @Override
    public void onFormalBotLoginConfirmed(Player player) {
        if (player == null) return;
        UUID playerId = player.getUniqueId();
        if (preJoinedFormalBots != null) preJoinedFormalBots.remove(playerId);
        confirmedMap()
                .put(
                        playerId,
                        new ConfirmedBotSession(player, generationCounter().incrementAndGet()));
        var listeners = getListenerManager();
        if (listeners != null) listeners.onFormalBotLoginConfirmed(player);
    }

    @Override
    public boolean isFormalBot(UUID playerId) {
        Map<UUID, ConfirmedBotSession> map = confirmedFormalBots;
        return playerId != null && map != null && map.containsKey(playerId);
    }

    @Override
    public long formalBotSessionGeneration(UUID playerId) {
        Map<UUID, ConfirmedBotSession> map = confirmedFormalBots;
        if (playerId == null || map == null) return 0L;
        ConfirmedBotSession session = map.get(playerId);
        return session == null ? 0L : session.generation();
    }

    public boolean isPreJoinedOrConfirmedBot(UUID playerId) {
        if (playerId == null) return false;
        Map<UUID, ConfirmedBotSession> confirmed = confirmedFormalBots;
        if (confirmed != null && confirmed.containsKey(playerId)) return true;
        Map<UUID, PreJoinBotStamp> preJoined = preJoinedFormalBots;
        if (preJoined == null) return false;
        PreJoinBotStamp stamp = preJoined.get(playerId);
        if (stamp == null) return false;
        if (stamp.expiresAtNanos() <= System.nanoTime()) {
            preJoined.remove(playerId, stamp);
            return false;
        }
        return true;
    }

    public boolean hasOnlineFormalBots() {
        Map<UUID, ConfirmedBotSession> map = confirmedFormalBots;
        return map != null && !map.isEmpty();
    }

    public void clearFormalBotSession(Player quittingPlayer) {
        if (quittingPlayer == null) return;
        UUID playerId = quittingPlayer.getUniqueId();
        if (confirmedFormalBots != null) {
            confirmedFormalBots.computeIfPresent(
                    playerId,
                    (ignored, session) -> session.player() == quittingPlayer ? null : session);
        }
    }

    public void clearFormalBotSession(UUID playerId) {
        if (playerId == null) return;
        if (preJoinedFormalBots != null) preJoinedFormalBots.remove(playerId);
        if (confirmedFormalBots != null) confirmedFormalBots.remove(playerId);
    }

    public void clearAllFormalBotSessions() {
        if (preJoinedFormalBots != null) preJoinedFormalBots.clear();
        if (confirmedFormalBots != null) confirmedFormalBots.clear();
    }

    @Override
    public abstract TestSessionManager getTestSessionManager();

    public abstract MovementAuthority getMovementAuthority();

    public abstract TeamManager getTeamManager();

    public abstract PlayerManager getPlayerManager();

    public abstract EventStateStore getEventStateStore();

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
