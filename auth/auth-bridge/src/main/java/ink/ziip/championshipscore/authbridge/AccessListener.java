package ink.ziip.championshipscore.authbridge;

import fr.xephi.authme.events.LoginEvent;
import fr.xephi.authme.events.RestoreSessionEvent;

import ink.ziip.championshipscore.auth.AuthAdmissionOwner;
import ink.ziip.championshipscore.auth.BanPresentation;
import ink.ziip.championshipscore.auth.BotLoginPolicy;
import ink.ziip.championshipscore.auth.ProxyForwardingTicket.Verifier;
import ink.ziip.championshipscore.authbridge.bridge.LocalAccessState;
import ink.ziip.championshipscore.spi.CorePlugin;
import ink.ziip.championshipscore.spi.test.TestSessionManager;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class AccessListener implements Listener {
    private final Verifier verifier;
    private final String ticketRejectedMessage;
    private final CorePlugin core;
    private final LocalAccessState state;
    private final boolean failClosed;
    private final String maintenanceMessage;
    private final String unavailableMessage;
    private final String uuidMismatchMessage;
    private final String unboundMessage;
    private final BanPresentation banPresentation;
    private final AuthAdmissionOwner admissionOwner;
    private final BotLoginPolicy botLoginPolicy;

    /** Compatibility constructor for non-Bot bridge tests and older embedders. */
    public AccessListener(
            LocalAccessState state,
            boolean failClosed,
            String maintenanceMessage,
            String unavailableMessage,
            String uuidMismatchMessage,
            String unboundMessage,
            BanPresentation banPresentation,
            AuthAdmissionOwner admissionOwner) {
        this(
                state,
                failClosed,
                maintenanceMessage,
                unavailableMessage,
                uuidMismatchMessage,
                unboundMessage,
                banPresentation,
                admissionOwner,
                BotLoginPolicy.of("__bot__", java.util.List.of()));
    }

    public AccessListener(
            LocalAccessState state,
            boolean failClosed,
            String maintenanceMessage,
            String unavailableMessage,
            String uuidMismatchMessage,
            String unboundMessage,
            BanPresentation banPresentation,
            AuthAdmissionOwner admissionOwner,
            BotLoginPolicy botLoginPolicy) {
        this(
                state,
                failClosed,
                maintenanceMessage,
                unavailableMessage,
                uuidMismatchMessage,
                unboundMessage,
                banPresentation,
                admissionOwner,
                botLoginPolicy,
                null);
    }

    AccessListener(
            LocalAccessState state,
            boolean failClosed,
            String maintenanceMessage,
            String unavailableMessage,
            String uuidMismatchMessage,
            String unboundMessage,
            BanPresentation banPresentation,
            AuthAdmissionOwner admissionOwner,
            BotLoginPolicy botLoginPolicy,
            CorePlugin core) {
        this(
                state,
                failClosed,
                maintenanceMessage,
                unavailableMessage,
                uuidMismatchMessage,
                unboundMessage,
                banPresentation,
                admissionOwner,
                botLoginPolicy,
                core,
                Verifier.disabled(),
                "");
    }

    AccessListener(
            LocalAccessState state,
            boolean failClosed,
            String maintenanceMessage,
            String unavailableMessage,
            String uuidMismatchMessage,
            String unboundMessage,
            BanPresentation banPresentation,
            AuthAdmissionOwner admissionOwner,
            BotLoginPolicy botLoginPolicy,
            CorePlugin core,
            Verifier verifier,
            String ticketRejectedMessage) {
        this.verifier = verifier;
        this.ticketRejectedMessage = ticketRejectedMessage;
        this.core = core;
        this.state = state;
        if (this.core != null) {
            this.core.registerBotAccountLookup(this::isAuthoritativeBot);
        }
        this.failClosed = failClosed;
        this.maintenanceMessage = maintenanceMessage;
        this.unavailableMessage = unavailableMessage;
        this.uuidMismatchMessage = uuidMismatchMessage;
        this.unboundMessage = unboundMessage;
        this.banPresentation = java.util.Objects.requireNonNull(banPresentation, "banPresentation");
        this.admissionOwner = java.util.Objects.requireNonNull(admissionOwner, "admissionOwner");
        this.botLoginPolicy = java.util.Objects.requireNonNull(botLoginPolicy, "botLoginPolicy");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        if (!verifier.verify(
                event.getHostname(), event.getName(), event.getUniqueId(), event.getAddress())) {
            event.disallow(
                    AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    BridgeText.component(ticketRejectedMessage));
            return;
        }
        if (!allowsBotLogin(event.getName(), event.getAddress())) {
            event.disallow(
                    AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    BridgeText.component("Bot source address is not allowed."));
            return;
        }
        AccessDecision decision = accessDecision(event.getName(), event.getUniqueId());
        if (decision.result() != AccessResult.ALLOWED) {
            event.disallow(
                    AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    BridgeText.component(decision.message()));
            return;
        }
        if (!state.approveLogin(event.getUniqueId())) {
            event.disallow(
                    AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    BridgeText.component(maintenanceMessage));
            return;
        }
        if (isAuthoritativeBot(event.getName()) && core != null && core.isEnabled()) {
            core.onFormalBotPreJoin(event.getUniqueId(), event.getName());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerLogin(PlayerLoginEvent event) {
        var player = event.getPlayer();
        state.finishLogin(player.getUniqueId());
        if (event.getResult() != PlayerLoginEvent.Result.ALLOWED) return;
        var decision = accessDecision(player.getName(), player.getUniqueId());
        if (decision.result() != AccessResult.ALLOWED) {
            event.disallow(
                    PlayerLoginEvent.Result.KICK_OTHER, BridgeText.component(decision.message()));
        } else if (!allowsBotLogin(player.getName(), event.getAddress())) {
            event.disallow(
                    PlayerLoginEvent.Result.KICK_OTHER,
                    BridgeText.component("Bot source address is not allowed."));
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        state.finishLogin(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        state.finishLogin(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAuthMeLogin(LoginEvent event) {
        verifyAndConfirmAuthMeSession(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAuthMeRestoreSession(RestoreSessionEvent event) {
        verifyAndConfirmAuthMeSession(event.getPlayer());
    }

    private void verifyAndConfirmAuthMeSession(org.bukkit.entity.Player player) {
        if (!allowsBotLogin(
                player.getName(),
                player.getAddress() == null ? null : player.getAddress().getAddress())) {
            player.kick(BridgeText.component("Bot source address is not allowed."));
            return;
        }
        AccessDecision decision = accessDecision(player.getName(), player.getUniqueId());
        if (decision.result() != AccessResult.ALLOWED)
            player.kick(BridgeText.component(decision.message()));
        else {
            confirmCoreTestIdentity(player);
            confirmCoreFormalBotIdentity(player);
        }
    }

    private boolean isAuthoritativeBot(String username) {
        LocalAccessState.Identity identity = state.identity(username);
        return identity != null && Boolean.TRUE.equals(identity.bot());
    }

    private void confirmCoreFormalBotIdentity(org.bukkit.entity.Player player) {
        if (core == null || !core.isEnabled() || !isAuthoritativeBot(player.getName())) return;
        core.onFormalBotLoginConfirmed(player);
    }

    private boolean allowsBotLogin(String username, java.net.InetAddress address) {
        LocalAccessState.Identity identity = state.identity(username);
        return identity == null
                ? botLoginPolicy.allows(username, address)
                : botLoginPolicy.allows(username, address, identity.bot(), identity.allowedCidrs());
    }

    private void confirmCoreTestIdentity(org.bukkit.entity.Player player) {

        TestSessionManager tests = core == null ? null : core.getTestSessionManager();
        if (core == null
                || !core.isEnabled()
                || tests == null
                || !tests.hasTestLease(player.getName())) return;
        core.onTestLoginConfirmed(player);
    }

    AccessDecision accessDecision(String username) {
        if (state.maintenanceInProgress())
            return new AccessDecision(AccessResult.MAINTENANCE, maintenanceMessage);
        if (state.corrupted(username))
            return new AccessDecision(AccessResult.BRIDGE_UNAVAILABLE, unavailableMessage);
        if (admissionOwner == AuthAdmissionOwner.BRIDGE) {
            LocalAccessState.Ban ban = state.activeBan(username, java.time.Instant.now());
            if (ban != null)
                return new AccessDecision(
                        AccessResult.BANNED, banPresentation.render(ban.reason(), ban.expiresAt()));
            if (failClosed && state.resynchronizing())
                return new AccessDecision(AccessResult.BRIDGE_UNAVAILABLE, unavailableMessage);
            if (!state.synchronizedOnce()) {
                if (failClosed)
                    return new AccessDecision(AccessResult.BRIDGE_UNAVAILABLE, unavailableMessage);
                return new AccessDecision(AccessResult.ALLOWED, "");
            }
            if (!state.hasIdentity(username)) {
                return new AccessDecision(AccessResult.UNBOUND, unboundMessage);
            }
        }
        return new AccessDecision(AccessResult.ALLOWED, "");
    }

    AccessDecision accessDecision(String username, java.util.UUID actualUuid) {
        AccessDecision decision = accessDecision(username);
        if (decision.result() != AccessResult.ALLOWED) return decision;
        java.util.UUID expectedUuid = state.expectedUuid(username);
        if (expectedUuid != null && !expectedUuid.equals(actualUuid)) {
            return new AccessDecision(AccessResult.UUID_MISMATCH, uuidMismatchMessage);
        }
        return decision;
    }

    enum AccessResult {
        ALLOWED,
        UNBOUND,
        BANNED,
        MAINTENANCE,
        UUID_MISMATCH,
        BRIDGE_UNAVAILABLE
    }

    record AccessDecision(AccessResult result, String message) {}
}
