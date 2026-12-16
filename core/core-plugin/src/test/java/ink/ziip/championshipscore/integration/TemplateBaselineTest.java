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
        Path core = servers.resolve("paper/plugins/ChampionshipsCore");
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
        assertTrue(Files.notExists(core.resolve("games/bingo/lang")));
        assertTrue(Files.notExists(core.resolve("games/bingo/areas")));
        assertTrue(Files.notExists(servers.resolve("worker/plugins/ChampionshipsBingoWorker")));
        assertTrue(Files.notExists(servers.resolve("worker/plugins/ChampionshipsBingoLoadTest")));
        for (var pair :
                Map.of(
                                "auth/auth-bridge",
                                "paper/plugins/ChampionshipsAuthBridge",
                                "auth/auth-proxy",
                                "proxy/plugins/ChampionshipsAuthProxy",
                                "world/world-worker",
                                "worker/plugins/ChampionshipsWorldWorker")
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
                assertTrue(m.currentRevision() > 0);
                assertNotEquals(m.currentRevision(), m.previousRevision());
                Path world = store.currentWorldDir(id);
                var revision = read(world.resolveSibling("revision.yml"));
                var manifest =
                        read(world.getParent().getParent().getParent().resolve("manifest.yml"));
                assertEquals(manifest.getKeys(true), revision.getKeys(true));
                for (String key : manifest.getKeys(true))
                    if (!manifest.isConfigurationSection(key))
                        assertEquals(manifest.get(key), revision.get(key), key);
                assertEquals(
                        m.currentRevision(),
                        read(store.revisionConfigFile(id, m.currentRevision()))
                                .getInt("prepare.revision"));
                if (game == GameTypeEnum.BuildMart) {
                    var material =
                            read(
                                    store.revisionAssetsDir(id, m.currentRevision())
                                            .resolve("material-manifest.yml"));
                    assertFalse(
                            TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(material));
                }
                int before = chunks[0];
                var fingerprint =
                        TemplateWorldInspector.inspect(
                                world,
                                m.world().serverDataVersion(),
                                chunk -> {
                                    assertEquals(
                                            m.world().serverDataVersion(), chunk.dataVersion());
                                    chunks[0]++;
                                });
                assertTrue(chunks[0] > before, id.toString());
                assertEquals(TemplateWorldFormat.CURRENT, fingerprint.formatVersion());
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
        assertTrue(maps > 0);
        for (var entry : Map.of("MAPS", maps, "CHUNKS", chunks[0]).entrySet()) {
            String expected = System.getenv("CC_TEMPLATE_BASELINE_" + entry.getKey());
            if (expected != null)
                assertEquals(Integer.parseInt(expected), entry.getValue(), entry.getKey());
        }
    }
}
