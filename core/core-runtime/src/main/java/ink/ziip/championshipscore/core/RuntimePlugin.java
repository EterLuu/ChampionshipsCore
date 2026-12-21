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

/** Bukkit host and read-only engine services shared with installed game definitions. */
public abstract class RuntimePlugin extends CorePlugin {
    public PluginPaths paths() {
        return PluginPaths.of(getFolder());
    }

    @Override
    public final void onTestLoginConfirmed(Player player) {
        getListenerManager().onTestLoginConfirmed(player);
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
