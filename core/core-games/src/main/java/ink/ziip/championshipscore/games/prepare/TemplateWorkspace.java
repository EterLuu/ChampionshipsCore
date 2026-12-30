package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.core.world.template.MapTemplateStore.readYaml;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.template.*;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.World;

import java.io.IOException;
import java.nio.file.*;

/** A private world and its matching configuration and assets. */
final class TemplateWorkspace implements AutoCloseable {
    final RuntimePlugin plugin;
    final MapTemplateId id;
    final Path root;
    final Path document;
    final Path assets;
    final String name;
    private final MapTemplateStore store;
    World world;
    int base;
    private boolean disposed;

    TemplateWorkspace(RuntimePlugin plugin, MapTemplateId id, Path root, World world, int base) {
        this.plugin = plugin;
        this.id = id;
        this.root = root;
        this.world = world;
        this.name = world.getName();
        this.base = base;
        this.store = plugin.getWorldManager().templates();
        document = root.resolve("map.yml");
        assets = root.resolve("assets");
    }

    static TemplateWorkspace open(RuntimePlugin plugin, MapTemplateId id, TemplateSource source)
            throws IOException {
        var worlds = plugin.getWorldManager();
        var manifest = worlds.templates().readManifest(id).orElse(null);
        var root =
                Files.createTempDirectory(
                        Files.createDirectories(plugin.paths().stateDir()), ".edit-");
        boolean staged = false;
        try {
            EphemeralWorldClone.copyWritableFile(source.document(), root.resolve("map.yml"));
            TemplateAssets.copyAssets(source.assets(), root.resolve("assets"));
            worlds.clones().stageEdit(source.worldOrEmpty(root), id).join();
            staged = true;
            var world =
                    worlds.clones()
                            .mount(
                                    id.editWorldName(),
                                    manifest == null
                                            ? TemplateGeometry.environment(id.game())
                                            : manifest.environment());
            world.setAutoSave(false);
            return new TemplateWorkspace(
                    plugin, id, root, world, manifest == null ? 0 : manifest.currentRevision());
        } catch (IOException | RuntimeException failure) {
            try {
                if (staged) worlds.clones().disposeEphemeralWorld(id.editWorldName());
            } finally {
                EphemeralWorldClone.deleteTree(root);
            }
            throw failure;
        }
    }

    void checkCurrent() throws IOException {
        if (disposed
                || store.readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0)
                        != base) throw new IOException("Superseded template " + id);
    }

    TemplateSource snapshot(Path source, boolean publish) throws IOException {
        checkCurrent();
        var yaml = readYaml(document);
        TemplateConfigNormalizer.normalizeMapYaml(id.game(), yaml, null);
        yaml.set("prepare.revision", publish ? store.nextRevision(id) : base);
        yaml.set("prepare.published", publish);
        yaml.set("prepare.dirty", !publish);
        yaml.set("prepare.published-at", publish ? System.currentTimeMillis() : null);
        Path output = root.resolve(publish ? "published.yml" : "draft.yml");
        yaml.save(output.toFile());
        normalizeMaterialManifest(id, assets, yaml.getString("name"));
        return new TemplateSource(output, assets, source);
    }

    void saveDraft(Path source, MapTemplateStore.DraftOrigin origin) throws IOException {
        var draft = snapshot(source, false);
        store.saveDraft(
                id,
                draft.world(),
                draft.document(),
                Files.isDirectory(assets) ? assets : null,
                base,
                origin);
    }

    MapTemplateManifest publish(
            TemplateSource snapshot,
            World.Environment environment,
            TemplateConsumptionMode mode,
            MapTemplateStore.Activation activation)
            throws IOException {
        checkCurrent();
        var regions = TemplateGeometry.regions(snapshot.world());
        var yaml = readYaml(snapshot.document());
        var manifest =
                store.publishRevision(
                        id,
                        snapshot.world(),
                        snapshot.document(),
                        Files.isDirectory(snapshot.assets()) ? snapshot.assets() : null,
                        mode,
                        environment,
                        regions.baseX(),
                        regions.baseZ(),
                        TemplateGeometry.bounds(id.game(), yaml),
                        activation);
        base = manifest.currentRevision();
        return manifest;
    }

    static void normalizeMaterialManifest(MapTemplateId id, Path assets, String map)
            throws IOException {
        if (id.game() != GameTypeEnum.BuildMart) return;
        Path material = assets.resolve("material-manifest.yml");
        if (!Files.isRegularFile(material)) return;
        var index = readYaml(material);
        index.set("map", map);
        TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(index);
        index.save(material.toFile());
    }

    @Override
    public void close() throws IOException {
        try {
            if (!disposed) {
                plugin.getWorldManager().clones().disposeEphemeralWorld(name);
                disposed = true;
            }
        } finally {
            if (Files.exists(root)) EphemeralWorldClone.deleteTree(root);
        }
    }
}
