package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoPortalRouter;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.redis.RedisMatchConsumer;
import ink.ziip.championshipscore.redis.RedisMatchTransport;

import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.logging.Level;

/** Dedicated Folia execution plugin. ChampionshipsCore remains the authoritative control plane. */
public final class BingoWorkerPlugin extends JavaPlugin {
    private ServerTickClock gameTime;
    private WorkerConfig workerConfig;
    private MovementAuthority movementAuthority;
    private RedisMatchTransport transport;
    private DurableEventOutbox outbox;
    private RedisMatchConsumer consumer;
    private PluginMessagePlayerRouter router;
    private WorkerMatchRegistry registry;
    private PlatformScheduler scheduler;
    private WorkerChampionshipPlaceholder placeholder;
    private WorkerWorldController worlds;
    private WorkerChatService chat;
    private WorkerVisibilityManager visibility;
    private SpectatorProtocolGateway playerPackets;

    ServerTickClock gameTime() {
        return gameTime;
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            WorkerConfig.migrateIfNeeded(getDataFolder().toPath().resolve("config.yml"));
            reloadConfig();
            workerConfig = WorkerConfig.load(getConfig());
        } catch (IOException | RuntimeException invalid) {
            getLogger().log(Level.SEVERE, "Invalid Bingo worker configuration", invalid);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (workerConfig.forwardingVerifier().enabled())
            getServer()
                    .getPluginManager()
                    .registerEvents(
                            new WorkerForwardingListener(
                                    workerConfig.forwardingVerifier(),
                                    workerConfig.ticketRejectedMessage()),
                            this);
        if (!workerConfig.enabled()) {
            getLogger()
                    .warning(
                            "Bingo worker is disabled in config.yml; Redis and match runtime were"
                                    + " not started");
            return;
        }

        if (workerConfig.testEnabled())
            ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel.register(
                    this);
        movementAuthority = new MovementAuthority();
        movementAuthority.register(this);
        scheduler = new PlatformScheduler(this);
        gameTime = ServerTickClock.global(scheduler);
        // Folia invokes plugin enablement from the server thread, which is not the
        // global region thread. World creation and game-rule changes must run there.
        scheduler.runGlobal(this::enableRuntime);
    }

    private void enableRuntime() {
        if (!isEnabled()) return;

        try {
            playerPackets =
                    new SpectatorProtocolGateway(
                            this,
                            playerId -> {
                                var current = registry;
                                return current != null && current.isSpectator(playerId);
                            },
                            WorkerMenuService::isReadOnly);
            worlds = new WorkerWorldController(this, workerConfig);
            if (!loadWorlds()) {
                throw new IllegalStateException("Unable to load all configured Bingo dimensions");
            }
            transport = new RedisMatchTransport(workerConfig.redis());
            var journal = new WorkerMatchJournal(getDataFolder().toPath().resolve("matches"));
            outbox =
                    new DurableEventOutbox(
                            transport,
                            getDataFolder().toPath().resolve("outbox"),
                            this::stagingFailed,
                            journal);
            outbox.initialize();
            router = new PluginMessagePlayerRouter(this, workerConfig.proxyChannel());
            registry =
                    new WorkerMatchRegistry(
                            this,
                            movementAuthority,
                            workerConfig,
                            outbox,
                            router,
                            transport::lobbyReady,
                            worlds,
                            journal);
            visibility = new WorkerVisibilityManager(this, registry, playerPackets);
            chat = new WorkerChatService(this, workerConfig, registry);
            if (getCommand("cc") != null)
                getCommand("cc").setExecutor(new WorkerPlayCommand(registry));
            registerPlaceholderApi();
            getServer()
                    .getPluginManager()
                    .registerEvents(new WorkerListener(this, registry, chat), this);
            getServer()
                    .getPluginManager()
                    .registerEvents(
                            new BingoPortalRouter(
                                    workerConfig.overworld(),
                                    workerConfig.nether(),
                                    workerConfig.end()),
                            this);
            consumer =
                    new RedisMatchConsumer(
                            workerConfig.redis(),
                            workerConfig.consumer(),
                            workerConfig.redis().commandStream(),
                            new WorkerPresentations(transport::fetchPresentation, registry::handle),
                            error ->
                                    getLogger()
                                            .log(
                                                    Level.SEVERE,
                                                    "Redis command consumer failure",
                                                    error));
        } catch (IOException | RuntimeException failure) {
            getLogger().log(Level.SEVERE, "Unable to initialize Bingo worker runtime", failure);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        outbox.replay()
                .thenCompose(
                        replayed -> {
                            if (replayed > 0)
                                getLogger().info("Replayed durable Bingo events: " + replayed);
                            return registry.recover();
                        })
                .thenCompose(
                        ready -> {
                            if (!ready || !isEnabled())
                                return java.util.concurrent.CompletableFuture.completedFuture(
                                        false);
                            return consumer.start()
                                    .thenCompose(
                                            ignored ->
                                                    chat.start()
                                                            .exceptionally(
                                                                    failure -> {
                                                                        getLogger()
                                                                                .log(
                                                                                        Level
                                                                                                .WARNING,
                                                                                        "Cross-server"
                                                                                            + " chat"
                                                                                            + " bridge"
                                                                                            + " is unavailable;"
                                                                                            + " Bingo"
                                                                                            + " matches"
                                                                                            + " remain"
                                                                                            + " enabled",
                                                                                        failure);
                                                                        return null;
                                                                    }))
                                    .thenApply(ignored -> true);
                        })
                .whenComplete(
                        (ready, failure) -> {
                            if (!isEnabled()) return;
                            scheduler.runGlobal(
                                    () -> {
                                        if (!isEnabled()) return;
                                        if (failure != null) {
                                            getLogger()
                                                    .log(
                                                            Level.SEVERE,
                                                            "Unable to recover Bingo or start Redis"
                                                                    + " consumer",
                                                            failure);
                                            getServer().getPluginManager().disablePlugin(this);
                                        } else if (Boolean.TRUE.equals(ready)) {
                                            getLogger()
                                                    .info(
                                                            "Bingo worker ready: "
                                                                    + workerConfig.workerId());
                                            for (Player player : getServer().getOnlinePlayers())
                                                registry.onJoin(player);
                                            scheduler.runGlobalTimer(
                                                    this::scanOnlinePlayers, 20L, 20L);
                                        }
                                    });
                        });
    }

    private void stagingFailed(ink.ziip.championshipscore.protocol.MatchEvent event) {
        if (!isEnabled()) return;
        scheduler.runGlobal(
                () -> {
                    if (!isEnabled() || registry == null) return;
                    var session = registry.activeSession();
                    if (session != null
                            && session.matchId().equals(event.matchId())
                            && session.epoch() == event.epoch())
                        session.abort("event-staging-failed");
                });
    }

    private boolean loadWorlds() {
        boolean freshWorldRequired =
                getServer().getWorld(workerConfig.overworld()) == null
                        || getServer().getWorld(workerConfig.nether()) == null
                        || getServer().getWorld(workerConfig.end()) == null;
        OptionalLong seed =
                new WorkerSeedFilter(this, workerConfig.seedFilter())
                        .selectSeed(freshWorldRequired);
        return loadWorld(workerConfig.overworld(), World.Environment.NORMAL, seed)
                && loadWorld(workerConfig.nether(), World.Environment.NETHER, seed)
                && loadWorld(workerConfig.end(), World.Environment.THE_END, seed);
    }

    private boolean loadWorld(String name, World.Environment environment, OptionalLong seed) {
        World world = getServer().getWorld(name);
        if (world == null) {
            WorldCreator creator = new WorldCreator(name).environment(environment);
            seed.ifPresent(creator::seed);
            world = creator.createWorld();
        }
        if (world == null) return false;
        worlds.configureAndFreeze(world);
        return true;
    }

    SpectatorProtocolGateway playerPackets() {
        return playerPackets;
    }

    void reconcilePlayerVisibility() {
        if (visibility != null) visibility.reconcile();
    }

    private void scanOnlinePlayers() {
        if (registry == null) return;
        List<Player> players = List.copyOf(getServer().getOnlinePlayers());
        for (Player player : players) registry.requestObserve(player);
    }

    private void registerPlaceholderApi() {
        if (!getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            getLogger()
                    .info(
                            "PlaceholderAPI is not installed; %cc_*% worker placeholders are"
                                    + " disabled");
            return;
        }
        placeholder = new WorkerChampionshipPlaceholder(this, registry);
        if (!placeholder.register()) {
            getLogger().warning("Unable to register the worker %cc_*% PlaceholderAPI expansion");
            placeholder = null;
        }
    }

    @Override
    public void onDisable() {
        // Do not synchronously abort live matches here: Folia disables plugins off
        // the global/region threads and abort mutates worlds and players. The Core
        // heartbeat fence treats this worker as unavailable; accepted events have
        // already been persisted by the durable outbox.
        if (registry != null) {
            registry.cancelPendingRespawns();
            registry.close();
        }
        var previous = registry;
        if (previous != null) {
            var manager = getServer().getPluginManager();
            var packetPlugin = manager.getPlugin("packetevents");
            if (packetPlugin != null && packetPlugin.isEnabled()) {
                PlatformScheduler cleanup = new PlatformScheduler(packetPlugin);
                if (visibility != null) visibility.close(cleanup);
                var active = previous.activeSession();
                if (active != null) {
                    active.clearTeams(cleanup);
                    active.spectators()
                            .close(
                                    cleanup,
                                    role -> {
                                        var installed = manager.getPlugin(getName());
                                        return !isEnabled()
                                                && (installed == null || installed == this)
                                                && registry == previous
                                                && previous.ownsState(active, role);
                                    });
                }
            }
        }
        if (movementAuthority != null) movementAuthority.close();
        if (playerPackets != null) playerPackets.close();
        playerPackets = null;
        if (placeholder != null) placeholder.unregister();
        placeholder = null;
        if (consumer != null) consumer.close();
        if (chat != null) chat.close();
        if (router != null) router.close();
        if (scheduler != null) scheduler.cancelGlobalAndAsyncTasks();
        if (outbox != null) outbox.closeGracefully(Duration.ofSeconds(5));
        else if (transport != null) transport.close();
    }
}
