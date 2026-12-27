package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.template.*;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;

/** Owns one disposable dimension and a private workspace for map.yml and assets. */
final class TemplateEditorTarget implements StudioTarget {
    private final RuntimePlugin plugin;
    private final MapTemplateId id;
    private final MapTemplateStore store;
    private final BaseGameConfig live, config;
    private final Path root;
    private World world;
    private boolean disposed;
    private final boolean starter;
    private int base;
    private boolean closed;

    private final String mountName;

    TemplateEditorTarget(
            RuntimePlugin plugin,
            MapTemplateId id,
            BaseGameConfig live,
            BaseGameConfig config,
            Path root,
            World world,
            int base,
            boolean starter,
            String mountName) {
        this.mountName = mountName;
        this.starter = starter;
        this.plugin = plugin;
        this.id = id;
        this.store = plugin.getWorldManager().templates();
        this.live = live;
        this.config = config;
        this.root = root;
        this.world = world;
        this.base = base;
    }

    static TemplateEditorTarget open(RuntimePlugin plugin, MapTemplateId id, BaseGameConfig live)
            throws IOException {
        return open(plugin, id, live, null);
    }

    static TemplateEditorTarget open(
            RuntimePlugin plugin,
            MapTemplateId id,
            BaseGameConfig live,
            YamlConfiguration recoveredDocument)
            throws IOException {
        var worlds = plugin.getWorldManager();
        var store = worlds.templates();
        var manifest = store.readManifest(id).orElse(null);
        int revision = manifest == null ? 0 : manifest.currentRevision();
        Path root =
                Files.createTempDirectory(
                        Files.createDirectories(plugin.paths().stateDir()), ".edit-");
        boolean staged = false, success = false;
        try {
            boolean draft = Files.isRegularFile(store.draftConfigFile(id));
            Path document =
                    draft ? store.draftConfigFile(id) : store.revisionConfigFile(id, revision);
            Path assets = draft ? store.draftAssetsDir(id) : store.revisionAssetsDir(id, revision);
            Path source =
                    draft
                            ? store.draftDir(id).resolve("world")
                            : store.revisionWorldDir(id, revision);
            if (draft && Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) {
                if (revision > 0) source = store.revisionWorldDir(id, revision);
                else source = Files.createDirectory(root.resolve("void"));
            }
            var config = fresh(plugin, id);
            Path working = root.resolve("map.yml");
            if (draft && recoveredDocument != null)
                throw new IOException("Cannot override a saved draft");
            var yaml = recoveredDocument == null ? read(document) : recoveredDocument;
            TemplateConfigNormalizer.normalizeMapYaml(id.game(), yaml, null);
            yaml.set("name", live.getAreaName());
            yaml.set("prepare.published", false);
            yaml.set("prepare.dirty", true);
            yaml.set("prepare.revision", revision);
            yaml.save(working.toFile());
            Path workingAssets = root.resolve("assets");
            TemplateAssets.copyAssets(assets, workingAssets);
            if (!config.initializeTemplateConfiguration(working, workingAssets))
                throw new IOException("Invalid editor document");
            config.bindActiveRuntimeWorld(id.editWorldName());
            boolean blank = revision == 0 && !hasTerrain(source);
            worlds.clones().stageEdit(source, id).join();
            staged = true;
            World world =
                    worlds.clones()
                            .mount(
                                    id.editWorldName(),
                                    manifest == null
                                            ? TemplateGeometry.environment(id.game())
                                            : manifest.environment());
            world.setAutoSave(false);
            if (blank) buildPlatform(world, config);
            var result =
                    new TemplateEditorTarget(
                            plugin,
                            id,
                            live,
                            config,
                            root,
                            world,
                            revision,
                            blank,
                            id.editWorldName());
            success = true;
            return result;
        } finally {
            if (!success) {
                try {
                    if (staged) worlds.clones().disposeEphemeralWorld(id.editWorldName());
                } finally {
                    EphemeralWorldClone.deleteTree(root);
                }
            }
        }
    }

    static void cloneDraft(
            RuntimePlugin plugin,
            ArenaSlotManager<?, ?> manager,
            MapTemplateId source,
            MapTemplateId target)
            throws IOException {
        var store = plugin.getWorldManager().templates();
        if (store.exists(target) || !store.exists(source))
            throw new IOException("Missing source or occupied target");
        int revision =
                store.readManifest(source).map(MapTemplateManifest::currentRevision).orElse(0);
        boolean draft =
                Files.isRegularFile(store.draftConfigFile(source), LinkOption.NOFOLLOW_LINKS);
        var yaml = read(draft ? store.draftConfigFile(source) : store.activeConfigFile(source));
        TemplateConfigNormalizer.normalizeMapYaml(target.game(), yaml, 0);
        yaml.set("name", target.map());
        yaml.set("prepare.published", false);
        yaml.set("prepare.dirty", true);
        yaml.set("prepare.revision", 0);
        yaml.set("prepare.published-at", null);
        Path stage =
                Files.createTempDirectory(
                        Files.createDirectories(plugin.paths().stateDir()), ".clone-");
        try {
            Path file = stage.resolve("map.yml");
            yaml.save(file.toFile());
            var assets = stage.resolve("assets");
            TemplateAssets.copyAssets(
                    draft ? store.draftAssetsDir(source) : store.activeAssetsDir(source), assets);
            normalizeMaterialManifest(target, assets, target.map());
            var world = store.draftDir(source).resolve("world");
            if (!draft || Files.notExists(world, LinkOption.NOFOLLOW_LINKS))
                world =
                        revision > 0
                                ? store.revisionWorldDir(source, revision)
                                : Files.createDirectory(stage.resolve("void"));
            if (!manager.addArea(target.map(), "")) throw new IOException("Cannot register clone");
            try {
                store.saveDraft(target, world, file, Files.isDirectory(assets) ? assets : null, 0);
                var live = manager.getMapConfig(target.map());
                if (!live.initializeTemplateConfiguration(
                        store.draftConfigFile(target), store.draftAssetsDir(target)))
                    throw new IOException("Cannot load cloned draft");
                manager.refreshMapInstances(target.map());
            } catch (IOException | RuntimeException failure) {
                manager.deleteArea(target.map());
                throw failure;
            }
        } finally {
            EphemeralWorldClone.deleteTree(stage);
        }
    }

    static YamlConfiguration read(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing map document " + path);
        var yaml = new YamlConfiguration();
        try {
            yaml.load(path.toFile());
        } catch (InvalidConfigurationException e) {
            throw new IOException(e);
        }
        return yaml;
    }

    @Override
    public RuntimePlugin plugin() {
        return plugin;
    }

    @Override
    public GameTypeEnum gameType() {
        return id.game();
    }

    @Override
    public String name() {
        return id.map();
    }

    @Override
    public BaseGameConfig config() {
        return config;
    }

    @Override
    public String worldName() {
        return mountName;
    }

    boolean hasStarterPlatform() {
        return starter;
    }

    boolean owns(World target) {
        return world == target;
    }

    static boolean hasTerrain(Path source) throws IOException {
        Path regions = TemplateGeometry.dimensionRoot(source).resolve("region");
        if (!Files.isDirectory(regions, LinkOption.NOFOLLOW_LINKS)) return false;
        try (var files = Files.newDirectoryStream(regions, "*.mca")) {
            for (var file : files)
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) > 0)
                    return true;
        }
        return false;
    }

    static void buildPlatform(World world, BaseGameConfig config) {
        var floor =
                world.getEnvironment() == World.Environment.THE_END
                        ? Material.END_STONE_BRICKS
                        : Material.SMOOTH_STONE;
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                world.getBlockAt(x, 64, z)
                        .setType(x == 0 && z == 0 ? Material.SEA_LANTERN : floor, false);
        world.setSpawnLocation(0, 65, 0);
        if (config.gameType() != GameTypeEnum.IAmNotARobot
                && config.gameType() != GameTypeEnum.RiptideRush
                && config.getSpectatorSpawnPoint() == null)
            config.setSpectatorSpawnPoint(new Location(world, 0.5, 65, 0.5, 0, 0));
        world.save();
    }

    @Override
    public boolean canSaveMap() {
        return !closed
                && plugin.getServer().getWorld(worldName()) == world
                && plugin.getGameManager().getAreaManager(id.game()).getMapConfig(name()) == live;
    }

    @Override
    public CompletableFuture<Boolean> saveMap(World.Environment environment) {
        // Snapshot flows finish any generation before the session manager flushes this world.
        return CompletableFuture.completedFuture(canSaveMap());
    }

    @Override
    public int persist(boolean publish) throws IOException {
        if (!canSaveMap() || !config.saveOptions())
            throw new IOException("Stale editor or invalid config");
        if (publish) {
            var environment = world.getEnvironment();
            try {
                sealUpgrade(
                        reopened -> {
                            if (!hasTerrain(reopened.getWorldFolder().toPath()))
                                throw new IOException("Missing terrain");
                        });
                return publishSealed();
            } finally {
                if (plugin.getServer().getWorld(worldName()) == null) {
                    world = plugin.getWorldManager().clones().mount(worldName(), environment);
                    world.setAutoSave(false);
                }
            }
        }
        world.save(true);
        return snapshot(false, world.getWorldFolder().toPath(), world.getEnvironment());
    }

    @FunctionalInterface
    interface DiskCheck {
        void verify(World reopened) throws IOException;
    }

    /** Headless jobs own the whole mount. Drain chunk IO, then check the actual saved world. */
    Path sealUpgrade(DiskCheck check) throws IOException {
        if (!canSaveMap() || !config.saveOptions()) throw new IOException("Stale upgrade editor");
        var clones = plugin.getWorldManager().clones();
        var environment = world.getEnvironment();
        Path folder = clones.flushEditor(worldName(), world);
        var reopened = clones.mount(worldName(), environment);
        try {
            check.verify(reopened);
        } finally {
            if (!plugin.getWorldManager().unloadWorld(worldName(), false))
                throw new IOException("Cannot close verification world");
        }
        sealed = folder;
        sealedEnvironment = environment;
        return folder;
    }

    private Path sealed;
    private World.Environment sealedEnvironment;

    int publishSealed() throws IOException {
        if (closed
                || sealed == null
                || plugin.getServer().getWorld(worldName()) != null
                || plugin.getGameManager().getAreaManager(id.game()).getMapConfig(name()) != live
                || store.readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0)
                        != base) throw new IOException("Stale sealed upgrade");
        var folder = sealed;
        sealed = null;
        return snapshot(true, folder, sealedEnvironment);
    }

    private int snapshot(boolean publish, Path source, World.Environment environment)
            throws IOException {
        return snapshot(publish, source, environment, null);
    }

    private int snapshot(
            boolean publish,
            Path source,
            World.Environment environment,
            StudioVerification verification)
            throws IOException {
        Path file = config.configFile();
        Path stage = Files.createTempDirectory(root, "snapshot-");
        try {
            Path assets = config.mapAssetsDir().toPath();
            var yaml = read(file);
            TemplateConfigNormalizer.normalizeMapYaml(
                    id.game(), yaml, publish ? store.nextRevision(id) : base);
            yaml.set("prepare.published", publish);
            yaml.set("prepare.dirty", !publish);
            long now = System.currentTimeMillis();
            yaml.set("prepare.published-at", publish ? now : null);
            Path output = stage.resolve("map.yml");
            yaml.save(output.toFile());
            normalizeMaterialManifest(id, assets, live.getAreaName());
            if (!publish) {
                store.saveDraft(
                        id, source, output, Files.isDirectory(assets) ? assets : null, base);
                return base;
            }
            var check = fresh(plugin, id);
            if (!check.initializeTemplateConfiguration(output, assets))
                throw new IOException("Invalid published document");
            if (verification != null) verification.verify(plugin, id, source, environment, check);
            if (closed
                    || plugin.getGameManager().getAreaManager(id.game()).getMapConfig(name())
                            != live
                    || store.readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0)
                            != base) throw new IOException("Superseded editor");
            var regions = TemplateGeometry.regions(source);
            var manifest =
                    store.publishRevision(
                            id,
                            source,
                            output,
                            Files.isDirectory(assets) ? assets : null,
                            TemplateConsumptionMode.defaultFor(id.game()),
                            environment,
                            regions.baseX(),
                            regions.baseZ(),
                            TemplateGeometry.bounds(id.game(), yaml),
                            revision -> apply(plugin, id, live, revision));
            base = manifest.currentRevision();
            config.acceptPublication(base, now);
            return base;
        } finally {
            EphemeralWorldClone.deleteTree(stage);
        }
    }

    /** Only call on private working assets, never on a published revision. */
    static void normalizeMaterialManifest(MapTemplateId id, Path assets, String map)
            throws IOException {
        if (id.game() != GameTypeEnum.BuildMart) return;
        Path material = assets.resolve("material-manifest.yml");
        if (!Files.isRegularFile(material)) return;
        var index = read(material);
        index.set("map", map);
        TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(index);
        index.save(material.toFile());
    }

    static void apply(
            RuntimePlugin plugin,
            MapTemplateId id,
            BaseGameConfig live,
            MapTemplateManifest manifest)
            throws IOException {
        var worlds = plugin.getWorldManager();
        var store = worlds.templates();
        int revision = manifest.currentRevision();
        var manager = plugin.getGameManager().getAreaManager(id.game());
        var runtime = worlds.templateRuntime();
        var previousFile = live.configFile();
        var previousAssets = live.mapAssetsDir().toPath();
        var before = live.captureRuntimeConfiguration();
        var name = live.getAreaName();
        runtime.preserveMountedDefinition(id, live);
        try {
            if (!live.initializeTemplateConfiguration(
                    store.revisionConfigFile(id, revision), store.revisionAssetsDir(id, revision)))
                throw new IOException("Cannot activate template " + id);
            live.setRegistrationName(name);
            manager.refreshMapInstances(id.map());
            runtime.applyPublishedRevision(
                    id,
                    revision,
                    () -> {
                        try {
                            if (manager.getMapConfig(id.map()) == live)
                                manager.refreshMapInstances(id.map());
                            store.pruneUnreferencedRevisions(id, runtime.activeRevisions(id));
                        } catch (IOException e) {
                            plugin.getLogger()
                                    .log(
                                            java.util.logging.Level.WARNING,
                                            "Cannot prune revisions " + id,
                                            e);
                        }
                    });
        } catch (IOException | RuntimeException failure) {
            live.restoreTemplateConfiguration(previousFile, previousAssets, before);
            live.setRegistrationName(name);
            manager.refreshMapInstances(id.map());
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        if (!disposed) {
            evacuate();
            plugin.getWorldManager().clones().disposeEphemeralWorld(worldName());
            disposed = true;
        }
        EphemeralWorldClone.deleteTree(root);
        closed = true;
    }

    private void evacuate() throws IOException {
        var current = plugin.getServer().getWorld(worldName());
        if (current == null) return;
        boolean vetoed = false;
        for (var player : java.util.List.copyOf(current.getPlayers())) {
            var lobby = ink.ziip.championshipscore.core.config.CCConfig.lobbyLocation();
            if (lobby == null || lobby.getWorld() == current || !player.teleport(lobby))
                vetoed = true;
        }
        if (vetoed || !current.getPlayers().isEmpty())
            throw new IOException("Cannot evacuate sandbox");
    }

    int publish(PrepareSession session, boolean stay, java.util.function.BooleanSupplier current)
            throws IOException {
        if (!canSaveMap() || !config.saveOptions()) throw new IOException("Stale editor");
        var clones = plugin.getWorldManager().clones();
        var environment = world.getEnvironment();
        var digest = StudioVerification.mechanisms(world, config);
        boolean success = false;
        try {
            evacuate();
            var source = clones.flushEditor(worldName(), world);
            var candidate = root.resolve("candidate-" + java.util.UUID.randomUUID());
            try {
                EphemeralWorldClone.copyTemplate(source, candidate, false);
                TemplateWorldInspector.normalize(candidate);
                int revision =
                        snapshot(
                                true,
                                candidate,
                                environment,
                                new StudioVerification(session, digest, current));
                success = true;
                return revision;
            } finally {
                EphemeralWorldClone.deleteTree(candidate);
            }
        } finally {
            if (!closed && (stay || !success)) {
                if (plugin.getServer().getWorld(worldName()) == null)
                    world = clones.mount(worldName(), environment);
                world.setAutoSave(false);
            }
        }
    }

    private static BaseGameConfig fresh(RuntimePlugin plugin, MapTemplateId id) {
        String name = id.map();
        return switch (id.game()) {
            case AceRace -> new AceRaceConfig(plugin, name);
            case BattleBox -> new BattleBoxConfig(plugin, name);
            case BuildMart -> new BuildMartConfig(plugin, name);
            case CraftingFeast -> new CraftingFeastConfig(plugin, name);
            case DragonEggCarnival -> new DragonEggCarnivalConfig(plugin, name);
            case Dodgebolt -> new DodgeboltConfig(plugin, name);
            case FrostbiteShowdown -> new FrostbiteConfig(plugin, name);
            case FrostbiteConquest -> new ConquestConfig(plugin, name);
            case HotyCodyDusky -> new HotyCodyDuskyConfig(plugin, name);
            case IAmNotARobot -> new RobotConfig(plugin, name);
            case LaserBox -> new LaserBoxConfig(plugin, name);
            case LaserShowdown -> new LaserShowdownConfig(plugin, name);
            case ParkourTag -> new ParkourTagConfig(plugin, name);
            case ParkourWarrior -> new ParkourWarriorConfig(plugin, name);
            case RiptideRush -> new RiptideRushConfig(plugin, name);
            case SkyWars, SkyBlockle -> new SkyIslandConfig(plugin, id.game(), name);
            case SulfurSoccer -> new SulfurSoccerConfig(plugin, name);
            case TGTTOS -> new TGTTOSConfig(plugin, name);
            case TNTRun -> new TNTRunConfig(plugin, name);
            case Bingo, MineHunt -> throw new IllegalArgumentException("Dynamic world map");
        };
    }
}
