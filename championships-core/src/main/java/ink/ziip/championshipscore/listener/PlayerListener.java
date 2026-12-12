package ink.ziip.championshipscore.listener;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseListener;
import ink.ziip.championshipscore.api.game.craftingfeast.runtime.CraftingFeastArea;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.player.PlayerManager;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.test.TestIdentityRegistry.BindingSnapshot;
import ink.ziip.championshipscore.api.test.TestSessionManager;
import ink.ziip.championshipscore.api.test.auth.TestAuthGateway;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.AdminMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.configuration.config.message.ServerMessages;
import ink.ziip.championshipscore.platform.bukkit.text.ChatMessageText;
import ink.ziip.championshipscore.platform.bukkit.text.CrossServerChatText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.platform.bukkit.text.TeamChatCommandParser;
import ink.ziip.championshipscore.protocol.CrossServerChatMessage;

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
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.projectiles.ProjectileSource;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

public class PlayerListener extends BaseListener {
    private static final int TEST_AUTH_CONFIRM_RETRY_LIMIT = 600;
    private static final long TEST_AUTH_CONFIRM_RETRY_TICKS = 5L;
    private static final long TEST_AUTH_CONFIRM_TIMEOUT_NANOS = 120_000_000_000L;
    private final AtomicInteger onlinePlayerCount;
    private final Set<NamespacedKey> recipeKeys;

    private final PendingLogins pending = new PendingLogins();

    protected PlayerListener(ChampionshipsCore plugin) {
        super(plugin);
        onlinePlayerCount = new AtomicInteger(plugin.getServer().getOnlinePlayers().size());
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
        PlayerPresentation presentation = presentation(player);
        event.renderer(
                (source, sourceDisplayName, message, viewer) -> {
                    return presentation.chatLine(
                            player.getName(), ChatMessageText.format(player, message));
                });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void publishCrossServerChat(AsyncChatEvent event) {
        if (!plugin.getRedisManager().isReady()) return;
        String sourceInstance = plugin.getRedisManager().instanceId();
        if (sourceInstance == null || sourceInstance.isBlank()) return;
        Player player = event.getPlayer();
        PlayerPresentation presentation = presentation(player);
        Component message = ChatMessageText.format(player, event.message());
        plugin.getRedisManager()
                .publishChat(
                        CrossServerChatText.message(
                                sourceInstance,
                                player.getUniqueId(),
                                player.getName(),
                                presentation,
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

    void detachChatReceiver() {
        plugin.getRedisManager().setChatReceiver(null);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPlayerPreJoin(AsyncPlayerPreLoginEvent event) {
        // AuthBridge runs at LOWEST. Never create or migrate Core records for a
        // player that access control has already rejected.
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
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
            rejectIdentity(event);
            return;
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
        if (onlinePlayerCount.get() >= CCConfig.MAX_PLAYERS
                && !CCConfig.WHITELIST.contains(event.getName())
                && plugin.getTeamManager().getTeamByPlayer(event.getUniqueId()) == null
                && !(login instanceof PendingLogins.Formal(var identity)
                        && identity.membership() != null)) {
            event.kickMessage(
                    LegacyComponentSerializer.legacySection()
                            .deserialize(
                                    LegacyText.translateColorCodes(ServerMessages.SERVER_FULL)));
            event.setLoginResult(AsyncPlayerPreLoginEvent.Result.KICK_FULL);
            return;
        }
        pending.accept(
                event.getUniqueId(), event.getConnection().getAddress(), login, System.nanoTime());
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
        onlinePlayerCount.incrementAndGet();
        Player player = event.getPlayer();
        PlayerManager playerManager = plugin.getPlayerManager();
        var login =
                pending.consume(
                        player.getUniqueId(),
                        player.getConnection().getAddress(),
                        player.getName(),
                        System.nanoTime());
        if (login == null) {
            player.kick(identityFailure());
            return;
        }
        if (login instanceof PendingLogins.Test(var binding)) {
            var testSessions = plugin.getTestSessionManager();
            if (testSessions == null || !testSessions.ownsLogin(binding)) {
                player.kick(identityFailure());
                return;
            }
            // AuthMe may confirm after the player has joined. A revoked test login
            // must never enter the formal identity path.
            if (testSessions.isAuthenticatedTestIdentity(player.getName(), player.getUniqueId())) {
                if (!admitEphemeralTestIdentity(player, playerManager)) return;
            } else {
                awaitTestAuthentication(
                        player,
                        testSessions,
                        binding,
                        playerManager,
                        0,
                        System.nanoTime() + TEST_AUTH_CONFIRM_TIMEOUT_NANOS);
            }
        } else if (login instanceof PendingLogins.Formal(var identity)) {
            playerManager.acceptIdentity(identity);
        }
        PlayerPresentation presentation = presentation(player);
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
                                if (player.isOnline()
                                        && Bukkit.getPlayer(player.getUniqueId()) == player)
                                    plugin.getRankManager()
                                            .presentation()
                                            .replayRecentRankingSummary(player);
                            },
                            40L);
        }

        // A reconnecting cook gets a temporary recipe book from the current match.
        if (!(plugin.getGameManager().getBasePlayerArea(player.getUniqueId())
                        instanceof CraftingFeastArea feast)
                || !feast.managesRecipeBook(player)) player.discoverRecipes(recipeKeys);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void recoverDeveloperStateOnJoin(PlayerJoinEvent event) {
        TestSessionManager testSessions = plugin.getTestSessionManager();
        if (testSessions != null) testSessions.recoverDeveloperStateOnJoin(event.getPlayer());
    }

    private boolean admitEphemeralTestIdentity(Player player, PlayerManager playerManager) {
        try {
            playerManager.prepareEphemeralTestIdentity(player.getName(), player.getUniqueId());
            return true;
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Rejected test identity cache collision for "
                                    + player.getName()
                                    + " ("
                                    + player.getUniqueId()
                                    + ")",
                            failure);
            player.kick(identityFailure());
            return false;
        }
    }

    private void awaitTestAuthentication(
            Player player,
            TestSessionManager testSessions,
            BindingSnapshot binding,
            PlayerManager playerManager,
            int attempt,
            long deadlineNanos) {
        if (!player.isOnline() || Bukkit.getPlayer(player.getUniqueId()) != player) return;
        if (plugin.getTestSessionManager() != testSessions || !testSessions.ownsLogin(binding)) {
            player.kick(identityFailure());
            return;
        }
        if (testSessions.isAuthenticatedTestIdentity(player.getName(), player.getUniqueId())) {
            admitEphemeralTestIdentity(player, playerManager);
            return;
        }
        if (attempt >= TEST_AUTH_CONFIRM_RETRY_LIMIT || System.nanoTime() >= deadlineNanos) {
            player.kick(identityFailure());
            return;
        }
        Bukkit.getScheduler()
                .runTaskLater(
                        plugin,
                        () ->
                                awaitTestAuthentication(
                                        player,
                                        testSessions,
                                        binding,
                                        playerManager,
                                        attempt + 1,
                                        deadlineNanos),
                        TEST_AUTH_CONFIRM_RETRY_TICKS);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        onlinePlayerCount.updateAndGet(current -> Math.max(0, current - 1));
        Player player = event.getPlayer();
        PlayerPresentation presentation = presentation(player);
        event.quitMessage(
                Component.translatable(
                        "multiplayer.player.left", presentation.identity(player.getName())));
        if (plugin.getTestSessionManager() != null)
            plugin.getTestSessionManager().onPlayerDisconnect(player);
    }

    private PlayerPresentation presentation(Player player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        BaseGameInstance playerArea =
                plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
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
            BaseGameInstance shownArea = playerArea;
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
        String label = team == null ? ScoreMessages.PLACEHOLDER_SPECTATOR : team.getColoredName();
        return new PlayerPresentation(
                label,
                team == null ? null : team.getColorCode(),
                playerArea != null && team != null,
                false,
                MessageConfig.playerTextFormat());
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
