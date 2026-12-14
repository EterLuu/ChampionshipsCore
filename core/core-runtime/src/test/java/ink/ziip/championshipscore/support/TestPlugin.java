package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.chat.PublicChatMuteManager;
import ink.ziip.championshipscore.core.command.CommandManager;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.DailyStatsManager;
import ink.ziip.championshipscore.core.daily.WebLeaderboardManager;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.studio.StudioSessionManager;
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
import ink.ziip.championshipscore.spi.game.MapPreparation;
import ink.ziip.championshipscore.spi.game.bingo.RemoteBingoControl;

import java.nio.file.Path;

/** Isolated runtime services for unit tests that bypass Bukkit's plugin loader. */
@lombok.Getter
public final class TestPlugin extends RuntimePlugin {
    private boolean loaded;
    private boolean bootstrapReady;
    private long bootstrapGeneration;
    private TestSessionManager testSessionManager;
    private MovementAuthority movementAuthority;
    private TeamManager teamManager;
    private PlayerManager playerManager;
    private EventStateStore eventStateStore;
    private PublicChatMuteManager publicChatMuteManager;
    private ListenerManager listenerManager;
    private ConfigurationManager configurationManager;
    private DatabaseManager databaseManager;
    private RedisManager redisManager;
    private CommandManager commandManager;
    private WorldEditManager worldEditManager;
    private GameManager gameManager;
    private PlayerVisibilityManager visibilityManager;
    private ScopedLocatorBar locatorBar;
    private SpectatorProtocolGateway playerPackets;
    private RemoteBingoControl remoteBingoManager;
    private RankManager rankManager;
    private WorldManager worldManager;
    private StudioSessionManager studioSessionManager;
    private GlowingEntities glowingEntities;
    private VoteManager voteManager;
    private ScheduleManager scheduleManager;
    private MapPreparation<RuntimePlugin, SetupTarget> prepareSessionManager;
    private AnvilInputMenu anvilInputMenu;
    private CoreSidebarManager sidebarManager;
    private DailyManager dailyManager;
    private DailyStatsManager dailyStatsManager;
    private WebLeaderboardManager webLeaderboardManager;
    private CCLogManager logManager;

    @Override
    public Path getFolder() {
        return getDataFolder().toPath().toAbsolutePath();
    }
}
