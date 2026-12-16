package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Offline, explicit maintenance only. Never invoked by plugin startup or Map Studio. */
public final class PluginConfigLocationMigrator {
    private PluginConfigLocationMigrator() {}

    public record Result(int checked, int changed, int coordinates) {}

    private enum Kind {
        LOBBY,
        BINGO,
        LOCAL
    }

    private static final String LOBBY = "lobby.location";

    public static void main(String[] args) {
        if (args.length != 2 || !Set.of("--dry-run", "--apply").contains(args[0]))
            throw new IllegalArgumentException("Usage: (--dry-run | --apply) <plugin directory>");
        try {
            System.out.println(migrate(Path.of(args[1]), args[0].equals("--dry-run")));
        } catch (IOException failure) {
            // YAML parser exceptions can include the contents of unrelated settings.
            System.err.println(failure.getMessage());
            System.exit(1);
        }
    }

    public static Result migrate(Path root, boolean dryRun) throws IOException {
        var paths = PluginPaths.of(root);
        if (!Files.isDirectory(root)) throw new IOException("Missing plugin directory");
        Map<Path, Kind> files = new LinkedHashMap<>();
        files.put(paths.configFile(), Kind.LOBBY);
        files.put(paths.riptideIntroductionFile(), Kind.LOCAL);
        if (Files.isDirectory(paths.bingoAreasDir())) {
            try (var areas = Files.newDirectoryStream(paths.bingoAreasDir(), "*.yml")) {
                for (var area : areas) files.put(area, Kind.BINGO);
            }
        }
        var templates = paths.templatesDir();
        if (Files.isDirectory(templates)) {
            try (var stream = Files.walk(templates, 5)) {
                stream.filter(
                                file ->
                                        templates
                                                .relativize(file)
                                                .toString()
                                                .replace('\\', '/')
                                                .matches(
                                                        "[^/]+/[^/]+/(draft|revisions/rev_[0-9]+)/map\\.yml"))
                        .forEach(file -> files.put(file, Kind.LOCAL));
            }
        }
        var changes = new LinkedHashMap<Path, String>();
        int checked = 0, coordinates = 0;
        for (var entry : files.entrySet()) {
            Path file = entry.getKey();
            if (Files.notExists(file)) continue;
            try {
                for (Path p = file; p != null; p = p.getParent())
                    if (Files.isSymbolicLink(p)) throw new IOException("Linked configuration");
                String input = Files.readString(file);
                var yaml = parse(input);
                Kind kind = entry.getValue();
                String output;
                if (kind == Kind.LOBBY) output = patchLobby(input, yaml);
                else {
                    boolean changed =
                            TemplateConfigNormalizer.normalizeCoordinates(
                                    yaml, kind == Kind.BINGO ? GameTypeEnum.Bingo : null);
                    output = changed ? yaml.saveToString() : input;
                }
                var result = parse(output);
                if (kind == Kind.LOBBY)
                    coordinates += verify(LOBBY, yaml.get(LOBBY), result.get(LOBBY), kind);
                else coordinates += verify("", parse(input), result, kind);
                if (!input.equals(output)) changes.put(file, output);
                checked++;
            } catch (Exception failure) {
                throw new IOException(
                        "Location migration failed for " + root.relativize(file), failure);
            }
        }
        if (!dryRun)
            for (var change : changes.entrySet())
                ConfigUpgrade.replace(change.getKey(), change.getValue());
        return new Result(checked, changes.size(), coordinates);
    }

    private static YamlConfiguration parse(String yaml) throws Exception {
        var result = new YamlConfiguration();
        result.loadFromString(yaml);
        return result;
    }

    // Edit only scalar spans. This keeps comments (even inside the point), CRLFs, quoting
    // and every byte of the other server settings out of the YAML emitter.
    private static String patchLobby(String text, YamlConfiguration yaml) {
        var point = LocationConfig.lobby(yaml.get(LOBBY));
        if (point == null) throw new IllegalArgumentException("Missing lobby");
        var fields = LocationConfig.toMap(point);
        var parser = new Yaml();
        Node node = parser.compose(new StringReader(text));
        for (String key : LOBBY.split("\\.")) {
            node =
                    ((MappingNode) node)
                            .getValue().stream()
                                    .filter(
                                            row ->
                                                    ((ScalarNode) row.getKeyNode())
                                                            .getValue()
                                                            .equals(key))
                                    .findFirst()
                                    .orElseThrow()
                                    .getValueNode();
        }
        List<String> entries =
                fields.entrySet().stream()
                        .map(e -> e.getKey() + ": " + parser.dump(e.getValue()).strip())
                        .toList();
        StringBuilder output = new StringBuilder(text);
        if (node instanceof ScalarNode)
            replace(output, text, node, "{" + String.join(", ", entries) + "}");
        else {
            var mapping = (MappingNode) node;
            var rows = mapping.getValue();
            String separator =
                    mapping.getFlowStyle() == org.yaml.snakeyaml.DumperOptions.FlowStyle.FLOW
                            ? ", "
                            : (text.contains("\r\n") ? "\r\n" : "\n")
                                    + " ".repeat(node.getStartMark().getColumn());
            for (int i = rows.size() - 1; i >= 0; i--) {
                String field = entries.get(i);
                int split = field.indexOf(": ");
                String value = field.substring(split + 2);
                if (i == rows.size() - 1)
                    for (int j = rows.size(); j < entries.size(); j++)
                        value += separator + entries.get(j);
                var row = rows.get(i);
                replace(output, text, row.getValueNode(), value);
                replace(output, text, row.getKeyNode(), field.substring(0, split));
            }
        }
        return output.toString();
    }

    private static void replace(StringBuilder output, String input, Node node, String replacement) {
        if (!(node instanceof ScalarNode)) throw new IllegalArgumentException("Expected scalar");
        output.replace(
                input.offsetByCodePoints(0, node.getStartMark().getIndex()),
                input.offsetByCodePoints(0, node.getEndMark().getIndex()),
                replacement);
    }

    // Compare by path and list index after reloading the actual emitted YAML.
    private static int verify(String path, Object before, Object after, Kind kind) {
        if (before instanceof ConfigurationSection section) before = section.getValues(false);
        if (after instanceof ConfigurationSection section) after = section.getValues(false);
        if (kind == Kind.LOBBY
                || before instanceof Vector
                || before instanceof Map<?, ?> map && TemplateConfigNormalizer.coordinateMap(map)
                || before instanceof String text
                        && TemplateConfigNormalizer.coordinateString(path, text)) {
            if (!(after instanceof Map<?, ?> saved)) throw new IllegalArgumentException(path);
            boolean oriented = TemplateConfigNormalizer.oriented(path, before);
            var a = VectorConfig.read(before);
            var b = VectorConfig.read(after);
            if (Math.abs(a.getX() - b.getX()) > 0.0001
                    || Math.abs(a.getY() - b.getY()) > 0.0001
                    || Math.abs(a.getZ() - b.getZ()) > 0.0001)
                throw new IllegalArgumentException(path);
            List<String> keys = List.of("x", "y", "z");
            if (oriented) {
                var old =
                        kind == Kind.LOBBY
                                ? LocationConfig.lobby(before)
                                : ConfiguredLocation.read(before);
                var point = ConfiguredLocation.read(after);
                if (Math.abs(old.yaw() - point.yaw()) > 0.01
                        || Math.abs(old.pitch() - point.pitch()) > 0.01
                        || !Objects.equals(kind == Kind.LOCAL ? null : old.world(), point.world()))
                    throw new IllegalArgumentException(path);
                keys =
                        point.world() == null
                                ? List.of("x", "y", "z", "yaw", "pitch")
                                : List.of("world", "x", "y", "z", "yaw", "pitch");
            }
            if (!keys.equals(new ArrayList<>(saved.keySet())))
                throw new IllegalArgumentException(path);
            return 1;
        }
        if ((TemplateConfigNormalizer.locationPath(path)
                        || TemplateConfigNormalizer.blockPath(path))
                && !(before instanceof List<?>)
                && !(before instanceof Map<?, ?>)) throw new IllegalArgumentException(path);
        int count = 0;
        if (before instanceof Map<?, ?> left
                && after instanceof Map<?, ?> right
                && left.keySet().equals(right.keySet())) {
            for (var key : left.keySet())
                count +=
                        verify(
                                path.isEmpty() ? key.toString() : path + "." + key,
                                left.get(key),
                                right.get(key),
                                kind);
        } else if (before instanceof List<?> left
                && after instanceof List<?> right
                && left.size() == right.size()) {
            for (int i = 0; i < left.size(); i++)
                count += verify(path, left.get(i), right.get(i), kind);
        } else if ((path.equals("player-spawn-yaw") || path.equals("player-spawn-pitch"))
                && before instanceof Number a
                && after instanceof Number b) {
            if (Math.abs(a.doubleValue() - b.doubleValue()) > 0.01)
                throw new IllegalArgumentException(path);
        } else if (!Objects.equals(before, after)) throw new IllegalArgumentException(path);
        return count;
    }
}
