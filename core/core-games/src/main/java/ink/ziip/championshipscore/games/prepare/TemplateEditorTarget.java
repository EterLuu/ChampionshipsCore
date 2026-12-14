package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.MapWorldReferences;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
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

import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;

/**
 * Owns one disposable dimension and a separate plugin-shaped tree for all config and asset writes.
 */
final class TemplateEditorTarget implements SetupTarget, AutoCloseable {
    private final RuntimePlugin plugin;
    private final MapTemplateId id;
    private final MapTemplateStore store;
    private final BaseGameConfig live, config;
    private final Path root;
    private final World world;
    private final int base;
    private boolean closed;

    private TemplateEditorTarget(
            RuntimePlugin plugin,
            MapTemplateId id,
            BaseGameConfig live,
            BaseGameConfig config,
            Path root,
            World world,
            int base) {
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
        var worlds = plugin.getWorldManager();
        var store = worlds.templates();
        var manifest = store.readManifest(id).orElse(null);
        int revision = manifest == null ? 0 : manifest.currentRevision();
        Path root = Files.createTempDirectory(plugin.getFolder(), ".edit-");
        boolean staged = false, success = false;
        try {
            Path source, document, assets;
            if (store.hasDraft(id)) {
                var draft = store.draftDir(id);
                source = draft.resolve("world");
                document = draft.resolve("map.yml");
                assets = draft.resolve("assets");
            } else if (revision > 0) {
                source = store.revisionWorldDir(id, revision);
                document = store.revisionConfigFile(id, revision);
                assets = store.revisionAssetsDir(id, revision);
            } else {
                if (!live.getConfiguredWorld().isBlank())
                    throw new IOException("Cannot replace an existing map with a void world");
                source = Files.createDirectory(root.resolve("void"));
                document = plugin.getFolder().resolve(live.getFileName());
                assets = root.resolve("empty");
            }
            var config = fresh(plugin, id);
            Path working = root.resolve(config.getFileName());
            Files.createDirectories(working.getParent());
            var yaml = read(document);
            bind(yaml, id.editWorldName());
            yaml.set("name", live.getAreaName());
            yaml.set("prepare.published", false);
            yaml.set("prepare.dirty", true);
            yaml.save(working.toFile());
            TemplateAssets.install(assets, id, live.getAreaName(), root);
            config.initializeEditor(root);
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
            var result = new TemplateEditorTarget(plugin, id, live, config, root, world, revision);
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

    static void bind(YamlConfiguration yaml, String name) {
        String old = yaml.getString("world-name", "");
        if (!old.isBlank() && !old.equals(name))
            MapWorldReferences.rewriteWorldReferences(yaml, old, name);
        yaml.set("world-name", name);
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
        return id.editWorldName();
    }

    @Override
    public boolean bindWorld(World target) {
        return target == world;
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

    int persist(boolean publish) throws IOException {
        if (!canSaveMap() || !config.saveOptions())
            throw new IOException("Stale editor or invalid config");
        world.save();
        Path source = world.getWorldFolder().toPath();
        Path file = root.resolve(config.getFileName());
        Path stage = Files.createTempDirectory(root, "snapshot-");
        try {
            Path assets = stage.resolve("assets");
            TemplateAssets.capture(root, id, config.getAreaName(), assets);
            if (!publish) {
                store.saveDraft(id, source, file, assets, base);
                return base;
            }
            var yaml = read(file);
            String metadata = live.getConfiguredWorld();
            if (metadata.isBlank() || EphemeralWorldClone.reserved(metadata))
                metadata = id.gameSlug() + "_" + id.mapSlug();
            bind(yaml, metadata);
            yaml.set("prepare.published", true);
            yaml.set("prepare.dirty", false);
            yaml.set("prepare.published-at", System.currentTimeMillis());
            yaml.set("prepare.revision", store.nextRevision(id));
            Path output = stage.resolve("map.yml");
            yaml.save(output.toFile());
            if (id.game() == GameTypeEnum.BuildMart) {
                Path material = assets.resolve("material-manifest.yml");
                if (Files.isRegularFile(material)) {
                    var index = read(material);
                    index.set("map", live.getAreaName());
                    index.set("world", metadata);
                    index.save(material.toFile());
                }
            }
            var check = fresh(plugin, id);
            Path validation = stage.resolve(check.getFileName());
            Files.createDirectories(validation.getParent());
            Files.copy(output, validation);
            check.initializeEditor(stage);
            var regions = TemplateGeometry.regions(source);
            var manifest =
                    store.publishRevision(
                            id,
                            source,
                            output,
                            assets,
                            TemplateConsumptionMode.defaultFor(id.game()),
                            world.getEnvironment(),
                            regions.baseX(),
                            regions.baseZ(),
                            TemplateGeometry.bounds(id.game(), yaml),
                            revision -> apply(plugin, id, live, revision));
            return manifest.currentRevision();
        } finally {
            EphemeralWorldClone.deleteTree(stage);
        }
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
        var yaml = read(store.revisionConfigFile(id, revision));
        // The revision may predate a map rename. Registration identity is owned by the manager.
        yaml.set("name", live.getAreaName());
        String before = live.captureRuntimeConfiguration();
        var manager = plugin.getGameManager().getAreaManager(id.game());
        var runtime = worlds.templateRuntime();
        Path backup = Files.createTempDirectory(plugin.getFolder(), ".apply-");
        try {
            TemplateAssets.capture(plugin.getFolder(), id, live.getAreaName(), backup);
            try {
                runtime.preserveMountedDefinition(id, live);
                live.restoreRuntimeConfiguration(yaml.saveToString());
                live.saveRuntimeConfiguration();
                TemplateAssets.install(
                        store.revisionAssetsDir(id, revision),
                        id,
                        live.getAreaName(),
                        plugin.getFolder());
                if (live instanceof BuildMartConfig build) {
                    Path file = build.getMaterialManifestFile().toPath();
                    if (Files.isRegularFile(file)) {
                        var index = read(file);
                        index.set("map", live.getAreaName());
                        index.set("world", live.getConfiguredWorld());
                        index.save(file.toFile());
                    }
                }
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
                live.restoreRuntimeConfiguration(before);
                live.saveRuntimeConfiguration();
                TemplateAssets.install(backup, id, live.getAreaName(), plugin.getFolder());
                manager.refreshMapInstances(id.map());
                throw failure;
            }
        } finally {
            EphemeralWorldClone.deleteTree(backup);
        }
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            plugin.getWorldManager().clones().disposeEphemeralWorld(worldName());
        } finally {
            EphemeralWorldClone.deleteTree(root);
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
            case FrostbiteFrenzy -> new FrostbiteConfig(plugin, name);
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
            case Bingo -> throw new IllegalArgumentException("Remote map");
        };
    }
}
