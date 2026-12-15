package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.auth.BanPresentation;
import ink.ziip.championshipscore.auth.BotLoginPolicy;

import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.PreLoginEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.config.Configuration;
import net.md_5.bungee.config.ConfigurationProvider;
import net.md_5.bungee.config.YamlConfiguration;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.UUID;

/**
 * Makes Bungee's offline login path publish the cc-web identity UUID before IP forwarding. AuthMe
 * remains responsible for password verification once the player reaches a backend.
 */
public final class ChampionshipsAuthProxyPlugin extends Plugin implements Listener {
    private static final String STATE_FILE_NAME = "state.properties";
    private static final String LEGACY_STATE_FILE_NAME = "ban-state.properties";

    private ProxyIdentityClient identities;
    private ProxyLoginResolver loginResolver;
    private String notBoundMessage;
    private BanPresentation banPresentation;
    private String revokedMessage;
    private String unavailableMessage;
    private String maintenanceMessage;
    private ProxyAccessState accessState;
    private ProxySyncLoop loop;
    private ProxyForwardingListener forwarding;
    private BotLoginPolicy botLoginPolicy;

    @Override
    public void onEnable() {
        try {
            Configuration config = loadConfiguration();
            ProxyBackendRouting.configure(
                    getProxy(), config.getStringList("backend-routing.resolve-on-connect"));
            identities =
                    new ProxyIdentityClient(
                            config.getString("api.base-url"),
                            config.getString("api.key-id"),
                            config.getString("api.hmac-secret"),
                            config.getBoolean("api.allow-insecure-private-http"),
                            Duration.ofSeconds(config.getLong("api.connect-timeout-seconds", 3)),
                            Duration.ofSeconds(config.getLong("api.request-timeout-seconds", 5)));
            notBoundMessage = config.getString("messages.unbound");
            banPresentation = BanPresentation.from(config::getString, "messages.banned");
            revokedMessage = config.getString("messages.revoked");
            unavailableMessage = config.getString("messages.unavailable");
            botLoginPolicy =
                    BotLoginPolicy.of(
                            config.getString("bot.username-prefix", "autobot"),
                            config.getStringList("bot.allowed-cidrs"));
            maintenanceMessage = config.getString("messages.maintenance");
            if (migrateLegacyStateFile(getDataFolder())) {
                getLogger()
                        .info(
                                "Migrated auth proxy state from "
                                        + LEGACY_STATE_FILE_NAME
                                        + " to "
                                        + STATE_FILE_NAME
                                        + ".");
            }
            accessState = new ProxyAccessState(new File(getDataFolder(), STATE_FILE_NAME));
            long maxStaleHours = config.getLong("offline-cache.max-stale-hours", 0);
            if (maxStaleHours < 0)
                throw new IllegalArgumentException(
                        "offline-cache.max-stale-hours must not be negative");
            loginResolver =
                    new ProxyLoginResolver(
                            identities,
                            accessState,
                            config.getBoolean("offline-cache.enabled", true),
                            maxStaleHours == 0 ? Duration.ZERO : Duration.ofHours(maxStaleHours),
                            getLogger());
            var banSynchronizer =
                    new ProxyBanSynchronizer(
                            identities,
                            accessState,
                            this::disconnectBannedPlayer,
                            this::disconnectRevokedPlayer,
                            getLogger());
            forwarding =
                    new ProxyForwardingListener(
                            config.getString("forwarding-ticket.hmac-secret", ""));
            getProxy().getPluginManager().registerListener(this, forwarding);
            getProxy().getPluginManager().registerListener(this, this);
            loop =
                    new ProxySyncLoop(
                            banSynchronizer,
                            Math.max(5L, config.getLong("api.poll-seconds", 10)),
                            config.getLong("api.long-poll-seconds", 20));
            loop.start();
            getLogger().info("Enabled cc-web identity UUID forwarding for offline-mode logins.");
        } catch (Exception exception) {
            getLogger()
                    .severe(
                            "Could not initialize ChampionshipsAuthProxy: "
                                    + exception.getMessage());
            getProxy().stop();
        }
    }

    @Override
    public void onDisable() {
        if (loop != null) loop.close();
        if (identities != null) identities.close();
        try {
            if (accessState != null) accessState.close();
        } catch (IOException failure) {
            getLogger()
                    .log(
                            java.util.logging.Level.SEVERE,
                            "Could not flush proxy state on shutdown",
                            failure);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(PreLoginEvent event) {
        event.registerIntent(this);
        getProxy().getScheduler().runAsync(this, () -> resolveLoginProfile(event));
    }

    private void resolveLoginProfile(PreLoginEvent event) {
        try {
            ProxyIdentityClient.LoginProfile profile =
                    loginResolver.lookup(event.getConnection().getName());
            if (!botLoginPolicy.allows(
                    event.getConnection().getName(),
                    event.getConnection().getAddress() instanceof java.net.InetSocketAddress socket
                            ? socket.getAddress()
                            : null,
                    profile.bot,
                    profile.allowedCidrs)) {
                reject(
                        event,
                        "BOT_SOURCE_REJECTED",
                        "Bot source address is not allowed",
                        notBoundMessage);
                return;
            }
            switch (profile.status) {
                case "ALLOWED" -> {
                    event.getConnection().setOnlineMode(false);
                    UUID uuid = UUID.fromString(profile.uuid);
                    event.getConnection().setUniqueId(uuid);
                    if (!event.isCancelled())
                        forwarding.allowed(
                                event.getConnection(),
                                uuid,
                                profile.bot != null
                                        ? profile.bot
                                        : botLoginPolicy.isBot(event.getConnection().getName()));
                }
                case "UNBOUND" ->
                        reject(event, "UNBOUND", "Minecraft account is not bound", notBoundMessage);
                case "BANNED" ->
                        reject(
                                event,
                                "BANNED",
                                banLogReason(profile.reason, profile.expiresAt),
                                banPresentation.render(profile.reason, profile.expiresAt));
                case "REVOKED" ->
                        reject(event, "REVOKED", "Server access has been revoked", revokedMessage);
                case "MAINTENANCE" ->
                        reject(
                                event,
                                "MAINTENANCE",
                                "Identity service is in maintenance mode",
                                maintenanceMessage);
                default ->
                        reject(
                                event,
                                "UNAVAILABLE",
                                "Unsupported profile status: " + profile.status,
                                unavailableMessage);
            }
        } catch (Exception exception) {
            String reason =
                    exception.getMessage() == null
                            ? exception.getClass().getSimpleName()
                            : exception.getMessage();
            reject(event, "UNAVAILABLE", reason, unavailableMessage);
        } finally {
            forwarding.discardCancelled(event);
            event.completeIntent(this);
        }
    }

    private Configuration loadConfiguration() throws Exception {
        File directory = getDataFolder();
        if (!directory.exists() && !directory.mkdirs())
            throw new IllegalStateException("Could not create plugin data directory");
        File file = new File(directory, "config.yml");
        if (!file.exists()) {
            try (InputStream input = getResourceAsStream("config.yml")) {
                if (input == null) throw new IllegalStateException("Missing bundled config.yml");
                Files.copy(input, file.toPath());
            }
        }
        try (InputStream defaults = getResourceAsStream("config.yml")) {
            return loadConfiguration(file, defaults);
        }
    }

    static Configuration loadConfiguration(File file, InputStream defaults) throws IOException {
        if (defaults == null) throw new IllegalStateException("Missing bundled config.yml");
        AuthProxyConfig.migrateIfNeeded(file.toPath());
        var provider = ConfigurationProvider.getProvider(YamlConfiguration.class);
        return provider.load(file, provider.load(defaults));
    }

    static boolean migrateLegacyStateFile(File dataDirectory) throws IOException {
        File stateFile = new File(dataDirectory, STATE_FILE_NAME);
        File legacyFile = new File(dataDirectory, LEGACY_STATE_FILE_NAME);
        if (stateFile.exists() || !legacyFile.isFile()) return false;
        Files.createDirectories(dataDirectory.toPath());
        try {
            Files.move(legacyFile.toPath(), stateFile.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(legacyFile.toPath(), stateFile.toPath());
        }
        return true;
    }

    private void reject(PreLoginEvent event, String status, String reason, String message) {
        getLogger().warning(rejectionLog(event.getConnection().getName(), status, reason));
        event.setCancelReason(TextComponent.fromLegacyText(ProxyText.format(message)));
        event.setCancelled(true);
    }

    static String rejectionLog(String username, String status, String reason) {
        return "Rejected login: player="
                + sanitizeLogValue(username, "unknown")
                + ", status="
                + sanitizeLogValue(status, "UNKNOWN")
                + ", reason="
                + sanitizeLogValue(reason, "not provided");
    }

    private static String banLogReason(String reason, String expiresAt) {
        return "banReason="
                + sanitizeLogValue(reason, "not provided")
                + ", expiresAt="
                + sanitizeLogValue(expiresAt, "not provided");
    }

    private static String sanitizeLogValue(String value, String fallback) {
        if (value == null || value.isBlank()) return fallback;
        StringBuilder sanitized = new StringBuilder(Math.min(value.length(), 500));
        boolean previousWhitespace = false;
        for (int index = 0; index < value.length() && sanitized.length() < 500; index++) {
            char character = value.charAt(index);
            boolean whitespace =
                    Character.isWhitespace(character) || Character.isISOControl(character);
            if (whitespace) {
                if (!previousWhitespace && sanitized.length() > 0) sanitized.append(' ');
            } else {
                sanitized.append(character);
            }
            previousWhitespace = whitespace;
        }
        String result = sanitized.toString().trim();
        return result.isEmpty() ? fallback : result;
    }

    private void disconnectBannedPlayer(String username, String reason, String expiresAt) {
        disconnect(
                username,
                banPresentation.render(reason, expiresAt),
                banLogReason(reason, expiresAt));
    }

    private void disconnectRevokedPlayer(String username, boolean bot) {
        disconnect(
                username,
                bot ? "Bot account is no longer enabled" : revokedMessage,
                "access revoked");
    }

    private void disconnect(String username, String message, String reason) {
        for (ProxiedPlayer player : getProxy().getPlayers()) {
            if (player.isConnected() && player.getName().equalsIgnoreCase(username)) {
                getLogger()
                        .warning(
                                "Disconnected player: player="
                                        + sanitizeLogValue(player.getName(), "unknown")
                                        + ", reason="
                                        + reason);
                player.disconnect(TextComponent.fromLegacyText(ProxyText.format(message)));
            }
        }
    }
}
