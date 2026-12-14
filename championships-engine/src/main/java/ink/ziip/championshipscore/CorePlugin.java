package ink.ziip.championshipscore;

import ink.ziip.championshipscore.api.chat.PublicChatMuteManager;
import ink.ziip.championshipscore.api.daily.DailyManager;
import ink.ziip.championshipscore.api.daily.DailyStatsManager;
import ink.ziip.championshipscore.api.daily.WebLeaderboardManager;
import ink.ziip.championshipscore.api.event.EventStateStore;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.spi.MapPreparation;
import ink.ziip.championshipscore.api.game.spi.bingo.RemoteBingoControl;
import ink.ziip.championshipscore.api.game.studio.StudioSessionManager;
import ink.ziip.championshipscore.api.gui.AnvilInputMenu;
import ink.ziip.championshipscore.api.player.PlayerManager;
import ink.ziip.championshipscore.api.rank.RankManager;
import ink.ziip.championshipscore.api.schedule.ScheduleManager;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.api.test.TestSessionManager;
import ink.ziip.championshipscore.api.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.api.vote.VoteManager;
import ink.ziip.championshipscore.command.CommandManager;
import ink.ziip.championshipscore.configuration.manager.ConfigurationManager;
import ink.ziip.championshipscore.database.DatabaseManager;
import ink.ziip.championshipscore.integration.worldedit.WorldEditManager;
import ink.ziip.championshipscore.listener.ListenerManager;
import ink.ziip.championshipscore.logging.CCLogManager;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.ScopedLocatorBar;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.presentation.sidebar.CoreSidebarManager;
import ink.ziip.championshipscore.redis.RedisManager;
import ink.ziip.championshipscore.util.glow.GlowingEntities;
import ink.ziip.championshipscore.util.world.WorldManager;

import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;

/** Bukkit host and read-only engine services shared with installed game definitions. */
public abstract class CorePlugin extends JavaPlugin {
    public abstract boolean isLoaded();

    public abstract boolean isBootstrapReady();

    public abstract long getBootstrapGeneration();

    public abstract Path getFolder();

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

    public abstract TestSessionManager getTestSessionManager();

    public abstract PlayerVisibilityManager getVisibilityManager();

    public abstract ScopedLocatorBar getLocatorBar();

    public abstract SpectatorProtocolGateway getPlayerPackets();

    public abstract RemoteBingoControl getRemoteBingoManager();

    public abstract RankManager getRankManager();

    public abstract WorldManager getWorldManager();

    public abstract StudioSessionManager getStudioSessionManager();

    public abstract GlowingEntities getGlowingEntities();

    public abstract VoteManager getVoteManager();

    public abstract ScheduleManager getScheduleManager();

    public abstract MapPreparation getPrepareSessionManager();

    public abstract AnvilInputMenu getAnvilInputMenu();

    public abstract CoreSidebarManager getSidebarManager();

    public abstract DailyManager getDailyManager();

    public abstract DailyStatsManager getDailyStatsManager();

    public abstract WebLeaderboardManager getWebLeaderboardManager();

    public abstract CCLogManager getLogManager();
}
