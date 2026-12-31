package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.anticheat.VulcanBotExemptionBridge;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldService;
import ink.ziip.championshipscore.platform.bukkit.world.lifecycle.FoliaWorldLifecycleBridge;
import ink.ziip.championshipscore.platform.bukkit.world.portal.MultiWorldPortalRouter;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.redis.RedisFailureLog;
import ink.ziip.championshipscore.redis.RedisMatchConsumer;
import ink.ziip.championshipscore.redis.RedisMatchTransport;
import ink.ziip.championshipscore.worker.command.WorkerPlayCommand;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.presentation.WorkerChampionshipPlaceholder;
import ink.ziip.championshipscore.worker.presentation.WorkerMenuService;
import ink.ziip.championshipscore.worker.presentation.WorkerPresentations;
import ink.ziip.championshipscore.worker.routing.WorkerForwardingListener;
import ink.ziip.championshipscore.worker.routing.WorkerListener;
import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;
import ink.ziip.championshipscore.worker.session.WorkerSlotDirectory;
import ink.ziip.championshipscore.worker.spectator.WorkerVisibilityManager;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;
import ink.ziip.championshipscore.worker.storage.WorkerMatchJournal;
import ink.ziip.championshipscore.worker.storage.WorkerStorageMigration;
import ink.ziip.championshipscore.worker.world.WorkerWorldController;
import ink.ziip.championshipscore.worker.world.WorkerWorldResetCoordinator;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;

/** Dedicated Folia execution plugin. ChampionshipsCore remains the authoritative control plane. */
public final class WorldWorkerPlugin extends JavaPlugin
        implements SpectatorProtocolGateway.AsyncTeleportHost {
    private ServerTickClock gameTime;
    private WorkerConfig workerConfig;
    private MovementAuthority movementAuthority;
    private final List<Slot> slots = new ArrayList<>();
    private ManagedWorldService managed;

    private record Slot(
            WorkerConfig config,
            WorkerWorldController controller,
            WorkerMatchRegistry registry,
            DurableEventOutbox outbox,
            RedisMatchConsumer consumer) {}

    private PluginMessagePlayerRouter router;

    private record Clients(
            RedisMatchTransport transport,
            RedisMatchConsumer consumer,
            AtomicReference<WorkerMatchRegistry> target) {
        void discard() {
            Thread.ofVirtual()
                    .start(
                            () -> {
                                try {
                                    consumer.close();
                                } finally {
                                    transport.close();
                                }
                            });
        }
    }

    private final AtomicReference<Clients> connecting = new AtomicReference<>();
    private WorkerListener listener;
    private WorkerMatchRegistry registry;
    private final WorkerSlotDirectory directory = new WorkerSlotDirectory();
    private PlatformScheduler scheduler;
    private WorkerChampionshipPlaceholder placeholder;

    private WorkerVisibilityManager visibility;
    private SpectatorProtocolGateway playerPackets;
    private VulcanBotExemptionBridge vulcanBotExemption;

    public ServerTickClock gameTime() {
        return gameTime;
    }

    @Override
    public void onEnable() {
        try {
            WorkerConfig.importLegacy(getDataFolder().toPath());
            saveDefaultConfig();
            WorkerConfig.migrateIfNeeded(
                    getDataFolder().toPath().resolve("config.yml"),
                    getServer().getWorldContainer().toPath());
            WorkerStorageMigration.migrate(getDataFolder().toPath());
            reloadConfig();
            workerConfig = WorkerConfig.load(getConfig());
        } catch (IOException | RuntimeException invalid) {
            getLogger().log(Level.SEVERE, "Invalid World worker configuration", invalid);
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
                            "World worker is disabled in config.yml; Redis and match runtime were"
                                    + " not started");
            return;
        }

        if (workerConfig.testEnabled())
            ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel.register(
                    this);
        ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel.registerBotState(
                this);
        vulcanBotExemption =
                new VulcanBotExemptionBridge(
                        this,
                        player -> {
                            var current = registry;
                            if (current == null) return false;
                            var session = current.session(player.getUniqueId());
                            return session != null
                                    && session.audience()
                                            .isAuthorizedBot(
                                                    player.getUniqueId(),
                                                    System.currentTimeMillis());
                        });
        vulcanBotExemption.register();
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
            playerPackets.startViews(
                    id -> {
                        var current = registry;
                        var match = current == null ? null : current.session(id);
                        if (match == null)
                            return new SpectatorProtocolGateway.Identity(SpectatorRole.NONE, null);
                        return new SpectatorProtocolGateway.Identity(
                                match.seats().displayRole(match.participant(id)),
                                match.spectators().style());
                    });
            managed = new ManagedWorldService(this, new FoliaWorldLifecycleBridge(this));
            router = new PluginMessagePlayerRouter(this, workerConfig.proxyChannel());
            connectSlots(0, new RedisFailureLog(getLogger(), "Worker Redis connect"));
        } catch (RuntimeException error) {
            initializationFailed(error);
        }
    }

    private void initializationFailed(Throwable error) {
        getLogger().log(Level.SEVERE, "World worker initialization failed", error);
        getServer().getPluginManager().disablePlugin(this);
    }

    private static final int START_RETRIES = 4;

    private void connectSlots(int attempt, RedisFailureLog log) {
        if (!isEnabled()) return;
        try {
            if (slots.size() < GameType.values().length) {
                var config = workerConfig.forGame(GameType.values()[slots.size()]);
                connect(config, attempt, log);
                return;
            }
            log.recovered();
            registry = directory.dispatcher();
            visibility = new WorkerVisibilityManager(this, registry, playerPackets);
            var controls = new WorkerPlayCommand(registry);
            if (getCommand("cc") != null)
                getCommand("cc")
                        .setExecutor(
                                (sender, command, label, args) -> {
                                    if (args.length == 2
                                            && args[0].equalsIgnoreCase("world")
                                            && args[1].equalsIgnoreCase("reload")
                                            && sender.hasPermission("cc.admin")) {
                                        scheduler.runGlobal(() -> reloadBorders(sender));
                                        return true;
                                    }
                                    return controls.onCommand(sender, command, label, args);
                                });
            registerPlaceholderApi();
            var manager = getServer().getPluginManager();
            listener = new WorkerListener(this, registry);
            manager.registerEvents(listener, this);
            new MultiWorldPortalRouter(this, true, managed::portalWorlds, managed::departing);
            for (var slot : slots) start(slot);
            for (var player : getServer().getOnlinePlayers()) {
                scheduler.runEntity(player, () -> listener.refreshChat(player));
                registry.onJoin(player);
            }
            scheduler.runGlobalTimer(this::scanOnlinePlayers, 20, 20);
            var fallback =
                    new WorkerWorldResetCoordinator(
                            this,
                            managed,
                            () -> slots.stream().allMatch(slot -> slot.registry().idle()));
            scheduler.runGlobalTimer(fallback::poll, 200, 100);
        } catch (RuntimeException error) {
            initializationFailed(error);
        }
    }

    private void connect(WorkerConfig config, int attempt, RedisFailureLog log) {
        // The completion can time out before DNS or Lettuce returns. The opener then owns
        // disposal of its late result, including both consumer connections.
        var opened = new CompletableFuture<Clients>();
        opened.orTimeout(20, TimeUnit.SECONDS)
                .whenComplete(
                        (clients, error) -> {
                            if (clients != null) connecting.set(clients);
                            if (!isEnabled()) {
                                discardConnection();
                                return;
                            }
                            try {
                                scheduler.runGlobal(
                                        () -> {
                                            if (!isEnabled()) {
                                                discardConnection();
                                                return;
                                            }
                                            if (error != null) {
                                                if (attempt < START_RETRIES
                                                        && (error
                                                                        instanceof
                                                                        java.util.concurrent
                                                                                .TimeoutException
                                                                || RedisFailureLog.transientFailure(
                                                                        error))) {
                                                    log.accept(error);
                                                    scheduler.runGlobalLater(
                                                            () -> connectSlots(attempt + 1, log),
                                                            20L << attempt);
                                                } else initializationFailed(error);
                                                return;
                                            }
                                            if (!connecting.compareAndSet(clients, null)) return;
                                            try {
                                                slots.add(slot(config, clients));
                                                connectSlots(0, log);
                                            } catch (IOException | RuntimeException failure) {
                                                clients.discard();
                                                initializationFailed(failure);
                                            }
                                        });
                            } catch (RuntimeException rejected) {
                                discardConnection();
                                if (isEnabled()) log.accept(rejected);
                            }
                        });
        Thread.ofVirtual()
                .name("worker-redis-connect")
                .start(
                        () -> {
                            try {
                                var clients = openClients(config);
                                if (!opened.complete(clients)) clients.discard();
                            } catch (RuntimeException failure) {
                                opened.completeExceptionally(failure);
                            }
                        });
    }

    private void discardConnection() {
        var clients = connecting.getAndSet(null);
        if (clients != null) clients.discard();
    }

    private void reloadBorders(org.bukkit.command.CommandSender sender) {
        String status;
        try {
            var yaml = new org.bukkit.configuration.file.YamlConfiguration();
            yaml.load(getDataFolder().toPath().resolve("config.yml").toFile());
            var borders =
                    slots.stream()
                            .map(
                                    s ->
                                            WorkerConfig.borders(
                                                    yaml, GameType.fromSlot(s.config().slotId())))
                            .toList();
            for (int i = 0; i < slots.size(); i++)
                slots.get(i).controller().configure(borders.get(i));
            status = "Standby settings loaded. Match manifests determine live borders.";
        } catch (Exception error) {
            getLogger().log(Level.WARNING, "World settings rejected", error);
            status = "Invalid world settings. Previous settings retained.";
        }
        String feedback = status;
        if (sender instanceof Player player)
            scheduler.runEntity(player, () -> player.sendMessage(feedback));
        else sender.sendMessage(feedback);
    }

    private Clients openClients(WorkerConfig config) {
        var transport = new RedisMatchTransport(config.redis());
        var target = new AtomicReference<WorkerMatchRegistry>();
        RedisMatchConsumer consumer = null;
        try {
            consumer =
                    new RedisMatchConsumer(
                            config.redis(),
                            config.consumer(),
                            config.redis().commandStream(),
                            new WorkerPresentations(
                                    transport::fetchPresentation,
                                    delivery -> target.get().handle(delivery)),
                            new RedisFailureLog(getLogger(), "Redis commands " + config.slotId()));
            return new Clients(transport, consumer, target);
        } catch (RuntimeException failure) {
            transport.close();
            throw failure;
        }
    }

    private Slot slot(WorkerConfig config, Clients clients) throws IOException {
        var controller = new WorkerWorldController(this, config);
        var transport = clients.transport();
        var data = WorkerStorageMigration.directory(getDataFolder().toPath(), config.slotId());
        var journal = new WorkerMatchJournal(data.resolve("matches"), config.slotId());
        var outbox =
                new DurableEventOutbox(
                        transport, data.resolve("outbox"), this::stagingFailed, journal);
        outbox.initialize();
        var local =
                new WorkerMatchRegistry(
                        directory,
                        this,
                        movementAuthority,
                        config,
                        outbox,
                        router,
                        transport::lobbyReady,
                        controller,
                        journal);
        clients.target().set(local);
        return new Slot(config, controller, local, outbox, clients.consumer());
    }

    private CompletionStage<Void> startConsumer(Slot slot, int attempt, RedisFailureLog log) {
        if (!isEnabled())
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException());
        return slot.consumer()
                .start()
                .thenRun(log::recovered)
                .exceptionallyCompose(
                        error -> {
                            if (!isEnabled()
                                    || attempt >= START_RETRIES
                                    || !RedisFailureLog.transientFailure(error))
                                return CompletableFuture.failedFuture(error);
                            log.accept(error);
                            return CompletableFuture.runAsync(
                                            () -> {},
                                            CompletableFuture.delayedExecutor(
                                                    1L << attempt, TimeUnit.SECONDS))
                                    .thenCompose(v -> startConsumer(slot, attempt + 1, log));
                        });
    }

    private void start(Slot slot) {
        var game = GameType.fromSlot(slot.config().slotId());
        slot.controller()
                .initialize(managed, WorkerConfig.borders(getConfig(), game))
                .thenCompose(v -> slot.outbox().replay())
                .thenCompose(v -> slot.registry().recover())
                .thenCompose(
                        ready -> {
                            if (!ready || !isEnabled())
                                throw new IllegalStateException("Slot recovery incomplete");
                            return startConsumer(
                                    slot,
                                    0,
                                    new RedisFailureLog(getLogger(), "Redis startup " + game));
                        })
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null)
                                getLogger().log(Level.SEVERE, "Slot unavailable: " + game, failure);
                            else getLogger().info("World slot ready: " + game);
                        });
    }

    private void stagingFailed(ink.ziip.championshipscore.protocol.MatchEvent event) {
        if (!isEnabled()) return;
        scheduler.runGlobal(
                () -> {
                    if (!isEnabled() || registry == null) return;
                    var session = registry.byMatch(event.matchId());
                    if (session != null
                            && session.matchId().equals(event.matchId())
                            && session.epoch() == event.epoch())
                        session.round().abort("event-staging-failed");
                });
    }

    @Override
    public SpectatorProtocolGateway playerPackets() {
        return playerPackets;
    }

    public void reconcilePlayerVisibility() {
        if (visibility != null) visibility.reconcile();
    }

    private void scanOnlinePlayers() {
        if (registry == null) return;
        List<Player> players = List.copyOf(getServer().getOnlinePlayers());
        for (Player player : players) {
            scheduler.runEntity(player, () -> listener.refreshChat(player));
            registry.requestObserve(player);
        }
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
        if (slots == null) return;
        discardConnection();
        // Do not synchronously abort live matches here: Folia disables plugins off
        // the global/region threads and abort mutates worlds and players. The Core
        // heartbeat fence treats this worker as unavailable; accepted events have
        // already been persisted by the durable outbox.
        for (var slot : slots) {
            slot.consumer().close();
            slot.registry().cancelPendingRespawns();
            slot.registry().close();
        }
        var previous = registry;
        if (previous != null) {
            var manager = getServer().getPluginManager();
            var packetPlugin = manager.getPlugin("packetevents");
            if (packetPlugin != null && packetPlugin.isEnabled()) {
                PlatformScheduler cleanup = new PlatformScheduler(packetPlugin);
                if (visibility != null) visibility.close(cleanup);
                for (var slot : slots) {
                    var active = slot.registry().activeSession();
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
                                                    && slot.registry().ownsState(active, role);
                                        });
                    }
                }
            }
        }
        if (vulcanBotExemption != null) {
            vulcanBotExemption.close();
            vulcanBotExemption = null;
        }
        if (movementAuthority != null) movementAuthority.close();
        if (playerPackets != null) playerPackets.close();
        playerPackets = null;
        if (placeholder != null) placeholder.unregister();
        placeholder = null;
        if (managed != null) managed.close();
        if (router != null) router.close();
        if (scheduler != null) scheduler.cancelGlobalAndAsyncTasks();
        for (var slot : slots) slot.outbox().closeGracefully(Duration.ofSeconds(5));
    }
}
