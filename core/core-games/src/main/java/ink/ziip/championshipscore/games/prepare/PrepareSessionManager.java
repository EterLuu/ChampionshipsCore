package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.ChampionshipPermissions;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.*;
import ink.ziip.championshipscore.core.world.template.*;
import ink.ziip.championshipscore.games.prepare.gui.AnvilInputGui;
import ink.ziip.championshipscore.games.prepare.gui.AreaListGui;
import ink.ziip.championshipscore.games.prepare.gui.GameStudioHubGui;
import ink.ziip.championshipscore.games.prepare.gui.ListStepGui;
import ink.ziip.championshipscore.games.prepare.gui.StepMenuGui;
import ink.ziip.championshipscore.games.riptiderush.RiptideRushManager;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideIntroduction;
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
import java.util.Optional;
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

    private final StudioRetirement retirement;
    private final StudioVisits visits;
    private final StudioProtection protection;
    private final PrepareWrites writes = new PrepareWrites();
    private final Map<UUID, Snapshot> snapshots = new ConcurrentHashMap<>();
    private final Path sessionsDir;
    private PrepareListener listener;
    private org.bukkit.scheduler.BukkitTask visualizer;

    public PrepareSessionManager(RuntimePlugin plugin) {
        super(plugin);
        this.sessionsDir = plugin.paths().prepareSessionsDir();
        retirement = new StudioRetirement(plugin);
        visits = new StudioVisits(plugin, this);
        protection = new StudioProtection(plugin, this);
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

    StudioVisits visits() {
        return visits;
    }

    @Nullable
    PrepareSession ownerOf(org.bukkit.World world) {
        for (var id : mapLocks.values()) {
            var session = sessionOf(id);
            if (session == null
                    || !(session.getTarget() instanceof TemplateEditorTarget target)
                    || !target.owns(world)) continue;
            var owner = plugin.getServer().getPlayer(id);
            if (owner != null
                    && owner.hasPermission(ChampionshipPermissions.ADMIN)
                    && currentConnection(owner, session)
                    && target.canSaveMap()) return session;
        }
        return null;
    }

    boolean allowsBuilding(PrepareSession session) {
        return !writes.busy(session.getTarget().config())
                && session.getBlueprintWorkshop() == null
                && !(session.getFlow() instanceof RiptideRushPrepareFlow flow
                        && flow.generating(session));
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
        CoreMessages.sendAdminError(player, MessageConfig.codeText("studio.session.player-busy"));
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
        return retirement.uses(name)
                || mapLocks.values().stream()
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
        flows.put(GameTypeEnum.FrostHunter, new FrostHunterPrepareFlow());
        flows.put(GameTypeEnum.FrostbiteConquest, new ConquestPrepareFlow());
        flows.put(GameTypeEnum.FrostbiteShowdown, new FrostbitePrepareFlow());
        flows.put(GameTypeEnum.LaserBox, new LaserBoxPrepareFlow());
        listener = new PrepareListener(plugin, this);
        listener.register();
        protection.register();
        visualizer =
                Bukkit.getScheduler()
                        .runTaskTimer(
                                plugin,
                                () -> {
                                    for (UUID id : mapLocks.values()) {
                                        var session = sessionOf(id);
                                        if (session == null || !session.visualizerEnabled())
                                            continue;
                                        var player = Bukkit.getPlayer(id);
                                        if (player != null
                                                && currentConnection(player, session)
                                                && session.correctWorld(player))
                                            StudioVisualizer.render(session, player);
                                    }
                                },
                                1L,
                                15L);
    }

    @Override
    public void unload() {
        if (upgrade != null) {
            upgrade.close();
            upgrade = null;
        }
        if (visualizer != null) visualizer.cancel();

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
        retirement.drain();
        flows.values().forEach(PrepareFlowDefinition::onUnload);
        writes.cancelAll();

        mapLocks.clear();
        snapshots.clear();
        AnvilInputGui.closeAll(this);
        if (listener != null) listener.unRegister();
        protection.unRegister();
    }

    // ── entry points ──────────────────────────────────────────────────────────────────────────

    public void openAreaListGui(@NotNull Player player, @NotNull GameTypeEnum gameType) {
        if (player.hasPermission("cc.admin") && ensureLoaded(player, gameType))
            AreaListGui.open(this, player, gameType);
    }

    private boolean ensureLoaded(CommandSender sender, GameTypeEnum game) {
        var games = plugin.getGameManager();
        if (games.isGameManagerLoaded(game) || games.loadGameForEditing(game)) return true;
        CoreMessages.sendAdminError(
                sender, MapEditorMessages.MAP_EDITOR_COMMAND_MANAGER_LOAD_FAILED);
        return false;
    }

    @Override
    public void openStudio(Player player) {
        if (!player.hasPermission("cc.admin") || visits.open(player)) return;
        var session = getSession(player);
        if (session == null) GameStudioHubGui.open(this, player);
        else handleActionClick(player, session, "steps");
    }

    @Override
    public void giveTools(Player player) {
        var session = getSession(player);
        if (session == null)
            CoreMessages.sendAdminError(
                    player, MessageConfig.codeText("studio.template.no-session"));
        else if (currentConnection(player, session) && player.hasPermission("cc.admin"))
            StudioWorkbench.replenish(player, session);
    }

    @Override
    public void discardEditor(Player player) {
        var session = getSession(player);
        if (session == null)
            CoreMessages.sendAdminError(
                    player, MessageConfig.codeText("studio.template.no-session"));
        else handleActionClick(player, session, "discard-draft");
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
        saveEditor(player, publish, !publish);
    }

    @Override
    public void saveEditor(Player player, boolean publish, boolean stay) {
        var session = getSession(player);
        if (session == null)
            CoreMessages.sendAdminError(
                    player, MessageConfig.codeText("studio.template.no-session"));
        else
            handleActionClick(
                    player, session, !publish ? "save-draft" : stay ? "publish-stay" : "publish");
    }

    private ArenaSlotManager<?, ?> requireManager(MapTemplateId id) throws IOException {
        var games = plugin.getGameManager();
        if (!games.isGameManagerLoaded(id.game()) && !games.loadGameForEditing(id.game()))
            throw new IOException("Unavailable manager");
        var manager = games.getAreaManager(id.game());
        if (manager == null) throw new IOException("Unavailable manager");
        if (manager.renamingMap(id.map()) || mapLocks.containsKey(lockKey(id.game(), id.map())))
            throw MapInstall.busy();
        return manager;
    }

    private void failed(CommandSender sender, Exception e) {
        plugin.getLogger().log(java.util.logging.Level.WARNING, "Template operation failed", e);
        CoreMessages.sendAdminError(sender, MessageConfig.codeText("studio.template.failure"));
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
                if (getSession(player) != null) return;
            }
            var manager = requireManager(id);
            var store = plugin.getWorldManager().templates();
            if (!store.hasPublishedRevision(id) && manager.getMapConfig(map) != null) {
                if (!manager.deleteArea(map))
                    throw new IOException("Cannot discard the only map definition");
            } else if (!store.discardDraft(id) && owner == null)
                throw new IOException("Missing draft");
            CoreMessages.sendAdminSuccess(
                    sender, MessageConfig.codeText("studio.template.discarded"));
        } catch (IOException | RuntimeException e) {
            failed(sender, e);
        }
    }

    private TemplateWorldUpgrade upgrade;
    private boolean installing;

    @Override
    public void installMap(CommandSender sender, MapInstallRequest request) {
        if (!ChampionshipPermissions.adminConsole(sender)) return;
        var id = request.id();
        var log = plugin.getLogger();
        String name = id.mapPath();
        log.info("[MapInstall] START " + name + " " + request.folder());
        String result;
        try {
            if (installing
                    || upgrade != null
                    || hasActiveSessions()
                    || !Bukkit.getOnlinePlayers().isEmpty()) throw MapInstall.busy();
            var manager = requireManager(id);
            var system = systemMap(manager, id);
            var schedules = plugin.getScheduleManager();
            if (system.isPresent() && !system.get().idle()
                    || (manager.getMapConfig(id.map()) != null
                            ? !manager.canEditMap(id.map())
                            : schedules != null && schedules.usesMap(id.game(), id.map())))
                throw MapInstall.busy();
            var key = lockKey(id.game(), id.map());
            var token = UUID.randomUUID();
            if (mapLocks.putIfAbsent(key, token) != null) throw MapInstall.busy();
            installing = true;
            try {
                result = new MapInstall(this, request).run(manager, system);
            } finally {
                installing = false;
                mapLocks.remove(key, token);
            }
        } catch (IOException | RuntimeException failure) {
            String record = "[MapInstall] FAILED " + name + " " + failure.getMessage();
            if (failure instanceof MapInstall.Refusal && failure.getSuppressed().length == 0) {
                log.info(record);
                result =
                        MessageConfig.codeText(
                                "admin.command.map-install.refused", name, failure.getMessage());
            } else {
                var files = plugin.getLogManager();
                if (files != null) files.fileError(record, failure);
                else log.log(java.util.logging.Level.SEVERE, record, failure);
                result = MessageConfig.codeText("admin.command.map-install.failed", name);
            }
        }
        sender.sendMessage(result);
    }

    @Override
    public void upgradeWorlds(
            CommandSender sender, java.util.List<MapTemplateId> ids, boolean dryRun) {
        if (upgrade != null || installing) {
            sender.sendMessage(
                    MessageConfig.codeText("studio.template.upgrade-busy", "upgrade-world"));
            return;
        }
        upgrade = new TemplateWorldUpgrade(plugin, sender, dryRun, this::activation);
        upgrade.start(ids, () -> upgrade = null);
    }

    private static Optional<RiptideIntroduction> systemMap(
            ArenaSlotManager<?, ?> manager, MapTemplateId id) {
        if (id.equals(MapTemplateId.RIPTIDE_INTRODUCTION)
                && manager instanceof RiptideRushManager riptide)
            return Optional.of(riptide.getIntroduction());
        return Optional.empty();
    }

    private Optional<MapTemplateStore.Activation> activation(MapTemplateId id) throws IOException {
        if (mapLocks.containsKey(lockKey(id.game(), id.map()))) return Optional.empty();
        var manager = requireManager(id);
        var system = systemMap(manager, id);
        if (system.isPresent())
            return system.get().idle() ? Optional.of(system.get()) : Optional.empty();
        var live = manager.getMapConfig(id.map());
        if (live == null || writes.busy(live)) return Optional.empty();
        return Optional.of(new GameActivation(plugin, id, live));
    }

    @Override
    public void rollback(CommandSender sender, GameTypeEnum game, String map) {
        try {
            var id = new MapTemplateId(game, map);
            var store = plugin.getWorldManager().templates();
            if (store.readManifest(id).map(MapTemplateManifest::previousRevision).orElse(0) == 0) {
                CoreMessages.sendAdminError(
                        sender, MessageConfig.codeText("studio.template.no-previous"));
                return;
            }
            var activation = activation(id);
            if (activation.isEmpty()) {
                CoreMessages.sendAdminError(
                        sender, MessageConfig.codeText("studio.session.map-busy"));
                return;
            }
            var restored = store.rollbackRevision(id, activation.orElseThrow()).orElse(null);
            if (restored == null) {
                CoreMessages.sendAdminError(
                        sender,
                        MessageConfig.codeText("studio.template.rollback-error.unplayable"));
                return;
            }
            CoreMessages.sendAdminSuccess(
                    sender,
                    MessageConfig.codeText("studio.template.restored", restored.currentRevision()));
        } catch (IOException | RuntimeException e) {
            failed(sender, e);
        }
    }

    @Override
    public void importWorld(CommandSender sender, GameTypeEnum game, String map, String folder) {
        try {
            importDraft(game, map, folder, false);
            CoreMessages.sendAdminSuccess(
                    sender,
                    MessageConfig.codeText("studio.template.imported", game.commandName(), map));
        } catch (IOException | RuntimeException error) {
            failed(sender, error);
        }
    }

    private void importDraft(GameTypeEnum game, String map, String folder, boolean createOnly)
            throws IOException {
        var id = new MapTemplateId(game, map);
        var worlds = plugin.getWorldManager();
        if (!WorldManager.isValidWorldName(folder)
                || WorldManager.isManagedWorldName(folder)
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
        if (createOnly && !created) throw new IOException("Existing map");
        if (created && (!validName(map) || store.exists(id) || !manager.addArea(map, "")))
            throw new IOException("Cannot register map");
        try {
            Path stage =
                    Files.createTempDirectory(
                            Files.createDirectories(plugin.paths().stateDir()), ".import-");
            try {
                int base =
                        store.readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0);
                var files = TemplateSource.editor(store, id);
                Path assets = files.assets();
                var yaml = MapTemplateStore.readYaml(files.document());
                yaml.set("prepare.published", false);
                yaml.set("prepare.dirty", true);
                TemplateConfigNormalizer.normalizeMapYaml(game, yaml, base);
                StudioReplication.invalidateImport(game, yaml);
                Path file = stage.resolve("map.yml");
                yaml.save(file.toFile());
                if (game == GameTypeEnum.BuildMart
                        && Files.isRegularFile(assets.resolve("material-manifest.yml"))) {
                    Path copy = stage.resolve("assets");
                    TemplateAssets.copyAssets(assets, copy);
                    TemplateWorkspace.normalizeMaterialManifest(
                            id, copy, manager.getMapConfig(map).getAreaName());
                    assets = copy;
                }
                store.saveDraft(
                        id,
                        source,
                        file,
                        Files.isDirectory(assets) ? assets : null,
                        base,
                        MapTemplateStore.DraftOrigin.HUMAN);
            } finally {
                EphemeralWorldClone.deleteTree(stage);
            }
        } catch (IOException | RuntimeException e) {
            if (created) manager.deleteArea(map);
            throw e;
        }
    }

    static boolean validName(String name) {
        return name != null
                && !name.isBlank()
                && name.equals(name.strip())
                && name.length() <= 32
                && !name.startsWith("_")
                && !name.startsWith(".")
                && !name.endsWith(".")
                && !name.contains("..")
                && !name.matches("(?s).*[\\\\/:*?\"<>|].*")
                && name.chars().noneMatch(Character::isISOControl);
    }

    public void createAndEnter(Player player, GameTypeEnum game, String name) {
        createMap(player, game, name, null, null);
    }

    @Override
    public void createMap(
            CommandSender sender, GameTypeEnum game, String name, String clone, String folder) {
        if (sender instanceof Player player
                && (!mayEnter(player) || !player.hasPermission("cc.admin"))) return;
        try {
            if (!validName(name) || clone != null && folder != null)
                throw new IOException("Invalid creation request");
            if (!ensureLoaded(sender, game)) return;
            var manager = plugin.getGameManager().getAreaManager(game);
            if (manager == null || manager.getMapConfig(name) != null || manager.renamingMap(name))
                throw new IOException("Existing map");
            if (clone != null) {
                if (!TemplateConsumptionMode.isTemplateManaged(game)
                        || clone.startsWith("_")
                        || manager.renamingMap(clone))
                    throw new IOException("Invalid clone source");
                TemplateEditorTarget.cloneDraft(
                        plugin,
                        manager,
                        new MapTemplateId(game, clone),
                        new MapTemplateId(game, name));
            } else if (folder != null) importDraft(game, name, folder, true);
            else if (!manager.addArea(name, "")) {
                CoreMessages.sendAdminError(
                        sender, MapEditorMessages.MAP_EDITOR_SESSION_CREATE_CONFLICT);
                return;
            }
            if (sender instanceof Player player) enterSession(player, game, name);
            else
                CoreMessages.sendAdminSuccess(
                        sender,
                        MessageConfig.codeText(
                                "studio.template.created", game.commandName(), name));
        } catch (IOException | RuntimeException error) {
            failed(sender, error);
        }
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
        if (!player.hasPermission("cc.admin") || !ensureLoaded(player, gameType)) return;
        var mgr = plugin.getGameManager().getAreaManager(gameType);
        if (mgr != null && mgr.getMapConfig(areaName) == null) mgr.demandMap(areaName);
        var live = mgr == null ? null : mgr.getMapConfig(areaName);
        if (live == null) {
            CoreMessages.sendAdminError(
                    player,
                    MapEditorMessages.MAP_EDITOR_SESSION_MAP_MISSING.replace("%map%", areaName));
            return;
        }
        if (isEditing(player.getUniqueId())) {
            exitSession(player);
            if (isEditing(player.getUniqueId()) || !mayEnter(player)) return;
        }
        String key = lockKey(gameType, areaName);
        UUID id = player.getUniqueId();
        if (mapLocks.putIfAbsent(key, id) != null) {
            CoreMessages.sendAdminError(player, MessageConfig.codeText("studio.session.map-busy"));
            return;
        }
        TemplateEditorTarget target = null;
        try {
            var map = new MapTemplateId(gameType, areaName);
            target =
                    TemplateEditorTarget.open(
                            plugin,
                            map,
                            live,
                            TemplateSource.editor(plugin.getWorldManager().templates(), map));
            if (!player.isOnline()
                    || Bukkit.getPlayer(id) != player
                    || !player.hasPermission("cc.admin")
                    || !mayEnter(player)
                    || !target.canSaveMap()) return;
            openSession(player, gameType, areaName, target, flow);
        } catch (IOException | RuntimeException failure) {
            var session = getSession(player);
            if (session != null && session.getTarget() == target) {
                target = null;
                finishSession(player, session, false, true);
            }
            failed(player, failure);
        } finally {
            var current = getSession(player);
            if (current == null || current.getTarget() != target) {
                mapLocks.remove(key, id);
                if (target != null) retirement.retire(target, false);
            }
        }
    }

    private void openSession(
            Player player,
            GameTypeEnum gameType,
            String areaName,
            TemplateEditorTarget target,
            PrepareFlowDefinition flow) {
        var session = new PrepareSession(plugin, gameType, areaName, target, flow);
        saveSnapshot(player);
        if (!plugin.getGameManager().presence().enterEditor(player.getUniqueId(), session)) {
            snapshots.remove(player.getUniqueId());
            deleteSnapshotFile(player.getUniqueId());
            return;
        }
        if (session.sandbox()) {
            StudioWorkbench.apply(player);
            if (!teleportToEditorLocation(player, session))
                throw new IllegalStateException("Cannot enter edit world");
        } else StepMenuGui.open(player, session);
        CoreMessages.sendAdminSuccess(
                player,
                MapEditorMessages.MAP_EDITOR_SESSION_ENTERED
                        .replace("%game%", gameType.name())
                        .replace("%map%", areaName));
        CoreMessages.sendAdminInfo(player, MapEditorMessages.MAP_EDITOR_SESSION_USAGE_HINT);
        refreshSidebar(player);
    }

    public void exitSession(@NotNull Player player) {
        if (visits.exit(player)) return;
        UUID id = player.getUniqueId();
        PrepareSession session = sessionOf(id);
        if (session == null) {
            CoreMessages.sendAdminError(
                    player, MessageConfig.codeText("studio.template.no-session"));
            return;
        }
        finishSession(player, session, true, false);
    }

    void disconnect(Player player) {
        var connected = plugin.getServer().getPlayer(player.getUniqueId());
        if (connected != null && connected != player) return;
        visits.remove(player);
        var session = getSession(player);
        if (session != null) finishSession(player, session, true, true);
    }

    private void finishSession(
            Player player, PrepareSession session, boolean saveDraft, boolean forced) {
        var key = lockKey(session.getGameType(), session.getAreaName());
        var id = mapLocks.get(key);
        if (id == null || sessionOf(id) != session) return;
        var target = (TemplateEditorTarget) session.getTarget();
        if (session.getFlow() instanceof RiptideRushPrepareFlow flow && flow.generating(session)) {
            if (!forced && saveDraft) {
                CoreMessages.sendAdminError(
                        player, MessageConfig.codeText("studio.session.map-busy"));
                return;
            }
            saveDraft = false;
        }
        writes.cancel(target.config());
        try {
            if (player != null) {
                StudioPointBrush.finish(this, player, session, false);
                session.getFlow().beforeExit(player);
            }
            session.getFlow().onSessionExit(session);
        } catch (RuntimeException failure) {
            if (!forced) {
                failed(player, failure);
                return;
            }
            plugin.getLogger()
                    .log(java.util.logging.Level.SEVERE, "Cannot clean up editor " + key, failure);
        }
        if (saveDraft && (session.sandbox() || target.config().isPrepareDirty())) {
            try {
                target.saveDraft();
            } catch (IOException | RuntimeException failure) {
                if (!forced) {
                    failed(player, failure);
                    return;
                }
                plugin.getLogger()
                        .log(java.util.logging.Level.SEVERE, "Cannot save draft " + key, failure);
            }
        }
        try {
            if (player != null) {
                AnvilInputGui.close(this, player);
                if (!plugin.getGameManager().hasGameAssignment(id)) {
                    var snapshot = snapshots.get(id);
                    boolean returned =
                            !session.sandbox()
                                    || plugin.getServer().getWorld(target.worldName()) == null
                                    || returnToOrigin(player, snapshot);
                    if (!returned && !forced) {
                        CoreMessages.sendAdminError(
                                player, MapEditorMessages.MAP_EDITOR_SESSION_TELEPORT_FAILED);
                        return;
                    }
                    player.closeInventory();
                    restoreSnapshot(player, snapshot);
                    if (returned) deleteSnapshotFile(id);
                }
            }
        } catch (RuntimeException failure) {
            if (!forced) {
                failed(player, failure);
                return;
            }
            plugin.getLogger()
                    .log(java.util.logging.Level.SEVERE, "Cannot restore editor snapshot", failure);
        }
        visits.end(session);
        plugin.getGameManager().presence().exitEditor(id, session);
        mapLocks.remove(key, id);
        snapshots.remove(id);
        retirement.retire(target, forced && plugin.isEnabled());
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
        if (step.captureType() != StepCaptureType.STAMP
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
            case STAND_AND_RUN, TOGGLE, WE_SELECTION, SCHEMATIC -> {
                String msg = step.capture(session, player);
                if (msg != null) player.sendMessage(msg);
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
        if ("steps".equals(action) && session.pointBrush() != null)
            StudioPointBrush.finish(this, player, session, false);
        switch (action) {
            case "teleport" -> teleportToEditorLocation(player, session);
            case "steps" -> StepMenuGui.open(player, session);
            case "exit" -> exitSession(player);
            case "rollback" -> {
                if (!session.sandbox() || writes.busy(session.getTarget().config())) return;
                var id = new MapTemplateId(session.getGameType(), session.getAreaName());
                try {
                    var manifest =
                            plugin.getWorldManager().templates().readManifest(id).orElse(null);
                    if (session.playablePrevious(manifest) == 0) {
                        CoreMessages.sendAdminError(
                                player, MessageConfig.codeText("studio.template.no-previous"));
                        return;
                    }
                } catch (IOException failure) {
                    failed(player, failure);
                    return;
                }
                finishSession(player, session, true, false);
                if (getSession(player) == null)
                    rollback(player, session.getGameType(), session.getAreaName());
            }
            case "validate" -> validate(player, session, false);
            case "save-draft" -> save(player, session, PrepareWrites.Kind.DRAFT, true);
            case "discard-draft" ->
                    discardDraft(player, session.getGameType(), session.getAreaName());
            case "publish" -> save(player, session, PrepareWrites.Kind.PUBLISH, false);
            case "publish-stay" -> save(player, session, PrepareWrites.Kind.PUBLISH, true);
            default -> {}
        }
    }

    boolean preparePublication(PrepareSession session, Player player) {
        if (session.replicasOutdated() && !sync(player, session, true)) return false;
        return validate(player, session, true);
    }

    public boolean sync(Player player, PrepareSession session, boolean automatic) {
        if (!session.replication().generated() || writes.busy(session.getTarget().config()))
            return false;
        try {
            session.replication().sync(player);
            CoreMessages.sendAdminInfo(
                    player,
                    MessageConfig.codeText(
                            automatic ? "studio.template.auto-sync" : "studio.template.synced",
                            session.replication().physicalCount() - 1));
            return true;
        } catch (IOException | RuntimeException failure) {
            CoreMessages.sendAdminError(player, String.valueOf(failure.getMessage()));
            return false;
        }
    }

    private void save(
            Player player, PrepareSession session, PrepareWrites.Kind kind, boolean stay) {
        boolean publish = kind == PrepareWrites.Kind.PUBLISH;
        var flow = session.getFlow();
        var target = session.getTarget();
        if (!flow.isInCorrectWorld(player, target)) {
            CoreMessages.sendAdminError(
                    player,
                    MapEditorMessages.MAP_EDITOR_SESSION_GO_TO_WORLD.replace(
                            "%world%", target.worldName()));
            return;
        }
        if (!target.canSaveMap() || writes.busy(target.config())) {
            CoreMessages.sendAdminError(player, MessageConfig.codeText("studio.session.map-busy"));
            return;
        }
        if (publish && !preparePublication(session, player)) return;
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
            var pending = publish ? flow.publish(session) : flow.saveDraft(session);
            pending.whenComplete(
                    (saved, error) -> {
                        Runnable completion =
                                () ->
                                        completeSave(
                                                player,
                                                session,
                                                request,
                                                stay,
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
            Player player,
            PrepareSession session,
            PrepareWrites.Request request,
            boolean stay,
            boolean saved) {
        var result = writes.complete(request, saved);
        if (!currentConnection(player, session)) return;
        boolean publish = request.kind() == PrepareWrites.Kind.PUBLISH;
        if (result == PrepareWrites.Result.SUPERSEDED) {
            CoreMessages.sendAdminInfo(
                    player, MessageConfig.codeText("studio.session.edited-during-save"));
        } else if (result == PrepareWrites.Result.FAILED) {
            CoreMessages.sendAdminError(
                    player,
                    publish
                            ? MapEditorMessages.MAP_EDITOR_SESSION_PUBLISH_FAILED
                            : MapEditorMessages.MAP_EDITOR_SESSION_SAVE_FAILED);
        } else if (session.getTarget() instanceof TemplateEditorTarget sandbox) {
            try {
                int revision =
                        publish
                                ? publishEditor(player, session, sandbox, stay)
                                : sandbox.saveDraft();
                CoreMessages.sendAdminSuccess(
                        player,
                        publish
                                ? MessageConfig.codeText("studio.template.published", revision)
                                : MessageConfig.codeText("studio.template.saved"));
            } catch (IOException | RuntimeException failure) {
                failed(player, failure);
            }
            if (getSession(player) != session) return;
        }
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
        if (config == null) return MessageConfig.codeText("studio.session.start-failure.missing");
        if (!config.isPreparePublished())
            return MessageConfig.codeText("studio.session.start-failure.unpublished");
        if (config.isPrepareDirty())
            return MessageConfig.codeText("studio.session.start-failure.dirty");
        String settingsError = config.settingsError();
        if (settingsError != null) return settingsError;
        if (!config.isPrepareReady())
            return MessageConfig.codeText("studio.session.start-failure.incomplete");
        var owner = mapLocks.get(lockKey(gameType, mapName));
        var editor = owner == null ? null : sessionOf(owner);
        if (writes.busy(config)
                || owner != null
                        && (editor == null
                                || !(editor.getTarget() instanceof TemplateEditorTarget)))
            return MessageConfig.codeText("studio.session.start-failure.editing");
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
        if (!session.sandbox()) return false;
        org.bukkit.World world = Bukkit.getWorld(worldName);
        if (world == null) {
            CoreMessages.sendAdminError(
                    player,
                    MapEditorMessages.MAP_EDITOR_SESSION_WORLD_NOT_LOADED.replace(
                            "%world%", worldName));
            return false;
        }

        Location destination =
                session.getTarget() instanceof TemplateEditorTarget target
                                && target.hasStarterPlatform()
                        ? new Location(world, 0.5, 65, 0.5)
                        : session.getFlow().copyZeroLocation(session.getTarget());
        destination = destination == null ? world.getSpawnLocation() : destination.clone();
        destination.setWorld(world);
        if (!player.teleport(destination) || player.getWorld() != world) {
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

    public void refreshSidebar(@NotNull Player player) {
        if (plugin.getSidebarManager() != null) plugin.getSidebarManager().invalidate(player);
    }

    // ── inventory snapshot (in-memory + disk) ────────────────────────────────────────────────

    private void saveSnapshot(@NotNull Player player) {
        PlayerInventory inv = player.getInventory();
        Snapshot snap =
                new Snapshot(
                        inv.getStorageContents(),
                        inv.getArmorContents(),
                        nonEmpty(inv.getItemInOffHand()),
                        nonEmpty(player.getItemOnCursor()),
                        player.getGameMode(),
                        player.getAllowFlight(),
                        player.isFlying(),
                        LocationConfig.capture(player.getLocation(), null),
                        inv.getHeldItemSlot());
        saveSnapshotFile(player.getUniqueId(), snap);
        snapshots.put(player.getUniqueId(), snap);
    }

    private static ItemStack nonEmpty(ItemStack item) {
        return item == null || item.getType() == org.bukkit.Material.AIR ? null : item;
    }

    private static void restoreSnapshot(@NotNull Player player, Snapshot snap) {
        if (snap == null) throw new IllegalStateException("Missing editor snapshot");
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
        restoreSnapshot(player, snap);
        if (!returnToOrigin(player, snap)) return;
        deleteSnapshotFile(player.getUniqueId());
        snapshots.remove(player.getUniqueId());
        CoreMessages.sendAdminInfo(player, MapEditorMessages.MAP_EDITOR_SESSION_SNAPSHOT_RESTORED);
    }

    private void saveSnapshotFile(@NotNull UUID id, @NotNull Snapshot snap) {
        YamlConfiguration y = new YamlConfiguration();
        LocationConfig.writeCoordinates(y, "origin", snap.origin);
        y.set("held-slot", snap.slot);
        y.set("storage", serializeItems(snap.storage));
        y.set("armor", serializeItems(snap.armor));
        y.set("offhand", serializeItem(snap.offhand));
        y.set("cursor", serializeItem(snap.cursor));
        y.set("game-mode", snap.gameMode == null ? null : snap.gameMode.name());
        if (snap.allowFlight != null) y.set("allow-flight", snap.allowFlight);
        if (snap.flying != null) y.set("flying", snap.flying);
        try {
            Files.createDirectories(sessionsDir);
            if (!y.isSet("storage")
                    || !y.isSet("armor")
                    || snap.offhand != null && !y.isSet("offhand")
                    || snap.cursor != null && !y.isSet("cursor"))
                throw new IOException("Cannot serialize inventory");
            var tmp = Files.createTempFile(sessionsDir, ".snapshot-", ".tmp");
            try {
                y.save(tmp.toFile());
                Files.move(
                        tmp,
                        sessionsDir.resolve(id + ".yml"),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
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
        return new Snapshot(
                storage,
                armor,
                offhand,
                cursor,
                gameMode,
                allowFlight,
                flying,
                ConfiguredLocation.read(y.get("origin")),
                y.getInt("held-slot", 0));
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

    private record Snapshot(
            ItemStack[] storage,
            ItemStack[] armor,
            ItemStack offhand,
            ItemStack cursor,
            org.bukkit.GameMode gameMode,
            Boolean allowFlight,
            Boolean flying,
            ConfiguredLocation origin,
            int slot) {}

    private static boolean returnToOrigin(Player player, Snapshot snap) {
        if (snap == null || snap.origin == null) return true;
        Location destination = snap.origin.resolve(Bukkit::getWorld);
        if (destination.getWorld() == null) destination = CCConfig.lobbyLocation();
        return destination != null
                && destination.getWorld() != null
                && player.teleport(destination);
    }

    private static void restorePlayerState(@NotNull Player player, @NotNull Snapshot snap) {
        player.getInventory().setHeldItemSlot(snap.slot);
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

    private int publishEditor(
            Player player, PrepareSession session, TemplateEditorTarget target, boolean stay)
            throws IOException {
        var position = player.getLocation().clone();
        if (!returnToOrigin(player, snapshots.get(player.getUniqueId())))
            throw new IOException("Cannot evacuate editor");
        boolean published = false;
        try {
            if (!currentConnection(player, session)) throw new IOException("Editor left");
            int revision =
                    target.publish(
                            new StudioVerification(
                                    session, () -> currentConnection(player, session)),
                            stay);
            published = true;
            return revision;
        } finally {
            if (currentConnection(player, session)) {
                if (stay || !published) {
                    position.setWorld(plugin.getServer().getWorld(target.worldName()));
                    if (position.getWorld() == null
                            || !player.teleport(position)
                            || player.getWorld() != position.getWorld())
                        finishSession(player, session, false, true);
                    else if (currentConnection(player, session)) {
                        player.setGameMode(org.bukkit.GameMode.CREATIVE);
                        player.setAllowFlight(true);
                        player.setFlying(true);
                    }
                } else finishSession(player, session, false, true);
            }
        }
    }
}
