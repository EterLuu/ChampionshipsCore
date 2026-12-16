package ink.ziip.championshipscore.integration;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.template.*;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.*;
import java.util.*;

/** Read-only acceptance check for a snapshot of the three server plugin directories. */
@EnabledIfEnvironmentVariable(named = "CC_TEMPLATE_BASELINE_ROOT", matches = ".+")
class TemplateBaselineTest {
    private static YamlConfiguration read(Path path) {
        var yaml = new YamlConfiguration();
        try {
            yaml.load(path.toFile());
        } catch (Exception invalid) {
            fail("Unreadable document " + path.getFileName());
        }
        ConfigUpgrade.requireVersion(yaml.get(ConfigUpgrade.VERSION), 2);
        return yaml;
    }

    // Bukkit removes null-valued paths (for example inherited timers). Compare the YAML tree.
    private static Set<String> keys(Path path) {
        read(path);
        var options = new org.yaml.snakeyaml.LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(5000);
        var yaml =
                new org.yaml.snakeyaml.Yaml(
                        new org.yaml.snakeyaml.constructor.SafeConstructor(options));
        var result = new TreeSet<String>();
        try {
            collect(yaml.load(Files.readString(path)), "", result);
        } catch (Exception invalid) {
            fail("Invalid YAML in " + path.getFileName());
        }
        return result;
    }

    private static void collect(Object value, String prefix, Set<String> keys) {
        if (value instanceof Map<?, ?> children && !children.isEmpty())
            children.forEach((key, child) -> collect(child, prefix + "." + key, keys));
        else assertTrue(keys.add(prefix));
    }

    @Test
    void configurationsAndAnvilSnapshots() throws Exception {
        Path servers = Path.of(System.getenv("CC_TEMPLATE_BASELINE_ROOT"));
        Path core = servers.resolve("cc-core/plugins/ChampionshipsCore");
        Path runtime = Path.of("../core-runtime/src/main/resources");
        for (String file :
                List.of(
                        "config.yml",
                        "games.yml",
                        "gui.yml",
                        "message.yml",
                        "rules.yml",
                        "scoreboards.yml")) {
            assertEquals(
                    keys(runtime.resolve(file)),
                    keys(
                            file.equals("config.yml")
                                    ? core.resolve(file)
                                    : core.resolve("config").resolve(file)));
        }
        for (String lang : List.of("zh_CN.yml", "en_US.yml")) {
            assertEquals(
                    keys(runtime.resolve("bingo/lang").resolve(lang)),
                    keys(core.resolve("games/bingo/lang").resolve(lang)));
        }
        Path games = Path.of("../core-games/src/main/resources");
        assertEquals(
                keys(games.resolve("bingo/map.yml")),
                keys(core.resolve("games/bingo/areas/bingo.yml")));
        assertEquals(
                keys(games.resolve("riptiderush/introduction.yml")),
                keys(core.resolve("games/riptiderush/introduction.yml")));
        for (var pair :
                Map.of(
                                "auth/auth-bridge",
                                "cc-core/plugins/ChampionshipsAuthBridge",
                                "auth/auth-proxy",
                                "cc-bungeecord/plugins/ChampionshipsAuthProxy",
                                "bingo/bingo-worker",
                                "cc-bingo/plugins/ChampionshipsBingoWorker")
                        .entrySet()) {
            assertEquals(
                    keys(Path.of("../..", pair.getKey(), "src/main/resources/config.yml")),
                    keys(servers.resolve(pair.getValue()).resolve("config.yml")));
        }
        var store = new MapTemplateStore(core);
        int maps = 0;
        int[] chunks = {0};
        for (var game : GameTypeEnum.values()) {
            if (!TemplateConsumptionMode.isTemplateManaged(game)) continue;
            for (var id : store.listTemplates(game)) {
                var m = store.readManifest(id).orElseThrow();
                assertEquals(1, m.currentRevision());
                assertEquals(0, m.previousRevision());
                Path world = store.currentWorldDir(id);
                var revision = read(world.resolveSibling("revision.yml"));
                var manifest =
                        read(world.getParent().getParent().getParent().resolve("manifest.yml"));
                assertEquals(manifest.getKeys(true), revision.getKeys(true));
                for (String key : manifest.getKeys(true))
                    if (!manifest.isConfigurationSection(key))
                        assertEquals(manifest.get(key), revision.get(key), key);
                assertEquals(1, read(store.revisionConfigFile(id, 1)).getInt("prepare.revision"));
                var fingerprint =
                        TemplateWorldInspector.inspect(
                                world,
                                5023,
                                chunk -> {
                                    assertEquals(5023, chunk.dataVersion());
                                    chunks[0]++;
                                });
                assertEquals(new TemplateWorldFormat(2, 5023, 5023, 5023, 31), fingerprint);
                assertEquals(fingerprint, m.world());
                for (String stale :
                        List.of(
                                "level.dat",
                                "level.dat_old",
                                "uid.dat",
                                "session.lock",
                                "data/paper/metadata.dat"))
                    assertFalse(Files.exists(world.resolve(stale)));
                maps++;
            }
        }
        var material =
                read(
                        core.resolve(
                                "templates/buildmart/area/revisions/rev_1/assets/material-manifest.yml"));
        assertFalse(TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(material));
        assertEquals(34, maps);
        assertEquals(207478, chunks[0]);
    }
}
