package ink.ziip.championshipscore.core.listener;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.config.message.ServerMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.test.TestIdentityRegistry.BindingSnapshot;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.core.test.TestTelemetryPublisher;
import ink.ziip.championshipscore.core.test.auth.TestAuthGateway;
import ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel;
import ink.ziip.championshipscore.platform.bukkit.text.ChatMessageText;
import ink.ziip.championshipscore.platform.bukkit.text.CrossServerChatText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.platform.bukkit.text.TeamChatCommandParser;
import ink.ziip.championshipscore.protocol.model.CrossServerChatMessage;

import io.papermc.paper.event.player.AsyncChatEvent;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public class PlayerListener extends BaseListener {
    private static final long TEST_AUTH_TIMEOUT_TICKS = 20L * 120L;

    private record AwaitingAuth(Player player, BindingSnapshot binding, BukkitTask timeout) {}

    private final Map<UUID, AwaitingAuth> awaitingAuth = new HashMap<>();
    private final Set<NamespacedKey> recipeKeys;

    private final PendingLogins pending = new PendingLogins();

    private final Map<UUID, ChatMessageText.Sender> chat =
            new java.util.concurrent.ConcurrentHashMap<>();
    private BukkitTask chatRefresh;

    void startChatSnapshots() {
        Runnable refresh = () -> plugin.getServer().getOnlinePlayers().forEach(this::cacheChat);
        refresh.run();
        chatRefresh = plugin.getServer().getScheduler().runTaskTimer(plugin, refresh, 10L, 10L);
    }

    void cacheChat(Player player) {
        chat.put(player.getUniqueId(), ChatMessageText.capture(player, presentation(player)));
    }

    protected PlayerListener(RuntimePlugin plugin) {
        super(plugin);
        for (Player player : plugin.getServer().getOnlinePlayers())
            pending.joined(player.getUniqueId(), player);
        Set<NamespacedKey> discovered = new HashSet<>();
        plugin.getServer()
                .recipeIterator()
                .forEachRemaining(
                        recipe -> {
                            if (recipe instanceof Keyed keyedRecipe)
                                discovered.add(keyedRecipe.getKey());
                        });
        recipeKeys = Set.copyOf(discovered);
        plugin.getRedisManager().setChatReceiver(this::receiveCrossServerChat);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        var sender = chat.get(player.getUniqueId());
        if (sender == null || sender.connection() != player) {
            event.setCancelled(true);
            return;
        }
        event.renderer((source, display, message, viewer) -> sender.line(message));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void publishCrossServerChat(AsyncChatEvent event) {
        if (!plugin.getRedisManager().isReady()) return;
        String sourceInstance = plugin.getRedisManager().instanceId();
        if (sourceInstance == null || sourceInstance.isBlank()) return;
        Player player = event.getPlayer();
        var sender = chat.get(player.getUniqueId());
        if (sender == null || sender.connection() != player) return;
        Component message = sender.format(event.message());
        plugin.getRedisManager()
                .publishChat(
                        CrossServerChatText.message(
                                sourceInstance,
                                player.getUniqueId(),
                                sender.name(),
                                sender.presentation(),
                                message,
                                System.currentTimeMillis()));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeamMessageCommand(PlayerCommandPreprocessEvent event) {
        String message = TeamChatCommandParser.messageBody(event.getMessage());
        if (message == null) return;
        event.setCancelled(true);
        Player sender = event.getPlayer();
        if (message.isEmpty()) {
            sender.sendMessage(LegacyText.component(AdminMessages.CHAT_TEAM_USAGE));
            return;
        }
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(sender);
        if (team == null) {
            sender.sendMessage(LegacyText.component(AdminMessages.CHAT_TEAM_UNAVAILABLE));
            return;
        }
        PlayerPresentation presentation = presentation(sender);
        Component line =
                LegacyText.component(AdminMessages.CHAT_TEAM_PREFIX)
                        .append(presentation.chatLine(sender.getName(), Component.text(message)));
        team.getOnlinePlayers().forEach(player -> player.sendMessage(line));
    }

    private void receiveCrossServerChat(CrossServerChatMessage message) {
        if (plugin.getPublicChatMuteManager().activeMute(message.senderId()) != null) return;
        final Component line;
        try {
            line = CrossServerChatText.render(message);
        } catch (RuntimeException malformed) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Rejected malformed cross-server chat component " + message.messageId(),
                            malformed);
            return;
        }
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (plugin.getPublicChatMuteManager().activeMute(message.senderId())
                                    != null) return;
                            plugin.getServer()
                                    .getOnlinePlayers()
                                    .forEach(player -> player.sendMessage(line));
                            plugin.getServer().getConsoleSender().sendMessage(line);
                        });
    }

    void detach() {
        if (chatRefresh != null) chatRefresh.cancel();
        chat.clear();
        plugin.getRedisManager().setChatReceiver(null);
        for (var login : java.util.List.copyOf(awaitingAuth.values())) {
            login.timeout().cancel();
            if (current(login.player())) login.player().kick(identityFailure());
        }
        awaitingAuth.clear();
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPlayerPreJoin(AsyncPlayerPreLoginEvent event) {
        // AuthBridge runs at LOWEST. Never create or migrate Core records for a
        // player that access control has already rejected.
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        var peer = event.getConnection().getAddress();
        boolean bot = plugin.bindFormalBotPreJoin(event.getUniqueId(), event.getName(), peer);
        TestSessionManager testSessions = plugin.getTestSessionManager();
        TestAuthGateway.PreLoginResult testLogin =
                testSessions == null
                        ? new TestAuthGateway.PreLoginResult(
                                TestAuthGateway.PreLoginStatus.NOT_TEST_IDENTITY,
                                null,
                                "test sessions unavailable")
                        : testSessions.observePreLogin(
                                event.getName(), event.getUniqueId(), java.time.Instant.now());
        if (testLogin.status() == TestAuthGateway.PreLoginStatus.REJECTED) {
            ChampionshipTeam assignedTeam =
                    plugin.getTeamManager() == null
                            ? null
                            : plugin.getTeamManager().getTeamByPlayer(event.getUniqueId());
            boolean allowFormalAssignedBot =
                    testSessions != null
                            && !testSessions.isEnabled()
                            && bot
                            && assignedTeam != null
                            && assignedTeam.isBotTeam();
            if (!allowFormalAssignedBot) {
                rejectIdentity(event);
                return;
            }
        }
        PendingLogins.Login login;
        if (testLogin.status() == TestAuthGateway.PreLoginStatus.ACCEPTED) {
            login = new PendingLogins.Test(testLogin.binding());
        } else {
            var identity =
                    plugin.getPlayerManager().prepareIdentity(event.getName(), event.getUniqueId());
            if (!identity.successful()) {
                rejectIdentity(event);
                return;
            }
            login = new PendingLogins.Formal(identity);
        }
        boolean exempt =
                CCConfig.WHITELIST.contains(event.getName())
                        || plugin.getTeamManager().getTeamByPlayer(event.getUniqueId()) != null
                        || (login instanceof PendingLogins.Formal(var identity)
                                && identity.membership() != null);
        if (!pending.reserve(
                event.getUniqueId(),
                peer,
                login,
                System.nanoTime(),
                CCConfig.MAX_PLAYERS,
                exempt)) {
            event.kickMessage(
                    LegacyComponentSerializer.legacySection()
                            .deserialize(
                                    LegacyText.translateColorCodes(ServerMessages.SERVER_FULL)));
            event.setLoginResult(AsyncPlayerPreLoginEvent.Result.KICK_FULL);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void releaseRejectedPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        var peer = event.getConnection().getAddress();
        pending.cancel(event.getUniqueId(), peer);
        plugin.cancelFormalBotPreJoin(event.getUniqueId(), peer);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void releaseRejectedLogin(PlayerLoginEvent event) {
        if (event.getResult() == PlayerLoginEvent.Result.ALLOWED) return;
        Player player = event.getPlayer();
        var peer = player.getConnection().getAddress();
        pending.cancel(player.getUniqueId(), peer);
        plugin.cancelFormalBotPreJoin(player.getUniqueId(), peer);
        plugin.clearFormalBotSession(player);
    }

    private void rejectIdentity(AsyncPlayerPreLoginEvent event) {
        event.kickMessage(identityFailure());
        event.setLoginResult(AsyncPlayerPreLoginEvent.Result.KICK_OTHER);
    }

    private Component identityFailure() {
        return LegacyComponentSerializer.legacySection()
                .deserialize(
                        LegacyText.translateColorCodes(AdminMessages.IDENTITY_VERIFICATION_FAILED));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        var peer = player.getConnection().getAddress();
        var login =
                pending.join(
                        player.getUniqueId(), peer, player.getName(), player, System.nanoTime());
        plugin.consumeFormalBotPreJoin(player, peer, login instanceof PendingLogins.Formal);
        if (login == null) {
            player.kick(identityFailure());
            return;
        }
        if (login instanceof PendingLogins.Test(var binding)) {
            var testSessions = plugin.getTestSessionManager();
            if (testSessions == null || !testSessions.ownsLogin(binding, java.time.Instant.now())) {
                player.kick(identityFailure());
                return;
            }
            waitForAuthMe(player, binding);
        } else if (login instanceof PendingLogins.Formal(var identity)) {
            plugin.getPlayerManager().acceptIdentity(identity);
            enterGameOrLobby(player);
        }
        PlayerPresentation presentation = presentation(player);
        chat.put(player.getUniqueId(), ChatMessageText.capture(player, presentation));
        event.joinMessage(
                Component.translatable(
                        "multiplayer.player.joined", presentation.identity(player.getName())));

        // Test identities have no formal rank history. Do not replay a production result for them.
        if (login instanceof PendingLogins.Formal) {
            // Let normal join/teleport notices finish first, then restore a recent result that may
            // have been missed while this player was disconnected.
            Bukkit.getScheduler()
                    .runTaskLater(
                            plugin,
                            () -> {
                                if (current(player))
                                    plugin.getRankManager()
                                            .presentation()
                                            .replayRecentRankingSummary(player);
                            },
                            40L);
        }
    }

    private void enterGameOrLobby(Player player) {
        plugin.getGameManager().initializeOnlinePlayer(player);
        var area = plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
        if (area == null || !area.managesRecipeBook(player)) player.discoverRecipes(recipeKeys);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void recoverDeveloperStateOnJoin(PlayerJoinEvent event) {
        TestSessionManager testSessions = plugin.getTestSessionManager();
        if (testSessions != null) testSessions.recoverDeveloperStateOnJoin(event.getPlayer());
    }

    private static boolean current(Player player) {
        return player.isOnline() && Bukkit.getPlayer(player.getUniqueId()) == player;
    }

    private void waitForAuthMe(Player player, BindingSnapshot binding) {
        var timeout =
                Bukkit.getScheduler()
                        .runTaskLater(
                                plugin,
                                () -> {
                                    var login = takePending(player);
                                    if (login != null && current(player)) rejectPending(login);
                                },
                                TEST_AUTH_TIMEOUT_TICKS);
        var previous =
                awaitingAuth.put(player.getUniqueId(), new AwaitingAuth(player, binding, timeout));
        if (previous != null) previous.timeout().cancel();
    }

    private void rejectPending(AwaitingAuth login) {
        plugin.getTestSessionManager().onPlayerDisconnect(login.player(), login.binding());
        login.player().kick(identityFailure());
    }

    private AwaitingAuth takePending(Player player) {
        var pending = awaitingAuth.get(player.getUniqueId());
        if (pending == null || pending.player() != player) return null;
        awaitingAuth.remove(player.getUniqueId());
        pending.timeout().cancel();
        return pending;
    }

    /** Runs on the server thread after both the join and AuthMe event have returned. */
    void confirmTestLogin(Player player) {
        if (!current(player)) return;
        var login = takePending(player);
        if (login == null) return;
        try {
            plugin.getTestSessionManager()
                    .confirmAuthMeLogin(login.binding(), player.getName(), java.time.Instant.now());
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(Level.WARNING, "Rejected test login for " + player.getName(), failure);
            rejectPending(login);
            return;
        }
        enterGameOrLobby(player);
        var games = plugin.getGameManager();
        var area = games.getBasePlayerArea(player.getUniqueId());
        if (area != null) area.publishTestState(player);
    }

    void confirmFormalBotLogin(Player player) {
        if (!current(player) || !plugin.isFormalBot(player.getUniqueId())) return;
        replayFormalBotState(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChannelReady(PlayerRegisterChannelEvent event) {
        if (!TestTelemetryChannel.BOT_STATE_CHANNEL.equals(event.getChannel())) return;
        Player player = event.getPlayer();
        if (current(player) && plugin.isFormalBot(player.getUniqueId())) {
            replayFormalBotState(player);
        }
    }

    private void replayFormalBotState(Player player) {
        var games = plugin.getGameManager();
        var area = games == null ? null : games.getBasePlayerArea(player.getUniqueId());
        if (area == null && games != null)
            area = games.getSpectatorManager().areaOf(player.getUniqueId());
        if (area != null) {
            area.publishTestState(player);
            return;
        }
        var votes = plugin.getVoteManager();
        if (TestTelemetryPublisher.replayActiveFinale(plugin, player)) return;
        String lobbyPhase = votes != null && votes.isVoting() ? "VOTING" : "WAITING";
        TestTelemetryPublisher.replayFormalBotLobby(plugin, player, lobbyPhase);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        chat.computeIfPresent(
                player.getUniqueId(), (id, prior) -> prior.connection() == player ? null : prior);
        pending.quit(player.getUniqueId(), player);
        plugin.clearFormalBotSession(player);
        var login = takePending(player);
        PlayerPresentation presentation = presentation(player);
        event.quitMessage(
                Component.translatable(
                        "multiplayer.player.left", presentation.identity(player.getName())));
        if (plugin.getTestSessionManager() != null)
            plugin.getTestSessionManager()
                    .onPlayerDisconnect(player, login == null ? null : login.binding());
    }

    private PlayerPresentation presentation(Player player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        ArenaSlot<?> playerArea = plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
        boolean daily = plugin.getDailyManager() != null && plugin.getDailyManager().isDailyLobby();
        if (daily) {
            if (plugin.getTeamManager().isTransientTeam(team)) {
                return new PlayerPresentation(
                        team.getColoredName(),
                        team.getColorCode(),
                        playerArea != null,
                        true,
                        MessageConfig.playerTextFormat());
            }
            ArenaSlot<?> shownArea = playerArea;
            if (shownArea == null)
                shownArea =
                        plugin.getGameManager().getSpectatorManager().areaOf(player.getUniqueId());
            String label =
                    shownArea == null
                            ? ScoreMessages.PRESENTATION_DAILY_LOBBY
                            : ScoreMessages.PRESENTATION_DAILY_GAME.replace(
                                    "%game%", shownArea.getGameTypeEnum().toString());
            return new PlayerPresentation(
                    label,
                    team == null ? null : team.getColorCode(),
                    playerArea != null && team != null,
                    true,
                    MessageConfig.playerTextFormat());
        }
        var format = MessageConfig.playerTextFormat();
        String label =
                player.hasPermission("cc.admin")
                        ? LegacyText.translateColorCodes(format.adminLabel())
                        : team == null
                                ? ScoreMessages.PLACEHOLDER_SPECTATOR
                                : team.getColoredName();
        return new PlayerPresentation(
                label,
                team == null ? null : team.getColorCode(),
                playerArea != null && team != null,
                false,
                format);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagePlayer(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player assailant
                && event.getEntity() instanceof Player player) {
            ChampionshipTeam assailantChampionshipTeam =
                    plugin.getTeamManager().getTeamByPlayer(assailant);
            if (assailantChampionshipTeam != null) {
                if (assailantChampionshipTeam.equals(
                        plugin.getTeamManager().getTeamByPlayer(player))) {
                    event.setCancelled(true);
                }
            }
        }

        if (event.getEntity() instanceof Player player) {
            if (event.getDamager() instanceof Arrow) {
                Projectile projectile = (Projectile) event.getDamager();
                ProjectileSource projectileSource = projectile.getShooter();
                if (!(projectileSource instanceof Player assailant)) return;

                ChampionshipTeam assailantChampionshipTeam =
                        plugin.getTeamManager().getTeamByPlayer(assailant);
                if (assailantChampionshipTeam != null) {
                    if (assailantChampionshipTeam.equals(
                            plugin.getTeamManager().getTeamByPlayer(player))) {
                        event.setCancelled(true);
                    }
                }
            }
        }
    }
}
