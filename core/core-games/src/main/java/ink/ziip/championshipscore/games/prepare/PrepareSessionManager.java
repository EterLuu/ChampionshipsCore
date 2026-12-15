package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.*;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.core.world.template.*;
import ink.ziip.championshipscore.games.prepare.gui.AnvilInputGui;
import ink.ziip.championshipscore.games.prepare.gui.AreaListGui;
import ink.ziip.championshipscore.games.prepare.gui.ListStepGui;
import ink.ziip.championshipscore.games.prepare.gui.StepMenuGui;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.MapPreparation;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns the prepare subsystem: the per-game {@link PrepareFlowDefinition}s, the live {@link
 * PrepareSession}s, and the inventory-snapshot machinery that keeps a player's real inventory safe
 * while they're in prepare mode (in-memory for fast restore on normal exit, plus a disk file so a
 * crash mid-prepare still restores on next join).
 */
public class PrepareSessionManager extends BaseManager
        implements MapPreparation<RuntimePlugin, SetupTarget> {
    private final Map<GameTypeEnum, PrepareFlowDefinition> flows = new ConcurrentHashMap<>();

    /** One editor per game/map. The value is the owning player's UUID. */
    private final Map<String, UUID> mapLocks = new ConcurrentHashMap<>();

    private final Map<UUID, ArenaLease> leases = new java.util.HashMap<>();

    void releaseLease(UUID id) {
        var lease = leases.remove(id);
        if (lease != null) lease.close();
    }

    private final Set<TemplateEditorTarget> retiring = ConcurrentHashMap.newKeySet();
    private final PrepareWrites writes = new PrepareWrites();
    private final Map<UUID, Snapshot> snapshots = new ConcurrentHashMap<>();
    private final Path sessionsDir;
    private PrepareListener listener;

    public PrepareSessionManager(RuntimePlugin plugin) {
        super(plugin);
        this.sessionsDir = plugin.paths().prepareSessionsDir();
    }

    public RuntimePlugin getPlugin() {
        return plugin;
    }

    public @Nullable PrepareFlowDefinition flow(GameTypeEnum gameType) {
        return flows.get(gameType);
    }

    /** Whether this game has a complete map preparation workflow exposed by the command layer. */
    public boolean supports(@NotNull GameTypeEnum gameType) {
        return flows.containsKey(gameType);
    }

    public @Nullable PrepareSession getSession(Player player) {
        return sessionOf(player.getUniqueId());
    }

    public boolean isEditing(UUID id) {
        return plugin.getGameManager().presence().presenceOf(id).editor() != null;
    }

    private boolean mayEnter(Player player) {
        UUID id = player.getUniqueId();
        var games = plugin.getGameManager();
        var actor = games.presence().presenceOf(id);
        if ((actor.role() == ActorPresence.Role.LOBBY_IDLE
                        || actor.editor() instanceof PrepareSession)
                && !games.reservedOutsideMatch(id)) return true;
        CoreMessages.sendAdminError(
                player, MessageConfig.codeText("prepare-session-manager.player-busy"));
        return false;
    }

    public boolean currentConnection(Player player, EditorSession<SetupTarget> session) {
        return session != null
                && player.isOnline()
                && Bukkit.getPlayer(player.getUniqueId()) == player
                && getSession(player) == session
                && !plugin.getGameManager().hasGameAssignment(player.getUniqueId());
    }

    @Override
    public boolean usesWorld(String name) {
        return mapLocks.values().stream()
                .map(this::sessionOf)
                .filter(java.util.Objects::nonNull)
                .anyMatch(session -> name.equals(session.getTarget().worldName()));
    }

    public boolean hasActiveSessions() {
        return !mapLocks.isEmpty() || writes.active();
    }

    boolean blocksFluid(org.bukkit.Location from, org.bukkit.Location to) {
        return mapLocks.values().stream()
                .map(this::sessionOf)
                .filter(java.util.Objects::nonNull)
                .anyMatch(session -> session.getFlow().blocksFluid(session, from, to));
    }

    @Override
    public void load() {
        flows.put(
                GameTypeEnum.Bingo,
                new ink.ziip.championshipscore.games.prepare.bingo.BingoPrepareFlow());
        flows.put(
                GameTypeEnum.ParkourTag,
                new ink.ziip.championshipscore.games.prepare.parkourtag.ParkourTagPrepareFlow());
        flows.put(
                GameTypeEnum.BattleBox,
                new ink.ziip.championshipscore.games.prepare.battlebox.BattleBoxPrepareFlow());
        flows.put(
                GameTypeEnum.TNTRun,
                new ink.ziip.championshipscore.games.prepare.tntrun.TNTRunPrepareFlow());
        flows.put(
                GameTypeEnum.BuildMart,
                new ink.ziip.championshipscore.games.prepare.buildmart.BuildMartPrepareFlow());
        flows.put(GameTypeEnum.CraftingFeast, new CraftingFeastPrepareFlow());
        flows.put(GameTypeEnum.IAmNotARobot, new RobotPrepareFlow());
        flows.put(GameTypeEnum.SkyWars, new SkyIslandPrepareFlow());
        flows.put(GameTypeEnum.SkyBlockle, new SkyIslandPrepareFlow());
        flows.put(GameTypeEnum.TGTTOS, new TGTTOSPrepareFlow());
        flows.put(GameTypeEnum.DragonEggCarnival, new DragonEggCarnivalPrepareFlow());
        flows.put(GameTypeEnum.LaserShowdown, new LaserShowdownPrepareFlow());
        flows.put(GameTypeEnum.ParkourWarrior, new ParkourWarriorPrepareFlow());
        flows.put(GameTypeEnum.HotyCodyDusky, new HotyCodyDuskyPrepareFlow());
        flows.put(GameTypeEnum.Dodgebolt, new DodgeboltPrepareFlow());
        flows.put(GameTypeEnum.SulfurSoccer, new SulfurSoccerPrepareFlow());
        flows.put(GameTypeEnum.AceRace, new AceRacePrepareFlow());
        flows.put(GameTypeEnum.RiptideRush, new RiptideRushPrepareFlow());
        flows.put(GameTypeEnum.FrostbiteConquest, new ConquestPrepareFlow());
        flows.put(GameTypeEnum.FrostbiteFrenzy, new FrostbitePrepareFlow());
        flows.put(GameTypeEnum.LaserBox, new LaserBoxPrepareFlow());
        listener = new PrepareListener(plugin, this);
        listener.register();
    }

    @Override
    public void unload() {
        new ArrayList<>(leases.keySet()).forEach(this::releaseLease);
        for (UUID id : new ArrayList<>(mapLocks.values())) {
            var session = sessionOf(id);
            if (session == null) continue;
            try {
                finishSession(Bukkit.getPlayer(id), session, true, true);
            } catch (RuntimeException error) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "Cannot stop editor", error);
            }
        }
        // A quit may have scheduled teardown for a tick that will never run on disable.
        new ArrayList<>(retiring).forEach(this::closeSandbox);
        flows.values().forEach(PrepareFlowDefinition::onUnload);
        writes.cancelAll();

        mapLocks.clear();
        snapshots.clear();
        AnvilInputGui.closeAll(this);
        if (listener != null) listener.unRegister();
    }

    // ── entry points ──────────────────────────────────────────────────────────────────────────

    public void openAreaListGui(@NotNull Player player, @NotNull GameTypeEnum gameType) {
        AreaListGui.open(this, player, gameType);
    }

    /** Old list holders retain map names; close them after an administrative map rename. */
    public void closeAreaListMenus() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Object holder = player.getOpenInventory().getTopInventory().getHolder();
            if (holder instanceof AreaListGui.Holder) player.closeInventory();
        }
    }

    @Override
    public void saveEditor(Player player, boolean publish) {
        var session = getSession(player);
        if (!player.hasPermission("cc.admin")
                || session == null
                || !(session.getTarget() instanceof TemplateEditorTarget)) {
            CoreMessages.sendAdminError(
                    player, MessageConfig.codeText("template-editor.no-session"));
            return;
        }
        handleActionClick(player, session, publish ? "publish" : "save-draft");
    }

    private ArenaSlotManager<?, ?> requireManager(MapTemplateId id) throws IOException {
        var games = plugin.getGameManager();
        if (!games.isGameManagerLoaded(id.game()) && !games.loadGameForEditing(id.game()))
            throw new IOException("Unavailable manager");
        var manager = games.getAreaManager(id.game());
        if (manager == null
                || manager.renamingMap(id.map())
                || mapLocks.containsKey(lockKey(id.game(), id.map())))
            throw new IOException("Map is in use");
        return manager;
    }

    private void failed(CommandSender sender, Exception e) {
        plugin.getLogger().log(java.util.logging.Level.WARNING, "Template operation failed", e);
        CoreMessages.sendAdminError(sender, MessageConfig.codeText("template-editor.failure"));
    }

    @Override
    public void discardDraft(CommandSender sender, GameTypeEnum game, String map) {
        try {
            var id = new MapTemplateId(game, map);
            UUID owner = mapLocks.get(lockKey(game, map));
            if (owner != null) {
                var session = sessionOf(owner);
                if (!(sender instanceof Player player)
                        || session == null
                        || !currentConnection(player, session)
                        || !(session.getTarget() instanceof TemplateEditorTarget)
                        || !session.getAreaName().equals(map))
                    throw new IOException("Another editor owns the map");
                finishSession(player, session, false, false);
            }
            var manager = requireManager(id);
            var store = plugin.getWorldManager().templates();
            if (!store.hasPublishedRevision(id) && manager.getMapConfig(map) != null) {
                if (!manager.deleteArea(map))
                    throw new IOException("Cannot discard the only map definition");
            } else if (!store.discardDraft(id) && owner == null)
                throw new IOException("Missing draft");
            CoreMessages.sendAdminSuccess(
                    sender, MessageConfig.codeText("template-editor.discarded"));
        } catch (IOException | RuntimeException e) {
            failed(sender, e);
        }
    }

    @Override
    public void rollback(CommandSender sender, GameTypeEnum game, String map) {
        try {
            var id = new MapTemplateId(game, map);
            var live = requireManager(id).getMapConfig(map);
            var store = plugin.getWorldManager().templates();
            if (live == null
                    || store.readManifest(id).map(MapTemplateManifest::previousRevision).orElse(0)
                            <= 0) {
                CoreMessages.sendAdminError(
                        sender, MessageConfig.codeText("template-editor.no-previous"));
                return;
            }
            var restored =
                    store.rollbackRevision(
                                    id,
                                    revision ->
                                            TemplateEditorTarget.apply(plugin, id, live, revision))
                            .orElseThrow();
            CoreMessages.sendAdminSuccess(
                    sender,
                    MessageConfig.codeText("template-editor.restored", restored.currentRevision()));
        } catch (IOException | RuntimeException e) {
            failed(sender, e);
        }
    }

    @Override
    public void importWorld(CommandSender sender, GameTypeEnum game, String map, String folder) {
        try {
            var id = new MapTemplateId(game, map);
            var worlds = plugin.getWorldManager();
            if (!WorldManager.isValidWorldName(folder)
                    || WorldManager.isBingoWorldName(folder)
                    || EphemeralWorldClone.reserved(folder)
                    || java.util.Set.of("overworld", "the_nether", "the_end")
                            .contains(folder.toLowerCase(java.util.Locale.ROOT)))
                throw new IOException("Invalid import folder");
            Path source = worlds.getDimensionsContainer().toPath().resolve(folder);
            if (!Files.isDirectory(source, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Missing dimension");
            TemplateGeometry.regions(source);
            var manager = requireManager(id);
            for (var world : plugin.getServer().getWorlds()) {
                if (world.getName().equalsIgnoreCase(folder)
                        || Files.isSameFile(world.getWorldFolder().toPath(), source))
                    throw new IOException("Loaded dimension");
            }
            if (worlds.virtualization().leased(folder)
                    || worlds.virtualization().mounting(folder)
                    || plugin.getGameManager().worldInUse(folder)
                    || usesWorld(folder)) throw new IOException("Active dimension");
            var store = worlds.templates();
            boolean created = manager.getMapConfig(map) == null;
            if (created && (map.length() > 32 || store.exists(id) || !manager.addArea(map, "")))
                throw new IOException("Cannot register map");
            try {
                Path stage =
                        Files.createTempDirectory(
                                Files.createDirectories(plugin.paths().stateDir()), ".import-");
                try {
                    int base =
                            store.readManifest(id)
                                    .map(MapTemplateManifest::currentRevision)
                                    .orElse(0);
                    boolean draft = Files.isRegularFile(store.draftConfigFile(id));
                    Path document = draft ? store.draftConfigFile(id) : store.activeConfigFile(id);
                    Path assets = draft ? store.draftAssetsDir(id) : store.activeAssetsDir(id);
                    var yaml = TemplateEditorTarget.read(document);
                    yaml.set("prepare.published", false);
                    yaml.set("prepare.dirty", true);
                    TemplateConfigNormalizer.normalizeMapYaml(game, yaml, base);
                    Path file = stage.resolve("map.yml");
                    yaml.save(file.toFile());
                    if (game == GameTypeEnum.BuildMart
                            && Files.isRegularFile(assets.resolve("material-manifest.yml"))) {
                        Path copy = stage.resolve("assets");
                        TemplateAssets.copyAssets(assets, copy);
                        TemplateEditorTarget.normalizeMaterialManifest(
                                id, copy, manager.getMapConfig(map).getAreaName());
                        assets = copy;
                    }
                    store.saveDraft(
                            id, source, file, Files.isDirectory(assets) ? assets : null, base);
                } finally {
                    EphemeralWorldClone.deleteTree(stage);
                }
            } catch (IOException | RuntimeException e) {
                if (created) manager.deleteArea(map);
                throw e;
            }
            CoreMessages.sendAdminSuccess(
                    sender,
                    MessageConfig.codeText("template-editor.imported", game.commandName(), map));
        } catch (IOException | RuntimeException e) {
            failed(sender, e);
        }
    }

    public void createAndEnter(
            @NotNull Player player, @NotNull GameTypeEnum gameType, @NotNull String name) {
        if (!mayEnter(player)) return;
        ArenaSlotManager<?, ?> mgr = plugin.getGameManager().getAreaManager(gameType);
        if (mgr == null) {
            CoreMessages.sendAdminError(
                    player, MapEditorMessages.MAP_EDITOR_SESSION_GAME_UNAVAILABLE);
            return;
        }
        if (TemplateConsumptionMode.isTemplateManaged(gameType)) {
            try {
                var template = new MapTemplateId(gameType, name);
                if (plugin.getWorldManager() != null
                        && plugin.getWorldManager().templates() != null
                        && plugin.getWorldManager().templates().exists(template))
                    throw new IOException("Existing template");
            } catch (IOException | IllegalArgumentException e) {
                failed(player, e);
                return;
            }
        }
        if (!mgr.addArea(name, "")) {
            CoreMessages.sendAdminError(
                    player, MapEditorMessages.MAP_EDITOR_SESSION_CREATE_CONFLICT);
            return;
        }
        enterSession(player, gameType, name);
    }

    public boolean deleteArea(
            @NotNull Player player, @NotNull GameTypeEnum gameType, @NotNull String name) {
        ArenaSlotManager<?, ?> mgr = plugin.getGameManager().getAreaManager(gameType);
        if (mgr == null
                || mapLocks.containsKey(lockKey(gameType, name))
                || writes.busy(mgr.getMapConfig(name))) {
            CoreMessages.sendAdminError(
                    player, MapEditorMessages.MAP_EDITOR_SESSION_DELETE_UNAVAILABLE);
            return false;
        }
        if (!mgr.deleteArea(name)) {
            CoreMessages.sendAdminError(player, MapEditorMessages.MAP_EDITOR_SESSION_DELETE_FAILED);
            return false;
        }
        CoreMessages.sendAdminSuccess(
                player, MapEditorMessages.MAP_EDITOR_SESSION_DELETED.replace("%map%", name));
        return true;
    }

    public void enterSession(
            @NotNull Player player, @NotNull GameTypeEnum gameType, @NotNull String areaName) {
        if (!mayEnter(player)) return;
        PrepareFlowDefinition flow = flows.get(gameType);
        if (flow == null) {
            CoreMessages.sendAdminError(
                    player, MapEditorMessages.MAP_EDITOR_SESSION_UNSUPPORTED_GAME);
            return;
        }
        ArenaSlotManager<?, ?> mgr = plugin.getGameManager().getAreaManager(gameType);
        var target = mgr == null ? null : mgr.getSetupTarget(gameType, areaName);
        if (target == null) {
            CoreMessages.sendAdminError(
                    player,
                    MapEditorMessages.MAP_EDITOR_SESSION_MAP_MISSING.replace("%map%", areaName));
            return;
        }
        if (isEditing(player.getUniqueId())) {
            exitSession(player);
            if (isEditing(player.getUniqueId()) || !mayEnter(player)) return;
        }
        releaseLease(player.getUniqueId());
        if (TemplateConsumptionMode.isTemplateManaged(gameType)
                && plugin.getWorldManager() != null) {
            try {
                var store = plugin.getWorldManager().templates();
                var template = new MapTemplateId(gameType, areaName);
                if (store != null
                        && (store.hasDraft(template)
                                || store.hasPublishedRevision(template)
                                || target.worldName().isBlank())) {
                    if (mapLocks.containsKey(lockKey(gameType, areaName))
                            || !player.hasPermission("cc.admin")
                            || writes.busy(target.config()))
                        throw new IOException("Map editor is busy");
                    boolean resumed = store.hasDraft(template);
                    var sandbox =
                            TemplateEditorTarget.open(plugin, template, mgr.getMapConfig(areaName));
                    try {
                        openSession(player, gameType, areaName, sandbox, flow);
                        if (resumed && getSession(player) != null)
                            CoreMessages.sendAdminInfo(
                                    player, MessageConfig.codeText("template-editor.resumed"));
                    } catch (RuntimeException e) {
                        if (getSession(player) != null)
                            finishSession(player, getSession(player), false, false);
                        throw e;
                    } finally {
                        if (getSession(player) == null) sandbox.close();
                    }
                    return;
                }
                if (EphemeralWorldClone.reserved(target.worldName())
                        || store != null && store.readManifest(template).isPresent())
                    throw new IOException("Invalid legacy source");
            } catch (IOException | RuntimeException e) {
                failed(player, e);
                return;
            }
        }
        if (!target.canSaveMap() || writes.busy(target.config())) {
            CoreMessages.sendAdminError(
                    player, MessageConfig.codeText("prepare-session-manager.map-busy"));
            return;
        }
        UUID id = player.getUniqueId();
        var area = mgr.getArea(areaName);
        var lease =
                target.config().isWorldBindingPending() || area == null
                        ? ArenaLease.empty()
                        : area.acquireArenaWorlds();
        leases.put(id, lease);
        lease.ready()
                .whenComplete(
                        (ignored, failure) -> {
                            if (leases.get(id) != lease) return;
                            try {
                                if (!plugin.isEnabled()
                                        || !player.isOnline()
                                        || Bukkit.getPlayer(id) != player
                                        || !player.hasPermission("cc.admin")
                                        || !mayEnter(player)) return;
                                if (failure != null
                                        || mgr != plugin.getGameManager().getAreaManager(gameType)
                                        || mgr.getArea(areaName) != area
                                        || !target.canSaveMap()
                                        || writes.busy(target.config())) {
                                    CoreMessages.sendAdminError(
                                            player,
                                            MessageConfig.codeText(
                                                    "prepare-session-manager.map-busy"));
                                    return;
                                }
                                if (area != null && !target.config().isWorldBindingPending())
                                    area.onWorldDemand();
                                openSession(player, gameType, areaName, target, flow);
                            } catch (RuntimeException error) {
                                if (sessionOf(id) != null) exitSession(player);
                                plugin.getLogger()
                                        .log(
                                                java.util.logging.Level.SEVERE,
                                                "Cannot open prepare session",
                                                error);
                            } finally {
                                if (leases.get(id) == lease && sessionOf(id) == null)
                                    releaseLease(id);
                            }
                        });
    }

    private void openSession(
            Player player,
            GameTypeEnum gameType,
            String areaName,
            SetupTarget target,
            PrepareFlowDefinition flow) {
        String lockKey = lockKey(gameType, areaName);
        UUID owner = mapLocks.putIfAbsent(lockKey, player.getUniqueId());
        if (owner != null && !owner.equals(player.getUniqueId())) {
            Player editor = Bukkit.getPlayer(owner);
            CoreMessages.sendAdminError(
                    player,
                    MapEditorMessages.MAP_EDITOR_SESSION_LOCKED_BY_EDITOR.replace(
                            "%editor%", editor == null ? String.valueOf(owner) : editor.getName()));
            return;
        }

        PrepareSession session;
        try {
            session = new PrepareSession(plugin, gameType, areaName, target, flow);
            saveSnapshot(player);
            if (!plugin.getGameManager().presence().enterEditor(player.getUniqueId(), session)) {
                mapLocks.remove(lockKey, player.getUniqueId());
                snapshots.remove(player.getUniqueId());
                deleteSnapshotFile(player.getUniqueId());
                return;
            }

        } catch (RuntimeException failure) {
            mapLocks.remove(lockKey, player.getUniqueId());
            throw failure;
        }
        PrepareModeInventory.apply(player, session);
        player.setGameMode(org.bukkit.GameMode.CREATIVE);
        player.setAllowFlight(true);
        player.setFlying(true);
        if (!teleportToEditorLocation(player, session) && target instanceof TemplateEditorTarget)
            throw new IllegalStateException("Cannot enter edit world");
        CoreMessages.sendAdminSuccess(
                player,
                MapEditorMessages.MAP_EDITOR_SESSION_ENTERED
                        .replace("%game%", gameType.name())
                        .replace("%map%", areaName));
        CoreMessages.sendAdminInfo(player, MapEditorMessages.MAP_EDITOR_SESSION_USAGE_HINT);
        refreshSidebar(player);
    }

    public void exitSession(@NotNull Player player) {

        UUID id = player.getUniqueId();
        PrepareSession session = sessionOf(id);
        if (session == null) {
            releaseLease(id);
            return;
        }
        finishSession(player, session, true, false);
    }

    void disconnect(Player player) {
        var session = getSession(player);
        if (session != null) finishSession(player, session, true, true);
        else releaseLease(player.getUniqueId());
    }

    void retireSandbox(TemplateEditorTarget sandbox, boolean defer) {
        retiring.add(sandbox);
        if (defer) {
            try {
                plugin.getServer().getScheduler().runTask(plugin, () -> closeSandbox(sandbox));
                return;
            } catch (RuntimeException failure) {
                plugin.getLogger()
                        .log(
                                java.util.logging.Level.WARNING,
                                "Cannot defer sandbox cleanup",
                                failure);
            }
        }
        closeSandbox(sandbox);
    }

    private void closeSandbox(TemplateEditorTarget sandbox) {
        if (!retiring.remove(sandbox)) return;
        try {
            sandbox.close();
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger()
                    .log(java.util.logging.Level.SEVERE, "Cannot retire sandbox", failure);
        }
    }

    private void finishSession(
            Player player, PrepareSession session, boolean saveDraft, boolean forced) {
        var key = lockKey(session.getGameType(), session.getAreaName());
        var id = mapLocks.get(key);
        if (id == null || sessionOf(id) != session) return;
        TemplateEditorTarget sandbox =
                session.getTarget() instanceof TemplateEditorTarget target ? target : null;
        if (sandbox != null) writes.cancel(sandbox.config());
        boolean release = true;
        try {
            if (player != null) session.getFlow().beforeExit(player);
            session.getFlow().onSessionExit(session);
            if (sandbox != null && saveDraft) {
                try {
                    sandbox.persist(false);
                } catch (IOException | RuntimeException failure) {
                    if (!forced) {
                        release = false;
                        failed(player, failure);
                        return;
                    }
                    plugin.getLogger()
                            .log(
                                    java.util.logging.Level.SEVERE,
                                    "Cannot save draft " + key,
                                    failure);
                }
            }
            if (player != null) {
                AnvilInputGui.close(this, player);
                if (!plugin.getGameManager().hasGameAssignment(id)) {
                    restoreSnapshot(player);
                    deleteSnapshotFile(id);
                }
            }
        } finally {
            if (release) {
                plugin.getGameManager().presence().exitEditor(id, session);
                mapLocks.remove(key, id);
                snapshots.remove(id);
                releaseLease(id);
                if (sandbox != null) retireSandbox(sandbox, forced && plugin.isEnabled());
            }
        }
        if (player != null && !forced) {
            CoreMessages.sendAdminSuccess(player, MapEditorMessages.MAP_EDITOR_SESSION_EXITED);
            refreshSidebar(player);
        }
    }

    // ── click routing (called by PrepareListener) ────────────────────────────────────────────

    public void handleStepClick(
            @NotNull Player player, @NotNull PrepareSession session, @NotNull String stepKey) {
        if (!currentConnection(player, session) || !player.hasPermission("cc.admin")) return;
        if (session.getFlow().interceptAction(this, player, session, "steps")) return;
        PrepareStep step = session.step(stepKey);
        if (step == null) return;
        if (step.captureType() != StepCaptureType.CONFIRM_WORLD
                && step.captureType() != StepCaptureType.STAMP
                && step.captureType() != StepCaptureType.TOGGLE
                && step.captureType() != StepCaptureType.SELECT
                && !session.getFlow().isInCorrectWorld(player, session.getTarget())) {
            CoreMessages.sendAdminError(
                    player,
                    MapEditorMessages.MAP_EDITOR_SESSION_GO_TO_WORLD.replace(
                            "%world%", session.getTarget().worldName()));
            return;
        }
        switch (step.captureType()) {
            case CONFIRM_WORLD, STAND_AND_RUN, TOGGLE, WE_SELECTION, SCHEMATIC -> {
                String msg = step.capture(session, player);
                if (step.captureType() == StepCaptureType.CONFIRM_WORLD
                        && !session.getTarget().config().isWorldBindingPending()) {
                    var area =
                            plugin.getGameManager()
                                    .getAreaManager(session.getGameType())
                                    .getArea(session.getAreaName());
                    if (area != null) {
                        var next = area.acquireArenaWorlds();
                        var old = leases.put(player.getUniqueId(), next);
                        if (old != null) old.close();
                        next.ready()
                                .whenComplete(
                                        (ignored, error) -> {
                                            if (leases.get(player.getUniqueId()) != next
                                                    || !currentConnection(player, session)) return;
                                            if (error != null) exitSession(player);
                                            else area.onWorldDemand();
                                        });
                    }
                }
                if (msg != null) player.sendMessage(msg);
                PrepareModeInventory.refresh(player, session);
            }
            case SELECT -> step.openSelection(this, player, session);
            case STAMP ->
                    AnvilInputGui.openNumber(
                            player,
                            session,
                            count -> {
                                if (!currentConnection(player, session)
                                        || !player.hasPermission("cc.admin")) return;
                                if (!session.getFlow().canEdit(this, player, session)) return;
                                String msg = step.stamp(session, player, count);
                                if (msg != null) player.sendMessage(msg);
                                PrepareModeInventory.refresh(player, session);
                            });
            case LIST -> ListStepGui.open(this, player, session, step);
        }
        refreshSidebar(player);
    }

    public void handleActionClick(
            @NotNull Player player, @NotNull PrepareSession session, @NotNull String action) {
        if (!currentConnection(player, session)) return;
        if (!player.hasPermission("cc.admin") && !"exit".equals(action)) return;
        if (session.getFlow().interceptAction(this, player, session, action)) return;
        switch (action) {
            case "teleport" -> teleportToEditorLocation(player, session);
            case "steps" -> StepMenuGui.open(player, session);
            case "exit" -> exitSession(player);
            case "validate" -> validate(player, session, false);
            case "save-draft" -> save(player, session, PrepareWrites.Kind.DRAFT);
            case "discard-draft" ->
                    discardDraft(player, session.getGameType(), session.getAreaName());
            case "publish" -> save(player, session, PrepareWrites.Kind.PUBLISH);
            default -> {}
        }
    }

    private void save(Player player, PrepareSession session, PrepareWrites.Kind kind) {
        boolean publish = kind == PrepareWrites.Kind.PUBLISH;
        var flow = session.getFlow();
        var target = session.getTarget();
        if (publish) {
            if (!validate(player, session, true)) return;
        } else if (!flow.isInCorrectWorld(player, target)) {
            CoreMessages.sendAdminError(
                    player,
                    MapEditorMessages.MAP_EDITOR_SESSION_GO_TO_WORLD.replace(
                            "%world%", target.worldName()));
            return;
        }
        if (!target.canSaveMap() || writes.busy(target.config())) {
            CoreMessages.sendAdminError(
                    player, MessageConfig.codeText("prepare-session-manager.map-busy"));
            return;
        }
        var request = writes.begin(target.config(), kind);
        if (request == null) {
            CoreMessages.sendAdminError(player, MapEditorMessages.MAP_EDITOR_SESSION_SAVE_FAILED);
            return;
        }
        try {
            CoreMessages.sendAdminInfo(
                    player,
                    publish
                            ? MapEditorMessages.MAP_EDITOR_SESSION_PUBLISH_STARTED
                            : MapEditorMessages.MAP_EDITOR_SESSION_SAVE_STARTED);
            var pending =
                    session.sandbox() && !publish
                            ? java.util.concurrent.CompletableFuture.completedFuture(true)
                            : publish ? flow.publish(session) : flow.saveDraft(session);
            pending.whenComplete(
                    (saved, error) -> {
                        Runnable completion =
                                () ->
                                        completeSave(
                                                player,
                                                session,
                                                request,
                                                error == null && Boolean.TRUE.equals(saved));
                        if (Bukkit.isPrimaryThread()) completion.run();
                        else if (plugin.isEnabled())
                            Bukkit.getScheduler().runTask(plugin, completion);
                    });
        } catch (RuntimeException failure) {
            writes.complete(request, false);
            throw failure;
        }
    }

    private void completeSave(
            Player player, PrepareSession session, PrepareWrites.Request request, boolean saved) {
        var result = writes.complete(request, saved);
        if (!currentConnection(player, session)) return;
        boolean publish = request.kind() == PrepareWrites.Kind.PUBLISH;
        if (result == PrepareWrites.Result.SUPERSEDED) {
            CoreMessages.sendAdminInfo(
                    player, MessageConfig.codeText("prepare-session-manager.edited-during-save"));
        } else if (result == PrepareWrites.Result.FAILED) {
            CoreMessages.sendAdminError(
                    player,
                    publish
                            ? MapEditorMessages.MAP_EDITOR_SESSION_PUBLISH_FAILED
                            : MapEditorMessages.MAP_EDITOR_SESSION_SAVE_FAILED);
        } else if (session.getTarget() instanceof TemplateEditorTarget sandbox) {
            try {
                int revision = sandbox.persist(publish);
                finishSession(player, session, false, false);
                CoreMessages.sendAdminSuccess(
                        player,
                        publish
                                ? MessageConfig.codeText("template-editor.published", revision)
                                : MessageConfig.codeText("template-editor.saved"));
            } catch (IOException | RuntimeException failure) {
                failed(player, failure);
            }
            return;
        } else {
            Location destination = session.getFlow().copyZeroLocation(session.getTarget());
            if (destination != null && destination.getWorld() == null)
                destination.setWorld(Bukkit.getWorld(session.getTarget().worldName()));
            if (destination != null && destination.getWorld() != null) player.teleport(destination);
            if (!currentConnection(player, session)) return;
            if (!publish) {
                player.setGameMode(org.bukkit.GameMode.CREATIVE);
                player.setAllowFlight(true);
                player.setFlying(true);
            }
            CoreMessages.sendAdminSuccess(
                    player,
                    publish
                            ? MapEditorMessages.MAP_EDITOR_SESSION_PUBLISHED.replace(
                                    "%revision%",
                                    String.valueOf(request.config().getPrepareRevision()))
                            : MapEditorMessages.MAP_EDITOR_SESSION_SAVED);
        }
        PrepareModeInventory.refresh(player, session);
        refreshSidebar(player);
    }

    /** Game-start guard: a locked, dirty, or explicitly unpublished map cannot be selected. */
    public boolean canStart(@NotNull GameTypeEnum gameType, @NotNull String mapName) {
        return getStartFailureReason(gameType, mapName) == null;
    }

    /**
     * Test remote Bingo maps are validated by the Worker manifest instead of a Core world. Preserve
     * the existing published-preparation requirement for every production start surface.
     */
    public boolean canStart(GameTypeEnum game, String map, GameRunMode mode) {
        var manager = plugin.getGameManager().getAreaManager(game);
        if ((mode == GameRunMode.TEST || mode == GameRunMode.TEST_EVENT)
                && manager != null
                && manager.remoteExecutionConfigured()) return true;
        return canStart(game, map);
    }

    /** Explains the actual map state instead of describing every rejected map as unpublished. */
    public @Nullable String getStartFailureReason(
            @NotNull GameTypeEnum gameType, @NotNull String mapName) {
        ArenaSlotManager<?, ?> mgr = plugin.getGameManager().getAreaManager(gameType);
        var config = mgr == null ? null : mgr.getMapConfig(mapName);
        if (config == null)
            return MessageConfig.codeText("prepare-session-manager.get-start-failure-reason-1");
        if (!config.isPreparePublished())
            return MessageConfig.codeText("prepare-session-manager.get-start-failure-reason-2");
        if (config.isPrepareDirty())
            return MessageConfig.codeText("prepare-session-manager.get-start-failure-reason-3");
        if (!config.isPrepareReady())
            return MessageConfig.codeText("prepare-session-manager.get-start-failure-reason-4");
        var owner = mapLocks.get(lockKey(gameType, mapName));
        var editor = owner == null ? null : sessionOf(owner);
        if (writes.busy(config)
                || owner != null
                        && (editor == null
                                || !(editor.getTarget() instanceof TemplateEditorTarget)))
            return MessageConfig.codeText("prepare-session-manager.get-start-failure-reason-5");
        return null;
    }

    private boolean validate(Player player, PrepareSession session, boolean forPublish) {
        java.util.List<String> errors = session.getFlow().validate(session);
        if (errors.isEmpty()) {
            CoreMessages.sendAdminSuccess(
                    player,
                    forPublish
                            ? MapEditorMessages.MAP_EDITOR_SESSION_VALIDATION_PASSED_PUBLISH
                            : MapEditorMessages.MAP_EDITOR_SESSION_VALIDATION_PASSED);
            return true;
        }
        CoreMessages.sendAdminError(
                player,
                MapEditorMessages.MAP_EDITOR_SESSION_VALIDATION_FAILED.replace(
                        "%count%", String.valueOf(errors.size())));
        for (String error : errors)
            player.sendMessage(
                    LegacyText.translateColorCodes(
                            MapEditorMessages.MAP_EDITOR_SESSION_VALIDATION_ERROR.replace(
                                    "%error%", error)));
        return false;
    }

    /** Teleports an editor only when the selected map has a loaded, bound physical world. */
    private boolean teleportToEditorLocation(
            @NotNull Player player, @NotNull PrepareSession session) {
        String worldName = session.getFlow().worldName(session.getTarget());
        if (worldName.isBlank()) {
            CoreMessages.sendAdminInfo(
                    player, MapEditorMessages.MAP_EDITOR_SESSION_WORLD_NOT_BOUND);
            return false;
        }
        org.bukkit.World world = Bukkit.getWorld(worldName);
        if (world == null) {
            CoreMessages.sendAdminError(
                    player,
                    MapEditorMessages.MAP_EDITOR_SESSION_WORLD_NOT_LOADED.replace(
                            "%world%", worldName));
            return false;
        }

        Location destination = session.getFlow().copyZeroLocation(session.getTarget());
        if (session.getTarget() instanceof TemplateEditorTarget) {
            if (destination == null) destination = world.getSpawnLocation();
            else destination = destination.clone();
            destination.setWorld(world);
        }
        if (destination != null && destination.getWorld() == null) destination.setWorld(world);
        if (destination == null || destination.getWorld() == null) {
            CoreMessages.sendAdminError(
                    player, MapEditorMessages.MAP_EDITOR_SESSION_LOCATION_MISSING);
            return false;
        }
        if (!player.teleport(destination)) {
            CoreMessages.sendAdminError(
                    player, MapEditorMessages.MAP_EDITOR_SESSION_TELEPORT_FAILED);
            return false;
        }
        player.setGameMode(org.bukkit.GameMode.CREATIVE);
        player.setAllowFlight(true);
        player.setFlying(true);

        CoreMessages.sendAdminSuccess(
                player,
                MapEditorMessages.MAP_EDITOR_SESSION_TELEPORTED.replace(
                        "%location%", session.getFlow().editorLocationName(session.getTarget())));
        return true;
    }

    private static String lockKey(GameTypeEnum gameType, String mapName) {
        return gameType.name() + "\u0000" + mapName.toLowerCase(java.util.Locale.ROOT);
    }

    private void refreshSidebar(@NotNull Player player) {
        if (plugin.getSidebarManager() != null) plugin.getSidebarManager().invalidate(player);
    }

    // ── inventory snapshot (in-memory + disk) ────────────────────────────────────────────────

    private void saveSnapshot(@NotNull Player player) {
        PlayerInventory inv = player.getInventory();
        Snapshot snap =
                new Snapshot(
                        inv.getStorageContents(),
                        inv.getArmorContents(),
                        inv.getItemInOffHand(),
                        player.getItemOnCursor(),
                        player.getGameMode(),
                        player.getAllowFlight(),
                        player.isFlying());
        snapshots.put(player.getUniqueId(), snap);
        saveSnapshotFile(player.getUniqueId(), snap);
    }

    private void restoreSnapshot(@NotNull Player player) {
        Snapshot snap = snapshots.get(player.getUniqueId());
        if (snap == null) snap = loadSnapshotFile(player.getUniqueId());
        if (snap == null) return;
        PlayerInventory inv = player.getInventory();
        if (snap.storage != null) inv.setStorageContents(snap.storage);
        if (snap.armor != null) inv.setArmorContents(snap.armor);
        inv.setItemInOffHand(snap.offhand);
        player.setItemOnCursor(snap.cursor);
        restorePlayerState(player, snap);
    }

    /**
     * Crash recovery: if a snapshot file lingers from a non-clean exit, restore the real inventory.
     */
    public void restorePendingSnapshot(@NotNull Player player) {
        if (plugin.getGameManager().hasGameAssignment(player.getUniqueId())
                || isEditing(player.getUniqueId())) return;
        Snapshot snap = loadSnapshotFile(player.getUniqueId());
        if (snap == null) return;
        PlayerInventory inv = player.getInventory();
        if (snap.storage != null) inv.setStorageContents(snap.storage);
        if (snap.armor != null) inv.setArmorContents(snap.armor);
        inv.setItemInOffHand(snap.offhand);
        player.setItemOnCursor(snap.cursor);
        restorePlayerState(player, snap);
        deleteSnapshotFile(player.getUniqueId());
        snapshots.remove(player.getUniqueId());
        CoreMessages.sendAdminInfo(player, MapEditorMessages.MAP_EDITOR_SESSION_SNAPSHOT_RESTORED);
    }

    private void saveSnapshotFile(@NotNull UUID id, @NotNull Snapshot snap) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("storage", serializeItems(snap.storage));
        y.set("armor", serializeItems(snap.armor));
        y.set("offhand", serializeItem(snap.offhand));
        y.set("cursor", serializeItem(snap.cursor));
        y.set("game-mode", snap.gameMode == null ? null : snap.gameMode.name());
        if (snap.allowFlight != null) y.set("allow-flight", snap.allowFlight);
        if (snap.flying != null) y.set("flying", snap.flying);
        try {
            Files.createDirectories(sessionsDir);
            y.save(sessionsDir.resolve(id + ".yml").toFile());
        } catch (IOException e) {
            plugin.getLogger()
                    .warning(
                            LogText.formatModuleLog(
                                    "Prepare",
                                    MessageConfig.codeText("prepare-session-manager.load-1"),
                                    MessageConfig.codeText(
                                            "prepare-session-manager.save-snapshot-file-1",
                                            e.getMessage())));
        }
    }

    private @Nullable Snapshot loadSnapshotFile(@NotNull UUID id) {
        Path file = sessionsDir.resolve(id + ".yml");
        if (!Files.isRegularFile(file)) return null;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file.toFile());
        ItemStack[] storage = deserializeItems(y.getString("storage"));
        ItemStack[] armor = deserializeItems(y.getString("armor"));
        ItemStack offhand = deserializeItem(y.getString("offhand"));
        ItemStack cursor = deserializeItem(y.getString("cursor"));
        if (storage == null || armor == null) return null;
        org.bukkit.GameMode gameMode = null;
        String mode = y.getString("game-mode");
        if (mode != null) {
            try {
                gameMode = org.bukkit.GameMode.valueOf(mode);
            } catch (IllegalArgumentException ignored) {
            }
        }
        Boolean allowFlight = y.contains("allow-flight") ? y.getBoolean("allow-flight") : null;
        Boolean flying = y.contains("flying") ? y.getBoolean("flying") : null;
        return new Snapshot(storage, armor, offhand, cursor, gameMode, allowFlight, flying);
    }

    private void deleteSnapshotFile(@NotNull UUID id) {
        try {
            Files.deleteIfExists(sessionsDir.resolve(id + ".yml"));
        } catch (IOException ignored) {
        }
    }

    private static @Nullable String serializeItems(@Nullable ItemStack[] items) {
        if (items == null) return null;
        try {
            return Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(items));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static @Nullable ItemStack[] deserializeItems(@Nullable String encoded) {
        if (encoded == null) return null;
        try {
            return ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(encoded));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static @Nullable String serializeItem(@Nullable ItemStack item) {
        if (item == null) return null;
        try {
            return Base64.getEncoder().encodeToString(item.serializeAsBytes());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static @Nullable ItemStack deserializeItem(@Nullable String encoded) {
        if (encoded == null) return null;
        try {
            return ItemStack.deserializeBytes(Base64.getDecoder().decode(encoded));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final class Snapshot {
        final ItemStack[] storage;
        final ItemStack[] armor;
        final ItemStack offhand;
        final ItemStack cursor;
        final org.bukkit.GameMode gameMode;
        final Boolean allowFlight;
        final Boolean flying;

        Snapshot(
                ItemStack[] storage,
                ItemStack[] armor,
                ItemStack offhand,
                ItemStack cursor,
                org.bukkit.GameMode gameMode,
                Boolean allowFlight,
                Boolean flying) {
            this.storage = storage;
            this.armor = armor;
            this.offhand = offhand;
            this.cursor = cursor;
            this.gameMode = gameMode;
            this.allowFlight = allowFlight;
            this.flying = flying;
        }
    }

    private static void restorePlayerState(@NotNull Player player, @NotNull Snapshot snap) {
        if (snap.gameMode != null) player.setGameMode(snap.gameMode);
        if (snap.allowFlight != null) player.setAllowFlight(snap.allowFlight);
        if (snap.flying != null)
            player.setFlying(snap.flying && Boolean.TRUE.equals(snap.allowFlight));
    }

    private PrepareSession sessionOf(UUID id) {
        return plugin.getGameManager().presence().presenceOf(id).editor()
                        instanceof PrepareSession session
                ? session
                : null;
    }
}
