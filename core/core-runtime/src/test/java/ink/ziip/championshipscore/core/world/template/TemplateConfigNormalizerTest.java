package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Map;

class TemplateConfigNormalizerTest {
    @Test
    void alignsLegacyRevisionOnlyWhenExpectedAndPrepareExists() {
        var yaml = new YamlConfiguration();
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml, 1));
        assertFalse(yaml.contains("prepare"));

        yaml.set("prepare.revision", 12);
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml, null));
        assertEquals(12, yaml.get("prepare.revision"));
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml, 1));
        assertEquals(1, yaml.get("prepare.revision"));
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml, 1));

        yaml.set("prepare.revision", null);
        yaml.set("world-name", "old");
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml, 0));
        assertFalse(yaml.contains("world-name"));
        assertEquals(0, yaml.get("prepare.revision"));
    }

    @Test
    void normalizesRawSectionsNestedCollectionsAndStringsExactlyOnce() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(
                """
                world-name: old
                spawn: {world: old, world_key: 'minecraft:old', x: 2, y: 64, z: 3.5, yaw: 45}
                nested:
                  target: minecraft:old:-0.00:1.50:3E2:45.0:-2
                  points: ['old:1:2:3:4:5', 'minecraft:old:6:7:8:9:0']
                """);
        yaml.set(
                "rows",
                List.of(
                        Map.of(
                                "points",
                                List.of(
                                        Map.of(
                                                "x",
                                                1,
                                                "y",
                                                2,
                                                "z",
                                                3,
                                                "world",
                                                "old",
                                                "world_key",
                                                "minecraft:old"),
                                        "test/map-1.2:10:20:30:40:50"))));
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml));
        assertFalse(yaml.contains("world-name"));

        assertEquals(
                point("2:64:3.5:45:0"), yaml.getConfigurationSection("spawn").getValues(false));
        assertEquals(
                point("0:1.5:300:45:-2"),
                yaml.getConfigurationSection("nested.target").getValues(false));
        assertEquals(
                List.of(point("1:2:3:4:5"), point("6:7:8:9:0")), yaml.getList("nested.points"));
        assertEquals(
                List.of(Map.of("points", List.of(point("1:2:3:0:0"), point("10:20:30:40:50")))),
                yaml.getList("rows"));
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml));
    }

    private static Map<String, Object> point(String raw) {
        return LocationConfig.toMap(ConfiguredLocation.read(raw));
    }

    @Test
    void convertsVectorsAndIgnoresMetadataOtherGrammarsAndNonFiniteValues() {
        var yaml = new YamlConfiguration();
        var vector = Map.of("==", "Vector", "x", 1, "y", 2, "z", 3, "world", "legacy");
        yaml.createSection("vector", vector);
        yaml.set("vectors", List.of(vector));
        yaml.set("metadata.world", "old:1:2:3:4:5");
        yaml.set("metadata.world_key", "old:1:2:3:4:5");
        yaml.set("metadata.world-name", "old:1:2:3:4:5");
        yaml.set("shrink-time", List.of("660:630:150:126"));
        yaml.set("colors", List.of("-36:93:-39"));
        yaml.set(
                "misc",
                List.of(
                        "2026-12-14T12:34:56Z",
                        "4d75be3e-4058-4329-a685-43b197fe717a",
                        "{\"point\":\"old:1:2:3:0:0\"}",
                        "minecraft:stone",
                        "1:2:3:4:5",
                        "12:1:2:3:4:5",
                        "-2.0e3:1:2:3:4:5",
                        "ns:123:1:2:3:4:5",
                        "bad world:1:2:3:4:5",
                        ":1:2:3:4:5",
                        "ns::1:2:3:4:5",
                        "old:NaN:2:3:4:5",
                        "old:1:2:Infinity:4:5",
                        "old:1:2:3:1e100:5",
                        "old:1:2:3:4:bad"));
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml));
        var point = Map.of("x", 1, "y", 2, "z", 3);
        assertEquals(point, yaml.getConfigurationSection("vector").getValues(false));
        assertEquals(List.of(point), yaml.getList("vectors"));
        var before = yaml.saveToString();
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml));
        assertEquals(before, yaml.saveToString());
    }

    @Test
    void removesOnlyTheMaterialManifestWorld() {
        var yaml = new YamlConfiguration();
        yaml.set("map", "shopping");
        yaml.set("world", "old");
        yaml.set("totals.materials.minecraft:stone", 42);
        assertTrue(TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(yaml));
        assertFalse(yaml.contains("world"));
        assertEquals("shopping", yaml.getString("map"));
        assertEquals(42, yaml.getInt("totals.materials.minecraft:stone"));
        assertFalse(TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(yaml));
    }

    @Test
    void preservesRulesAndNormalizesOrientationByUse() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(
                """
                player-spawn-yaw: 0.005
                player-spawn-pitch: -2.8935075E-4
                monster-spawn-points: ['custom:ns:world:0.0001:2:3:4.555:-0.001']
                bounds:
                  min: '1:2:3'
                shrink-time: ['210:5:0:142']
                permanent-effects: ['night_vision:1']
                """);
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(GameTypeEnum.TGTTOS, yaml, null));
        assertEquals(0.01, yaml.getDouble("player-spawn-yaw"));
        assertEquals(0, yaml.getInt("player-spawn-pitch"));
        assertEquals(List.of(point("0.0001:2:3:4.56:0")), yaml.getList("monster-spawn-points"));
        assertEquals(
                List.of("x", "y", "z"),
                List.copyOf(yaml.getConfigurationSection("bounds.min").getKeys(false)));
        assertEquals(List.of("210:5:0:142"), yaml.getList("shrink-time"));
        assertEquals(List.of("night_vision:1"), yaml.getList("permanent-effects"));
        assertFalse(yaml.saveToString().contains("E-"));
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(GameTypeEnum.TGTTOS, yaml, null));
    }

    private static final String VERSION = "dont-edit-this.version";

    private static YamlConfiguration legacy(GameTypeEnum game, String contents) throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(contents);
        yaml.set(VERSION, TemplateConfigNormalizer.legacyMaxVersion(game));
        var original = yaml.saveToString();
        assertTrue(TemplateConfigNormalizer.hasLegacyMapSchema(game, yaml));
        var bounds = TemplateGeometry.bounds(game, yaml);
        assertEquals(original, yaml.saveToString());
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(game, yaml, null));
        assertEquals(1, yaml.getInt(VERSION));
        assertEquals(bounds, TemplateGeometry.bounds(game, yaml));
        var result = yaml.saveToString();
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(game, yaml, null));
        assertFalse(TemplateConfigNormalizer.hasLegacyMapSchema(game, yaml));
        assertEquals(result, yaml.saveToString());
        return yaml;
    }

    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void migratesAllVenueTypesWithoutChangingGeometry(GameTypeEnum game) throws Exception {
        String special =
                switch (game) {
                    case AceRace -> "points: {first-place: 92}";
                    case BattleBox, ParkourTag ->
                            "copy-count: 3\n"
                                    + "copy-layout: {origin: {x: 4,y: 3,z: 2}}\n"
                                    + "potion-spawn-points: ['old:2:4:6:0:0']";
                    case Bingo ->
                            "card-width: 3\n"
                                    + "points-per-rank: [60]\n"
                                    + "line-bonus: 18\n"
                                    + "prepare-time: 21\n"
                                    + "scatter-radius: 91";
                    case BuildMart ->
                            "base-count: 3\n"
                                + "prepare-time: 2\n"
                                + "copy-layout: {type: ROW, source-origin: {x: -1, y: 6, z: -3},"
                                + " generated-origin: {x: 90, y: 6, z: 20}, base-size: {x: 4, y: 6,"
                                + " z: 3}}";
                    case CraftingFeast ->
                            "restaurants: 3\n"
                                    + "copy-origin: {x: 11,y: 10,z: 9}\n"
                                    + "copy-step: {x: 64,y: 0,z: 0}";
                    case IAmNotARobot -> "lanes: 3";
                    case FrostbiteFrenzy ->
                            "copy-spacing: 320\n"
                                    + "freeze-seconds: 4\n"
                                    + "points-per-kill: 12\n"
                                    + "rank-points-per-player: [15]";
                    case FrostbiteConquest -> "objectives: ['old:5:40:1:0:1']";
                    case LaserBox ->
                            "copy-count: 3\n"
                                    + "potion-spawn-points: []\n"
                                    + "scoring: {kill: 4}\n"
                                    + "shield-hits: 6";
                    case ParkourWarrior ->
                            "sudden-death: 7\npoints: {2star: 14}\nfinal-points: {easy: 0.1}";
                    case SkyWars, SkyBlockle -> "scoring: {kill: 18}";
                    case TGTTOS ->
                            "legacy-player-spawn-points: []\n"
                                    + "legacy-chicken-spawn-points: []\n"
                                    + "player-spawn-area-pos1: {x: 1, y: 2, z: 3}\n"
                                    + "player-spawn-area-pos2: {x: 2, y: 3, z: 4}";
                    case TNTRun, HotyCodyDusky ->
                            "copies: 3\ncopy-size: {x: 2, y: 3, z: 4}\ncopy-spawn: 'old:0:1:2:3:4'";
                    default -> "";
                };
        boolean arena =
                game == GameTypeEnum.FrostbiteConquest || game == GameTypeEnum.FrostbiteFrenzy;
        boolean fixed =
                switch (game) {
                    case Bingo, CraftingFeast, IAmNotARobot, RiptideRush -> false;
                    default -> true;
                };
        var yaml =
                legacy(
                        game,
                        "timer: 45\n"
                                + (fixed || game == GameTypeEnum.Bingo
                                        ? (arena
                                                        ? "arena-min"
                                                        : game == GameTypeEnum.BuildMart
                                                                ? "hub-pos1"
                                                                : "area-pos1")
                                                + ": {x: 1, y: 3, z: 4}\n"
                                                + (arena
                                                        ? "arena-max"
                                                        : game == GameTypeEnum.BuildMart
                                                                ? "hub-pos2"
                                                                : "area-pos2")
                                                + ": {x: 9,y: 10,z: 11}\n"
                                        : "")
                                + (arena ? "spectator-spawn" : "spectator-spawn-point")
                                + ": {world: old, x: 3, y: 40, z: 2}\n"
                                + "introduction-game-mode: SPECTATOR\n"
                                + "introduction-spawn-point: 'old:1:2:3:45:5'\n"
                                + "countdown-block-disappearance: {mode: DIRECT}\n"
                                + special);
        assertEquals(45, yaml.getInt("timer"));
        assertEquals(fixed, yaml.contains("bounds"));
        if (fixed) {
            assertEquals(1, yaml.getInt("bounds.min.x"));
            assertEquals(11, yaml.getInt("bounds.max.z"));
        }
        assertEquals("SPECTATOR", yaml.getString("spawns.introduction-game-mode"));
        assertEquals(
                point(game == GameTypeEnum.Bingo ? "old:1:2:3:45:5" : "1:2:3:45:5"),
                yaml.getConfigurationSection("spawns.introduction").getValues(false));
        assertEquals(game == GameTypeEnum.Bingo, yaml.contains("spawns.spectator.world"));
        assertEquals(game == GameTypeEnum.TGTTOS, yaml.contains("countdown-block-disappearance"));
        for (String key :
                List.of(
                        "area-pos1",
                        "area-pos2",
                        "hub-pos1",
                        "arena-min",
                        "introduction-spawn-point",
                        "spectator-spawn",
                        "spectator-spawn-point",
                        "copy-layout",
                        "copy-count",
                        "copy-size",
                        "copies",
                        "copy-origin",
                        "base-count",
                        "restaurants",
                        "lanes",
                        "prepare-time",
                        "points",
                        "scoring",
                        "points-per-rank",
                        "line-bonus",
                        "card-width",
                        "sudden-death",
                        "final-points",
                        "shield-hits",
                        "freeze-seconds",
                        "points-per-kill",
                        "rank-points-per-player",
                        "legacy-player-spawn-points")) assertFalse(yaml.contains(key), key);
        switch (game) {
            case BattleBox ->
                    assertEquals(List.of(point("2:4:6:0:0")), yaml.getList("potion-spawn-points"));
            case LaserBox -> assertFalse(yaml.contains("potion-spawn-points"));
            case BuildMart -> {
                assertEquals(90, yaml.getInt("replication.origin.x"));
                assertEquals(4, yaml.getInt("replication.size.x"));
                assertEquals(-1, yaml.getInt("replication.source-origin.x"));
            }
            case TGTTOS -> assertTrue(yaml.contains("legacy-chicken-spawn-points"));
            case Bingo -> assertEquals(91, yaml.getInt("scatter-radius"));
            case FrostbiteFrenzy -> {
                assertEquals(320, yaml.getInt("replication.spacing"));
                assertEquals(329, TemplateGeometry.bounds(game, yaml).maxX());
            }
            case TNTRun, HotyCodyDusky ->
                    assertEquals(
                            point("0:1:2:3:4"),
                            yaml.getConfigurationSection("replication.spawn").getValues(false));
            default -> {}
        }
        if (yaml.isSet("replication") && !arena) assertEquals(3, yaml.getInt("replication.count"));
    }

    @Test
    void preservesPrebuiltSpawnsAndDerivesOnlyGeneratedCopies() throws Exception {
        String spawns =
                """
                player-spawn-points:
                  area1: ['arena:1:2:3:4:5']
                  area2: ['arena:2:3:4:5:6']
                  area3: ['arena:3:4:5:6:7']
                  area4: ['arena:4:5:6:7:8']
                """;
        var prebuilt =
                legacy(
                        GameTypeEnum.LaserShowdown,
                        spawns
                                + "area-pos1: {x: 0, y: 50, z: -4}\n"
                                + "area-pos2: {x: 11, y: 66, z: 4}");
        assertEquals(
                4, prebuilt.getConfigurationSection("player-spawn-points").getKeys(false).size());
        assertEquals(-4, prebuilt.getInt("bounds.min.z"));
        for (var game : List.of(GameTypeEnum.LaserShowdown, GameTypeEnum.FrostbiteFrenzy)) {
            var generated =
                    legacy(
                            game,
                            (game == GameTypeEnum.LaserShowdown ? spawns : "")
                                    + """
                                    copy-layout:
                                      origin: {x: 0, y: 50, z: -4}
                                      step: {x: 128, y: 0, z: 256}
                                      size: {x: 12, y: 17, z: 9}
                                      generated: true
                                      template-captured: true
                                    """);
            assertTrue(generated.getBoolean("replication.generated"));
            assertTrue(generated.getBoolean("replication.template-captured"));
            assertFalse(generated.contains("player-spawn-points.area2"));
            assertEquals(139, TemplateGeometry.bounds(game, generated).maxX());
            assertEquals(260, TemplateGeometry.bounds(game, generated).maxZ());
        }
    }

    @Test
    void stripsSerializedVectorsInsideArbitraryImmutableContainers() {
        var game = GameTypeEnum.HotyCodyDusky;
        var yaml = new YamlConfiguration();
        yaml.set(VERSION, 4);
        yaml.set("scenery-template", "obsolete");
        var point = Map.of("==", "Vector", "x", 1, "y", 2, "z", 3);
        yaml.set("copy-layout.origins", List.of(point, new Vector(90, 1, 2)));
        yaml.set("copy-bounds", List.of(Map.of("pos1", point, "pos2", new Vector(4, 5, 6))));
        yaml.set("jump-pads", List.of(List.of(Map.of("nested", point))));
        var before = TemplateGeometry.bounds(game, yaml);
        assertEquals(90, before.maxX());
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(game, yaml, null));
        assertEquals(before, TemplateGeometry.bounds(game, yaml));
        assertFalse(yaml.contains("scenery-template"));
        assertFalse(yaml.saveToString().contains("=="));
        assertEquals(
                Map.of("x", 1, "y", 2, "z", 3),
                yaml.getMapList("replication.bounds").getFirst().get("pos1"));
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(game, yaml, null));
    }
}
