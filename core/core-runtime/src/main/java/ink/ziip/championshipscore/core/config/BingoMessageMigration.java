package ink.ziip.championshipscore.core.config;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Copy the effective v2 locale into the canonical catalog before retiring the old directory. */
final class BingoMessageMigration {
    private BingoMessageMigration() {}

    private static final Pattern POSITIONAL = Pattern.compile("\\{([0-9]{1,8})}");
    private static final Pattern TASK_EXTENSION =
            Pattern.compile(
                    "games[.]Bingo[.]task[.](?:family|event|effect)(?:[.][a-z][a-z0-9]*(?:-[a-z0-9]+)*)+(?<![0-9])");
    private static final List<String> SECTIONS =
            List.of(
                    "admin.world.managed-protected-delete",
                    "admin.world.managed-protected-rename",
                    "games.Bingo.",
                    "server.worker.",
                    "spectator.teleport.",
                    "spectator.speed.",
                    "spectator.flight-speed");

    private static final List<String> RETIRED =
            List.of(
                    "admin.world.bingo-environment-required",
                    "admin.world.bingo-protected-delete",
                    "admin.world.bingo-protected-rename",
                    "logs.games.Bingo.world-load",
                    "logs.server.world.bingo-load",
                    "logs.studio.rename.config-restore-failed",
                    "logs.transport.bingo",
                    "studio.rename.source-file-missing",
                    "studio.rename.target-config-exists",
                    "studio.rename.target-file-exists");

    static void migrate(PluginPaths paths, YamlConfiguration catalog) throws IOException {
        var directory = paths.bingoDir().resolve("lang");
        var file = paths.messageFile();
        check(directory);
        check(file);
        boolean legacy = Files.exists(directory, NOFOLLOW_LINKS);
        boolean existing = Files.exists(file, NOFOLLOW_LINKS);
        if (!legacy && !existing) return;

        var languages = new LinkedHashMap<String, YamlConfiguration>();
        var retired = new ArrayList<Path>();
        if (legacy) {
            try (var entries = Files.newDirectoryStream(directory)) {
                for (var source : entries) {
                    String name = source.getFileName().toString();
                    if (!Files.isRegularFile(source, NOFOLLOW_LINKS) || !name.endsWith(".yml"))
                        throw new IOException(
                                "Unexpected file in retired language directory: " + source);
                    languages.put(name.substring(0, name.length() - 4), read(source));
                    retired.add(source);
                }
            }
        }

        var defaults = PluginLayoutMigrator.bundled("message.yml");
        var output = existing ? read(file) : PluginLayoutMigrator.bundled("message.yml");
        if (!legacy
                && !output.isConfigurationSection("games")
                && !output.isConfigurationSection("admin.world")
                && RETIRED.stream().noneMatch(output::contains)) return;
        var selected = catalog.getString("games.Bingo.rules.locale", "zh_CN");
        var merged = new LinkedHashMap<String, Object>();
        for (var locale :
                List.of(selected, selected.equalsIgnoreCase("zh_CN") ? "en_US" : "zh_CN")) {
            var language = languages.get(locale);
            if (language == null) continue;
            for (String key : language.getKeys(true)) {
                if (language.isConfigurationSection(key) || key.startsWith("dont-edit-this."))
                    continue;
                String path = MessageService.messagePath(key);
                if (defaults.isConfigurationSection(path)
                        || (!defaults.contains(path) && !TASK_EXTENSION.matcher(path).matches()))
                    continue;
                var raw = language.get(key);
                if (raw instanceof String value) merged.putIfAbsent(path, normalize(value));
                else if (raw instanceof List<?> lines
                        && defaults.isList(path)
                        && lines.stream().allMatch(String.class::isInstance))
                    merged.putIfAbsent(
                            path,
                            lines.stream()
                                    .map(String.class::cast)
                                    .map(BingoMessageMigration::normalize)
                                    .toList());
                else throw new IOException("Invalid retired language value: " + key);
            }
        }
        boolean changed = !existing;
        var keys = new LinkedHashSet<>(defaults.getKeys(true));
        keys.addAll(merged.keySet());
        for (String path : keys) {
            if (defaults.isConfigurationSection(path)
                    || SECTIONS.stream().noneMatch(path::startsWith)) continue;
            if (existing && output.contains(path)) continue;
            for (int i = path.indexOf('.'); i >= 0; i = path.indexOf('.', i + 1)) {
                String section = path.substring(0, i);
                if (output.contains(section) && !output.isConfigurationSection(section))
                    throw new IOException("Expected message section " + section);
            }
            output.set(path, merged.getOrDefault(path, defaults.get(path)));
            changed = true;
        }
        for (String path : RETIRED) {
            if (!output.contains(path)) continue;
            output.set(path, null);
            changed = true;
            for (int dot = path.lastIndexOf('.'); dot >= 0; dot = path.lastIndexOf('.', dot - 1)) {
                String parent = path.substring(0, dot);
                var section = output.getConfigurationSection(parent);
                if (section == null || !section.getKeys(false).isEmpty()) break;
                output.set(parent, null);
            }
        }
        if (changed) {
            Files.createDirectories(file.getParent());
            ConfigUpgrade.replace(file, output.saveToString());
        }
        for (var source : retired) Files.delete(source);
        if (legacy) Files.delete(directory);
    }

    private static String normalize(String text) {
        return POSITIONAL
                .matcher(text)
                .replaceAll(match -> "%arg" + (Integer.parseInt(match.group(1)) + 1) + "%");
    }

    private static YamlConfiguration read(Path file) throws IOException {
        var document = new YamlConfiguration();
        try {
            document.load(file.toFile());
            ConfigUpgrade.requireVersion(document.get(ConfigUpgrade.VERSION), 2);
        } catch (InvalidConfigurationException | IllegalArgumentException invalid) {
            throw new IOException("Invalid v2 message file: " + file, invalid);
        }
        return document;
    }

    private static void check(Path path) throws IOException {
        for (var p = path; p != null; p = p.getParent())
            if (Files.isSymbolicLink(p)) throw new IOException("Linked configuration: " + p);
    }
}
