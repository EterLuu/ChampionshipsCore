package ink.ziip.championshipscore.authbridge;

import ink.ziip.championshipscore.auth.AuthAdmissionOwner;
import ink.ziip.championshipscore.auth.BanPresentation;
import ink.ziip.championshipscore.auth.BotLoginPolicy;
import ink.ziip.championshipscore.auth.ProxyForwardingTicket.Verifier;
import ink.ziip.championshipscore.auth.SignedRequests;
import ink.ziip.championshipscore.authbridge.authme.AuthMeHashStore;
import ink.ziip.championshipscore.authbridge.bridge.BridgeApiClient;
import ink.ziip.championshipscore.authbridge.bridge.BridgeSyncLoop;
import ink.ziip.championshipscore.authbridge.bridge.BridgeSynchronizer;
import ink.ziip.championshipscore.authbridge.bridge.BridgeUuidResolver;
import ink.ziip.championshipscore.authbridge.bridge.LocalAccessState;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.time.Duration;

public final class ChampionshipsAuthBridgePlugin extends JavaPlugin {
    private BridgeSyncLoop loop;
    private BridgeApiClient client;
    private BridgeUuidResolver uuidResolver;

    @Override
    public void onDisable() {
        if (loop != null) loop.close();
        getServer().getScheduler().cancelTasks(this);
        if (client != null) client.close();
        if (uuidResolver != null) uuidResolver.close();
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            AuthBridgeConfig.migrateIfNeeded(getDataFolder().toPath().resolve("config.yml"));
            reloadConfig();
        } catch (java.io.IOException invalid) {
            throw new IllegalStateException("Cannot load AuthBridge config.yml", invalid);
        }
        String secret = getConfig().getString("api.hmac-secret", "");
        if (!SignedRequests.validSecret(secret))
            throw new IllegalStateException("Configure a valid AUTH secret in api.hmac-secret");
        AuthAdmissionOwner admissionOwner =
                AuthAdmissionOwner.parse(
                        getConfig().getString("access.admission-owner", "PROXY"),
                        AuthAdmissionOwner.PROXY);
        var state = new LocalAccessState(new File(getDataFolder(), "state.yml"));
        client =
                new BridgeApiClient(
                        getConfig().getString("api.base-url", "http://127.0.0.1:3000"),
                        secret,
                        getConfig().getBoolean("api.allow-insecure-private-http", false),
                        Duration.ofSeconds(getConfig().getLong("api.connect-timeout-seconds", 5)),
                        Duration.ofSeconds(getConfig().getLong("api.request-timeout-seconds", 10)));
        var banPresentation = BanPresentation.from(this::configuredText, "messages.banned");
        uuidResolver =
                new BridgeUuidResolver(
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(10),
                        getConfig().getString("mojang-profile-base-url"));
        var synchronizer =
                new BridgeSynchronizer(
                        this,
                        client,
                        new AuthMeHashStore(),
                        state,
                        configuredText("messages.username-updated"),
                        configuredText("messages.revoked"),
                        uuidResolver,
                        admissionOwner,
                        banPresentation);
        getServer()
                .getPluginManager()
                .registerEvents(
                        new AccessListener(
                                state,
                                getConfig()
                                        .getBoolean("access.fail-closed-before-first-sync", true),
                                configuredText("messages.maintenance"),
                                configuredText("messages.unavailable"),
                                configuredText("messages.uuid-mismatch"),
                                configuredText("messages.unbound"),
                                banPresentation,
                                admissionOwner,
                                BotLoginPolicy.of(
                                        getConfig().getString("bot.username-prefix", "autobot"),
                                        getConfig().getStringList("bot.allowed-cidrs")),
                                (ink.ziip.championshipscore.spi.CorePlugin)
                                        getServer()
                                                .getPluginManager()
                                                .getPlugin("ChampionshipsCore"),
                                Verifier.configured(
                                        getConfig().getString("forwarding-ticket.mode", "DISABLED"),
                                        secret,
                                        getConfig().getLong("forwarding-ticket.ttl-seconds", 60)),
                                configuredText("forwarding-ticket.rejected-message")),
                        this);
        loop =
                new BridgeSyncLoop(
                        synchronizer,
                        Math.max(5L, getConfig().getLong("api.poll-seconds", 10)),
                        getConfig().getLong("api.long-poll-seconds", 20));
        loop.start();
        getLogger()
                .info(
                        "Auth bridge enabled; AuthMe "
                                + fr.xephi.authme.api.v3.AuthMeApi.getInstance()
                                        .getPluginVersion());
    }

    private String configuredText(String path) {
        if (!getConfig().isString(path)) throw new IllegalArgumentException(path + " must be text");
        return getConfig().getString(path);
    }
}
