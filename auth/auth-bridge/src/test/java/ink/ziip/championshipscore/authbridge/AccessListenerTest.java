package ink.ziip.championshipscore.authbridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.auth.AuthAdmissionOwner;
import ink.ziip.championshipscore.auth.BanPresentation;
import ink.ziip.championshipscore.auth.ForwardingTicketMode;
import ink.ziip.championshipscore.auth.ProxyForwardingTicket;
import ink.ziip.championshipscore.authbridge.bridge.LocalAccessState;

import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

class AccessListenerTest {
    private static final String MAINTENANCE = "maintenance";
    private static final String UNAVAILABLE = "unavailable";
    private static final String UUID_MISMATCH = "uuid mismatch";
    private static final String PLAYER_UUID = "f84c6a79-34ab-4d3e-b64a-9b8c8d7b42fb";

    @TempDir Path tempDirectory;

    @Test
    void allowsBoundStatusIndependentPlayerAfterSynchronization() throws Exception {
        LocalAccessState state = synchronizedState();
        AccessListener listener = listener(state, true);

        AccessListener.AccessDecision decision = listener.accessDecision("PendingPlayer");

        assertEquals(AccessListener.AccessResult.ALLOWED, decision.result());
    }

    @Test
    void allowsKnownIdentityDuringPreLogin() throws Exception {
        LocalAccessState state = synchronizedState();
        state.recordIdentity("ApprovedPlayer", PLAYER_UUID);

        AccessListener.AccessDecision decision =
                listener(state, true).accessDecision("approvedplayer");

        assertEquals(AccessListener.AccessResult.ALLOWED, decision.result());
    }

    @Test
    void proxyModeDoesNotRepeatLocalAllowlistAdmission() throws Exception {
        LocalAccessState state = synchronizedState();

        AccessListener.AccessDecision decision =
                explicitListener(state, AuthAdmissionOwner.PROXY).accessDecision("UnknownPlayer");

        assertEquals(AccessListener.AccessResult.ALLOWED, decision.result());
    }

    @Test
    void bridgeModeRejectsUnknownAndLocallyBannedPlayers() throws Exception {
        LocalAccessState state = synchronizedState();
        AccessListener bridge = explicitListener(state, AuthAdmissionOwner.BRIDGE);

        assertEquals(
                AccessListener.AccessResult.UNBOUND,
                bridge.accessDecision("UnknownPlayer").result());

        state.recordIdentity("BannedPlayer", PLAYER_UUID);
        state.ban("BannedPlayer", "rule", null);
        assertEquals(
                AccessListener.AccessResult.BANNED, bridge.accessDecision("BannedPlayer").result());
    }

    @Test
    void backendAdmissionUsesConfiguredBanPresentation() throws Exception {
        var state = synchronizedState();
        state.recordIdentity("BannedPlayer", PLAYER_UUID);
        state.ban("BannedPlayer", "reason %expires%", null);
        var listener =
                new AccessListener(
                        state,
                        true,
                        MAINTENANCE,
                        UNAVAILABLE,
                        UUID_MISMATCH,
                        "unbound",
                        new BanPresentation(
                                "%reason% | %expires%", "rule", "account", "raw", "UTC"),
                        AuthAdmissionOwner.BRIDGE);
        var decision = listener.accessDecision("BannedPlayer");
        assertEquals(AccessListener.AccessResult.BANNED, decision.result());
        assertEquals("reason %expires% | account", decision.message());
    }

    @Test
    void reportsBridgeUnavailableBeforeFirstSynchronization() {
        AccessListener listener =
                listener(
                        new LocalAccessState(tempDirectory.resolve("closed.yml").toFile()),
                        true,
                        AuthAdmissionOwner.BRIDGE);

        AccessListener.AccessDecision decision = listener.accessDecision("PendingPlayer");

        assertEquals(AccessListener.AccessResult.BRIDGE_UNAVAILABLE, decision.result());
        assertEquals(UNAVAILABLE, decision.message());
    }

    @Test
    void failOpenAllowsBeforeFirstSynchronization() {
        AccessListener listener =
                listener(
                        new LocalAccessState(tempDirectory.resolve("open.yml").toFile()),
                        false,
                        AuthAdmissionOwner.BRIDGE);

        AccessListener.AccessDecision decision = listener.accessDecision("PendingPlayer");

        assertEquals(AccessListener.AccessResult.ALLOWED, decision.result());
    }

    @Test
    void rejectsEveryoneWhileMaintenanceIsActive() throws Exception {
        LocalAccessState state = synchronizedState();
        state.recordIdentity("ApprovedPlayer", PLAYER_UUID);
        state.beginMaintenance("13aa576f-fcb9-445c-9886-f830059d810c");

        AccessListener.AccessDecision decision =
                listener(state, true).accessDecision("ApprovedPlayer");

        assertEquals(AccessListener.AccessResult.MAINTENANCE, decision.result());
        assertEquals(MAINTENANCE, decision.message());
    }

    @Test
    void persistsExpectedUuidAndMaintenanceAcrossRestart() throws Exception {
        Path statePath = tempDirectory.resolve("identity-state.yml");
        LocalAccessState state = new LocalAccessState(statePath.toFile());
        state.recordIdentity("ApprovedPlayer", PLAYER_UUID);
        state.beginMaintenance("13aa576f-fcb9-445c-9886-f830059d810c");

        LocalAccessState restored = new LocalAccessState(statePath.toFile());

        assertEquals(UUID.fromString(PLAYER_UUID), restored.expectedUuid("approvedplayer"));
        assertTrue(restored.maintenanceInProgress());
    }

    @Test
    void verifiesTheEffectiveGameUuidInsteadOfTheWebsiteAccountId() throws Exception {
        Path statePath = tempDirectory.resolve("effective-uuid-state.yml");
        LocalAccessState state = new LocalAccessState(statePath.toFile());
        String websiteAccountId = "11111111-1111-4111-8111-111111111111";
        state.recordIdentity("ApprovedPlayer", websiteAccountId, PLAYER_UUID);
        state.advance("1");

        LocalAccessState restored = new LocalAccessState(statePath.toFile());
        assertEquals(UUID.fromString(PLAYER_UUID), restored.expectedUuid("ApprovedPlayer"));
        assertEquals(
                AccessListener.AccessResult.UUID_MISMATCH,
                listener(restored, true)
                        .accessDecision("ApprovedPlayer", UUID.fromString(websiteAccountId))
                        .result());
        assertEquals(
                AccessListener.AccessResult.ALLOWED,
                listener(restored, true)
                        .accessDecision("ApprovedPlayer", UUID.fromString(PLAYER_UUID))
                        .result());
    }

    @Test
    void rejectsUuidThatDoesNotMatchAuthlibIdentity() throws Exception {
        LocalAccessState state = synchronizedState();
        state.recordIdentity("ApprovedPlayer", PLAYER_UUID);

        AccessListener.AccessDecision decision =
                listener(state, true)
                        .accessDecision(
                                "ApprovedPlayer",
                                UUID.fromString("11111111-1111-4111-8111-111111111111"));

        assertEquals(AccessListener.AccessResult.UUID_MISMATCH, decision.result());
        assertEquals(UUID_MISMATCH, decision.message());
    }

    @Test
    void persistsPendingAcknowledgementUntilWebAcceptsIt() throws Exception {
        Path statePath = tempDirectory.resolve("pending-ack-state.yml");
        LocalAccessState state = new LocalAccessState(statePath.toFile());
        state.advance("9");

        LocalAccessState restored = new LocalAccessState(statePath.toFile());
        assertEquals("9", restored.pendingAcknowledgement().cursor());

        restored.confirmAcknowledged("9");
        assertNull(new LocalAccessState(statePath.toFile()).pendingAcknowledgement());
    }

    @Test
    void replayProtectsPriorBansAndHoldsFailClosedAdmissionsAcrossRestart() throws Exception {
        var file = tempDirectory.resolve("replay.yml").toFile();
        var state = new LocalAccessState(file);
        state.recordIdentity("Player", PLAYER_UUID);
        state.advance("20");
        state.ban("Player", "rule", null);
        state.beginResynchronization();
        state.replaceBans(java.util.Map.of());
        state.unban("Player");
        state.advance("1");

        var replay = new LocalAccessState(file);
        var listener = explicitListener(replay, AuthAdmissionOwner.BRIDGE);
        assertEquals(
                AccessListener.AccessResult.BANNED, listener.accessDecision("Player").result());
        assertEquals(
                AccessListener.AccessResult.BRIDGE_UNAVAILABLE,
                listener.accessDecision("Other").result());
        replay.finishResynchronization();
        assertEquals(
                AccessListener.AccessResult.ALLOWED, listener.accessDecision("Player").result());
    }

    @Test
    void malformedStoredUuidAndBanAreQuarantinedUntilRepaired() throws Exception {
        Path path = tempDirectory.resolve("corrupt.yml");
        java.nio.file.Files.writeString(
                path,
                """
                synchronized-once: true
                identities:
                  Player: {account-id: '%1$s', minecraft-uuid: 'bad'}
                  Empty: {account-id: '%1$s', minecraft-uuid: ''}
                  Banned: {account-id: '%1$s', minecraft-uuid: '%1$s'}
                bans:
                  Banned: {reason: rule, expires-at: 'bad'}
                """
                        .formatted(PLAYER_UUID));
        var initial = new LocalAccessState(path.toFile());
        initial.advance("4");
        var state = new LocalAccessState(path.toFile());
        var listener = explicitListener(state, AuthAdmissionOwner.BRIDGE);
        for (String name : java.util.List.of("Player", "Empty", "Banned")) {
            assertEquals(
                    AccessListener.AccessResult.BRIDGE_UNAVAILABLE,
                    listener.accessDecision(name).result());
            assertEquals(
                    AccessListener.AccessResult.BRIDGE_UNAVAILABLE,
                    explicitListener(state, AuthAdmissionOwner.PROXY)
                            .accessDecision(name)
                            .result());
        }
        state.recordIdentity("Player", PLAYER_UUID);
        state.unban("Banned");
        assertEquals(
                AccessListener.AccessResult.ALLOWED, listener.accessDecision("Player").result());
        assertEquals(
                AccessListener.AccessResult.ALLOWED, listener.accessDecision("Banned").result());
    }

    @Test
    void loginRechecksMaintenanceBanAndUuidAfterPreLoginApproval() throws Exception {
        var state = synchronizedState();
        var listener = explicitListener(state, AuthAdmissionOwner.BRIDGE);
        var id = UUID.fromString(PLAYER_UUID);
        var address = InetAddress.getLoopbackAddress();
        Player player =
                (Player)
                        java.lang.reflect.Proxy.newProxyInstance(
                                Player.class.getClassLoader(),
                                new Class<?>[] {Player.class},
                                (proxy, method, args) ->
                                        switch (method.getName()) {
                                            case "getUniqueId" -> id;
                                            case "getName" -> "Player";
                                            default -> throw new AssertionError(method);
                                        });
        for (String change : java.util.List.of("maintenance", "ban", "mismatch")) {
            state.recordIdentity("Player", PLAYER_UUID);
            listener.onPreLogin(event("host", id, address));
            assertTrue(state.hasPendingLogins());
            switch (change) {
                case "maintenance" -> state.beginMaintenance("job");
                case "ban" -> state.ban("Player", "rule", null);
                default -> state.recordIdentity("Player", UUID.randomUUID().toString());
            }
            var login = new PlayerLoginEvent(player, "host", address);
            listener.onPlayerLogin(login);
            assertEquals(PlayerLoginEvent.Result.KICK_OTHER, login.getResult());
            assertFalse(state.hasPendingLogins());
            state.clearMaintenance("job");
            state.unban("Player");
        }
    }

    private LocalAccessState synchronizedState() throws Exception {
        LocalAccessState state =
                new LocalAccessState(tempDirectory.resolve(UUID.randomUUID() + ".yml").toFile());
        state.advance("1");
        return state;
    }

    private static AccessListener listener(LocalAccessState state, boolean failClosed) {
        return listener(state, failClosed, AuthAdmissionOwner.PROXY);
    }

    private static AccessListener listener(
            LocalAccessState state, boolean failClosed, AuthAdmissionOwner owner) {
        return new AccessListener(
                state,
                failClosed,
                MAINTENANCE,
                UNAVAILABLE,
                UUID_MISMATCH,
                "unbound",
                new BanPresentation("banned", "rule", "account", "raw", "UTC"),
                owner);
    }

    private static AccessListener explicitListener(
            LocalAccessState state, AuthAdmissionOwner owner) {
        return new AccessListener(
                state,
                true,
                MAINTENANCE,
                UNAVAILABLE,
                UUID_MISMATCH,
                "unbound",
                new BanPresentation("banned", "rule", "account", "raw", "UTC"),
                owner);
    }

    @Test
    void verifiesForwardingBeforeAdmissionAndRejectsReplays() throws Exception {
        String secret = "x".repeat(32);
        var verifier =
                new ProxyForwardingTicket.Verifier(
                        ForwardingTicketMode.REQUIRED, secret, Duration.ofSeconds(60));
        var listener =
                new AccessListener(
                        synchronizedState(),
                        true,
                        MAINTENANCE,
                        UNAVAILABLE,
                        UUID_MISMATCH,
                        "unbound",
                        new BanPresentation("banned", "rule", "account", "raw", "UTC"),
                        AuthAdmissionOwner.PROXY,
                        ink.ziip.championshipscore.auth.BotLoginPolicy.of(
                                "autobot", java.util.List.of()),
                        null,
                        verifier,
                        "ticket rejected");
        UUID id = UUID.randomUUID();
        InetAddress address = InetAddress.getLoopbackAddress();
        String token = new ProxyForwardingTicket(secret).mint("Player", id, address, false);
        String host = ProxyForwardingTicket.attachToken("host", token) + ":25565";
        var accepted = event(host, id, address);
        listener.onPreLogin(accepted);
        assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, accepted.getLoginResult());
        for (String invalid : new String[] {host, "host:25565", "host;cct=bad"}) {
            var rejected = event(invalid, id, address);
            listener.onPreLogin(rejected);
            assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, rejected.getLoginResult());
            assertEquals(
                    net.kyori.adventure.text.Component.text("ticket rejected"),
                    rejected.kickMessage());
        }
    }

    private static AsyncPlayerPreLoginEvent event(String hostname, UUID id, InetAddress address) {
        return new AsyncPlayerPreLoginEvent(
                "Player", address, address, id, false, null, hostname, null) {
            @Override
            public String getName() {
                return "Player";
            }

            @Override
            public UUID getUniqueId() {
                return id;
            }
        };
    }
}
