package ink.ziip.championshipscore.core.world.template;

import static ink.ziip.championshipscore.core.world.template.TemplateGeometry.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.template.AnvilGridComposer.ChunkExclusionBox;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest.Bounds;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Offline only. Discovery always includes previously migrated siblings in the split plan. */
public final class MapTemplateMigrator {
    private static final Set<GameTypeEnum> SNAPSHOTS =
            EnumSet.of(
                    GameTypeEnum.SkyWars,
                    GameTypeEnum.SkyBlockle,
                    GameTypeEnum.DragonEggCarnival,
                    GameTypeEnum.Dodgebolt,
                    GameTypeEnum.FrostbiteConquest,
                    GameTypeEnum.FrostbiteFrenzy,
                    GameTypeEnum.RiptideRush,
                    GameTypeEnum.SulfurSoccer);

    private record Source(
            MapTemplateId id,
            String displayName,
            YamlConfiguration config,
            Path world,
            Bounds bounds,
            boolean published,
            boolean dirty) {}

    private final Path data, dimensions;
    private final boolean dry, skip;
    private final MapTemplateStore store;
    private final List<Source> maps = new ArrayList<>();
    private int errors, skipped;

    private MapTemplateMigrator(Path data, Path dimensions, boolean dry, boolean skip) {
        this.data = data;
        this.dimensions = dimensions;
        this.dry = dry;
        this.skip = skip;
        store = new MapTemplateStore(data);
    }

    public static void main(String[] args) throws Exception {
        if (run(args) != 0) throw new IOException("Map migration failed, see audit report");
    }

    static int run(String... args) throws IOException {
        Path data = null, dimensions = null;
        boolean dry = false, skip = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--data-dir" -> data = Path.of(args[++i]).toRealPath();
                case "--dimensions-dir" -> dimensions = Path.of(args[++i]).toRealPath();
                case "--dry-run" -> dry = true;
                case "--skip-existing" -> skip = true;
                default -> throw new IllegalArgumentException("Unknown flag " + args[i]);
            }
        }
        if (data == null
                || dimensions == null
                || !Files.isDirectory(data)
                || !Files.isDirectory(dimensions))
            throw new IllegalArgumentException(
                    "Expected --data-dir PATH --dimensions-dir PATH [--dry-run] [--skip-existing]");
        return new MapTemplateMigrator(data, dimensions, dry, skip).migrate();
    }

    private int migrate() throws IOException {
        for (var game : GameTypeEnum.values()) {
            if (!TemplateConsumptionMode.isTemplateManaged(game)) continue;
            Path dir = data.resolve(MapTemplateId.gameDirectory(game));
            if (game == GameTypeEnum.BuildMart
                    || game == GameTypeEnum.CraftingFeast
                    || game == GameTypeEnum.IAmNotARobot) dir = dir.resolve("areas");
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) continue;
            try (var files = Files.list(dir)) {
                for (Path file :
                        files.filter(p -> p.getFileName().toString().endsWith(".yml"))
                                .sorted()
                                .toList()) {
                    try {
                        discover(game, file);
                    } catch (Exception e) {
                        error(file, e);
                    }
                }
            }
        }
        Path lesson = lookup(dimensions, "riptide_introduction");
        if (lesson != null)
            maps.add(
                    new Source(
                            MapTemplateId.system(GameTypeEnum.RiptideRush, "_introduction"),
                            "_introduction",
                            null,
                            lesson,
                            null,
                            true,
                            false));
        // Complete the read-only preflight before installing any template.
        for (Source map : maps) {
            try {
                process(map, false);
            } catch (Exception e) {
                error(map.id(), e);
            }
        }
        if (!dry && errors == 0) {
            for (Source map : maps) {
                try {
                    process(map, true);
                } catch (Exception e) {
                    error(map.id(), e);
                }
            }
        }
        System.out.printf(
                "SUMMARY dry-run=%s discovered=%d skipped=%d errors=%d%n",
                dry, maps.size(), skipped, errors);
        return errors;
    }

    private void error(Object map, Exception failure) {
        errors++;
        System.out.printf("ERROR map=%s reason=%s%n", map, failure);
    }

    private static Path lookup(Path dir, String name) throws IOException {
        if (name.isBlank()
                || name.equals(".")
                || name.equals("..")
                || name.contains("/")
                || name.contains("\\")
                || EphemeralWorldClone.reserved(name))
            throw new IOException("Invalid source name " + name);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return null;
        Path direct = dir.resolve(name);
        if (Files.isDirectory(direct, NOFOLLOW_LINKS)) return direct;
        try (var paths = Files.list(dir)) {
            var matches =
                    paths.filter(
                                    p ->
                                            p.getFileName().toString().equalsIgnoreCase(name)
                                                    && Files.isDirectory(p, NOFOLLOW_LINKS))
                            .toList();
            if (matches.size() > 1) throw new IOException("Ambiguous world " + name);
            return matches.isEmpty() ? null : matches.getFirst();
        }
    }

    private void discover(GameTypeEnum game, Path file) throws Exception {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("Invalid map file");
        var yaml = new YamlConfiguration();
        yaml.load(file.toFile());
        String filename = file.getFileName().toString();
        var id = new MapTemplateId(game, filename.substring(0, filename.length() - 4));
        boolean published = yaml.getBoolean("prepare.published"),
                dirty = yaml.getBoolean("prepare.dirty");
        String name = yaml.getString("world-name", "");
        Path source =
                published && !dirty && SNAPSHOTS.contains(game)
                        ? lookup(PluginPaths.of(data).legacyMapsDir(), name)
                        : null;
        if (source == null && !name.isBlank()) source = lookup(dimensions, name);
        if (source == null) {
            if (published) throw new IOException("Unresolved published world " + name);
            System.out.printf("SKIP unbound=%s world=%s%n", id, name);
            skipped++;
            return;
        }
        maps.add(
                new Source(
                        id,
                        yaml.getString("name", id.map()),
                        yaml,
                        source,
                        bounds(game, yaml),
                        published,
                        dirty));
    }

    private void process(Source map, boolean write) throws IOException {
        var id = map.id();
        var siblings =
                maps.stream()
                        .filter(other -> other != map && other.world().equals(map.world()))
                        .toList();
        ChunkExclusionBox box = null;
        List<ChunkExclusionBox> exclusions = new ArrayList<>();
        if (!siblings.isEmpty()) {
            if (map.bounds() == null)
                throw new IOException("Missing authored bounds for shared world");
            box = chunks(map.bounds(), 16);
            var protectedBox = chunks(map.bounds(), 2);
            for (var sibling : siblings) {
                if (sibling.bounds() == null)
                    throw new IOException("Missing sibling bounds " + sibling.id());
                var inner = chunks(sibling.bounds(), 0);
                if (intersects(box, inner) && !intersects(protectedBox, inner))
                    exclusions.add(inner);
            }
        }
        boolean exists = store.hasPublishedRevision(id) || store.hasDraft(id);
        if (!write) {
            var scan = regions(map.world(), box, exclusions);
            if (exists && skip) skipped++;
            System.out.printf(
                    "%s game=%s map=%s published=%s dirty=%s source=%s bounds=%s chunks=%s"
                            + " exclusions=%s regions=%d base=(%d,%d)%n",
                    exists && skip ? "SKIP" : "AUDIT",
                    id.gameSlug(),
                    id.map(),
                    map.published(),
                    map.dirty(),
                    map.world(),
                    map.bounds(),
                    box,
                    exclusions,
                    scan.count(),
                    scan.baseX(),
                    scan.baseZ());
            return;
        }
        if (exists && skip) return;
        Path stage = Files.createTempDirectory(data, ".map-migration-");
        try {
            Path source = map.world();
            if (box != null) {
                source = stage.resolve("world");
                AnvilGridComposer.extractRegionBox(
                        map.world(),
                        source,
                        box.minChunkX(),
                        box.maxChunkX(),
                        box.minChunkZ(),
                        box.maxChunkZ(),
                        exclusions);
            }
            var scan = regions(source);
            Path assets = stage.resolve("assets");
            TemplateAssets.capture(data, id, map.displayName(), assets);
            Path output = null;
            if (map.config() != null) {
                output = stage.resolve("map.yml");
                TemplateConfigNormalizer.normalizeMapYaml(
                        id.game(), map.config(), store.nextRevision(id));
                map.config().save(output.toFile());
            }
            Path material = assets.resolve("material-manifest.yml");
            if (id.game() == GameTypeEnum.BuildMart && Files.isRegularFile(material)) {
                var index = new YamlConfiguration();
                try {
                    index.load(material.toFile());
                } catch (org.bukkit.configuration.InvalidConfigurationException e) {
                    throw new IOException("Invalid BuildMart material manifest", e);
                }
                if (TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(index))
                    index.save(material.toFile());
            }
            var manifest =
                    store.publishRevision(
                            id,
                            source,
                            output,
                            assets,
                            map.config() == null
                                    ? TemplateConsumptionMode.NON_CONSUMABLE
                                    : TemplateConsumptionMode.defaultFor(id.game()),
                            environment(id.game()),
                            scan.baseX(),
                            scan.baseZ(),
                            map.bounds());
            System.out.printf(
                    "PUBLISHED game=%s map=%s revision=%d regions=%d base=(%d,%d)%n",
                    id.gameSlug(),
                    id.map(),
                    manifest.currentRevision(),
                    scan.count(),
                    scan.baseX(),
                    scan.baseZ());
        } finally {
            EphemeralWorldClone.deleteTree(stage);
        }
    }
}
