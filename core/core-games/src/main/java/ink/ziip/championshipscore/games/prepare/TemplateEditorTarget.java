package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.core.world.template.MapTemplateStore.readYaml;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.template.*;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore.DraftOrigin;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;

final class TemplateEditorTarget implements SetupTarget, AutoCloseable {
    private final RuntimePlugin plugin;
    private final MapTemplateId id;
    final GameActivation game;
    private final BaseGameConfig config;
    private final TemplateWorkspace workspace;
    private final boolean starter;
    private boolean closed;

    TemplateEditorTarget(
            TemplateWorkspace workspace,
            GameActivation game,
            BaseGameConfig config,
            boolean starter) {
        this.workspace = workspace;
        this.plugin = workspace.plugin;
        this.id = workspace.id;
        this.game = game;
        this.config = config;
        this.starter = starter;
    }

    static TemplateEditorTarget open(
            RuntimePlugin plugin, MapTemplateId id, BaseGameConfig live, TemplateSource source)
            throws IOException {
        var workspace = TemplateWorkspace.open(plugin, id, source);
        try {
            var game = new GameActivation(plugin, id, live);
            var editor = prepare(workspace, game);
            if (editor.starter) buildPlatform(workspace.world, editor.config);
            return editor;
        } catch (IOException | RuntimeException failure) {
            workspace.close();
            throw failure;
        }
    }

    static TemplateEditorTarget prepare(TemplateWorkspace workspace, GameActivation game)
            throws IOException {
        var yaml = readYaml(workspace.document);
        TemplateConfigNormalizer.normalizeMapYaml(workspace.id.game(), yaml, null);
        yaml.set("name", game.live().getAreaName());
        yaml.set("prepare.published", false);
        yaml.set("prepare.dirty", true);
        yaml.set("prepare.revision", workspace.base);
        yaml.save(workspace.document.toFile());
        var config = game.load(workspace.document, workspace.assets);
        config.bindActiveRuntimeWorld(workspace.name);
        boolean blank =
                workspace.base == 0 && !hasTerrain(workspace.world.getWorldFolder().toPath());
        return new TemplateEditorTarget(workspace, game, config, blank);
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
        var files = TemplateSource.editor(store, source);
        var yaml = readYaml(files.document());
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
            TemplateAssets.copyAssets(files.assets(), assets);
            TemplateWorkspace.normalizeMaterialManifest(target, assets, target.map());
            var world = files.worldOrEmpty(stage);
            if (!manager.addArea(target.map(), "")) throw new IOException("Cannot register clone");
            try {
                store.saveDraft(
                        target,
                        world,
                        file,
                        Files.isDirectory(assets) ? assets : null,
                        0,
                        DraftOrigin.HUMAN);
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
        return workspace.name;
    }

    boolean hasStarterPlatform() {
        return starter;
    }

    boolean owns(World target) {
        return workspace.world == target;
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
                && plugin.getServer().getWorld(worldName()) == workspace.world
                && plugin.getGameManager().getAreaManager(id.game()).getMapConfig(name())
                        == game.live();
    }

    @Override
    public CompletableFuture<Boolean> saveMap(World.Environment environment) {
        // Snapshot flows finish any generation before the session manager flushes this world.
        return CompletableFuture.completedFuture(canSaveMap());
    }

    int saveDraft() throws IOException {
        if (!canSaveMap() || !config.saveOptions())
            throw new IOException("Stale editor or invalid config");
        workspace.world.save(true);
        workspace.saveDraft(workspace.world.getWorldFolder().toPath(), DraftOrigin.HUMAN);
        return workspace.base;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        evacuate();
        workspace.close();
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

    int publish(StudioVerification verification, boolean stay) throws IOException {
        if (!canSaveMap() || !config.saveOptions()) throw new IOException("Stale editor");
        var clones = plugin.getWorldManager().clones();
        var world = workspace.world;
        var environment = world.getEnvironment();
        boolean success = false;
        try {
            evacuate();
            var source = clones.flushEditor(worldName(), world);
            var candidate = workspace.root.resolve("candidate-" + java.util.UUID.randomUUID());
            try {
                EphemeralWorldClone.copyTemplate(source, candidate, false);
                TemplateWorldInspector.normalize(candidate);
                var snapshot = workspace.snapshot(candidate, true);
                verification.verify(game, snapshot, environment);
                game.checkCurrent();
                var manifest =
                        workspace.publish(
                                snapshot,
                                environment,
                                TemplateConsumptionMode.defaultFor(id.game()),
                                game);
                config.acceptPublication(manifest.currentRevision(), manifest.publishedAt());
                success = true;
                return manifest.currentRevision();
            } finally {
                EphemeralWorldClone.deleteTree(candidate);
            }
        } finally {
            if (!closed && (stay || !success)) {
                if (plugin.getServer().getWorld(worldName()) == null)
                    workspace.world = clones.mount(worldName(), environment);
                workspace.world.setAutoSave(false);
            }
        }
    }
}
