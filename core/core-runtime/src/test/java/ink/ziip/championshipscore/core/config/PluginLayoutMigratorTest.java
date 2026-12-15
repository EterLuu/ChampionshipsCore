package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;

class PluginLayoutMigratorTest {
    @TempDir Path root;

    @Test
    void upgradesStudioFilesOnceWithoutReplacingOperatorSettings() throws Exception {
        var gui = file("config/gui.yml");
        var messages = file("config/message.yml");
        Files.writeString(
                gui,
                """
                dont-edit-this: {version: 64}
                custom: {title: operator}
                map-editor:
                  menus:
                    prepare-toolbar: {obsolete: true}
                    step-list: {size: 27}
                """);
        Files.writeString(
                messages,
                """
                dont-edit-this: {version: 76}
                code-text:
                  template-editor:
                    saved: operator
                """);
        PluginLayoutMigrator.migrate(root);
        var g = YamlConfiguration.loadConfiguration(gui.toFile());
        var m = YamlConfiguration.loadConfiguration(messages.toFile());
        assertEquals(65, g.getInt("dont-edit-this.version"));
        assertEquals("operator", g.getString("custom.title"));
        assertFalse(g.contains("map-editor.menus.prepare-toolbar.obsolete"));
        assertEquals(54, g.getInt("map-editor.menus.step-list.size"));
        assertEquals(50, g.getInt("map-editor.menus.step-list.items.publish-stay.slot"));
        assertTrue(g.isString("map-editor.menus.prepare-toolbar.items.studio-hub.title"));
        assertEquals(77, m.getInt("dont-edit-this.version"));
        assertEquals("operator", m.getString("code-text.template-editor.saved"));
        assertTrue(m.isString("code-text.template-editor.auto-sync"));
        String original = Files.readString(gui);
        PluginLayoutMigrator.migrate(root);
        assertEquals(original, Files.readString(gui));
    }

    private Path file(String path) throws Exception {
        Path target = root.resolve(path);
        Files.createDirectories(target.getParent());
        return Files.writeString(target, path);
    }

    @Test
    void movesOnlyMissingTargetsAndPreservesCustomFiles() throws Exception {
        var paths = PluginPaths.of(root);
        var entries =
                List.of(
                        "gui.yml",
                        "message.yml",
                        "scoreboards.yml",
                        "bingo/cards/default.yml",
                        "buildmart/blueprints/order.ccbp",
                        "iamnotarobot/slider-maps.yml",
                        "iamnotarobot/external-course.nbt",
                        "iamnotarobot/external-course.nbt",
                        "riptiderush/introduction/arena.yml",
                        "prepare_sessions/a.yml",
                        "exports/a.json",
                        "world-repair-backups/a.yml",
                        "redis-instance-id",
                        "pending-point-transactions.wal");
        for (var name : entries) file(name);
        Files.writeString(root.resolve("message.yml"), "custom: true");
        Files.writeString(root.resolve("scoreboards.yml"), "custom: true");

        var unknown = file("iamnotarobot/notes.nbt");
        var existing = file("config/gui.yml");
        PluginLayoutMigrator.migrate(root);
        PluginLayoutMigrator.migrate(root);
        assertEquals("config/gui.yml", Files.readString(existing));
        assertEquals("gui.yml", Files.readString(root.resolve("gui.yml")));
        assertTrue(Files.exists(unknown));
        assertFalse(Files.exists(root.resolve("riptiderush/introduction")));
        var targets =
                List.of(
                        paths.guiFile(),
                        paths.messageFile(),
                        paths.scoreboardsFile(),
                        paths.bingoDir().resolve("cards/default.yml"),
                        paths.buildMartBlueprintsDir().resolve("order.ccbp"),
                        paths.robotSliderMapsFile(),
                        paths.robotStructuresDir().resolve("external-course.nbt"),
                        paths.robotStructuresDir().resolve("external-course.nbt"),
                        paths.riptideIntroductionFile(),
                        paths.prepareSessionsDir().resolve("a.yml"),
                        paths.exportsDir().resolve("a.json"),
                        paths.worldRepairBackupsDir().resolve("a.yml"),
                        paths.redisInstanceIdFile(),
                        paths.pointWalFile());
        for (int i = 1; i < entries.size(); i++) {
            assertEquals(
                    i == 1 || i == 2 ? "custom: true" : entries.get(i),
                    Files.readString(targets.get(i)));
            assertFalse(Files.exists(root.resolve(entries.get(i))));
        }
    }

    @Test
    void emptyLegacyFoldersDoNotCreateState() throws Exception {
        for (var path :
                List.of(
                        "prepare_sessions",
                        "exports",
                        "world-repair-backups",
                        "riptiderush/introduction")) Files.createDirectories(root.resolve(path));
        PluginLayoutMigrator.migrate(root);
        try (var paths = Files.list(root)) {
            assertEquals(List.of(), paths.toList());
        }
    }

    @Test
    void upgradeKeepsExistingDatabaseAndOperatorSelections() throws Exception {
        file("championships.db");
        var config =
                Files.writeString(
                        root.resolve("config.yml"),
                        """
                        dont-edit-this: {version: 25}
                        enabled-games: [frostbite-showdown, Bingo]
                        formal-events:
                          frostbite-showdown:
                            maps: [custom]
                        operator: 123
                        """);
        PluginLayoutMigrator.migrate(root);
        var yaml = YamlConfiguration.loadConfiguration(config.toFile());
        assertEquals(27, yaml.getInt("dont-edit-this.version"));
        assertEquals(123, yaml.getInt("operator"));
        assertEquals("championships.db", yaml.getString("database.sqlite-file"));
        var games =
                GamesConfig.parse(
                        YamlConfiguration.loadConfiguration(
                                root.resolve("config/games.yml").toFile()));
        assertEquals(
                List.of("Bingo", "FrostbiteFrenzy"),
                games.names(GamesConfigSnapshot.GameEntry::enabled));
        assertEquals(List.of("custom"), games.entry(GameTypeEnum.FrostbiteFrenzy).formalMaps());
        assertFalse(yaml.contains("formal-events"));
        var migrated = Files.readString(config);
        PluginLayoutMigrator.migrate(root);
        assertEquals(migrated, Files.readString(config));
    }

    @Test
    void retiresOnlyIdenticalPublishedProjections() throws Exception {
        var store = new MapTemplateStore(root);
        var id = new MapTemplateId(GameTypeEnum.BuildMart, "mall");
        Path map = file("buildmart/areas/mall.yml");
        Path base = file("buildmart/schematics/mall/base.schem");
        Path local = file("buildmart/schematics/mall/local.schem");
        Path manifest = file("buildmart/material-manifests/mall.yml");
        Path assets = Files.createDirectories(root.resolve("source/assets"));
        Files.createDirectories(assets.resolve("schematics"));
        Files.copy(base, assets.resolve("schematics/base.schem"));
        Files.copy(manifest, assets.resolve("material-manifest.yml"));
        store.publishRevision(
                id,
                Files.createDirectory(root.resolve("world")),
                map,
                assets,
                TemplateConsumptionMode.CONSUMABLE,
                World.Environment.NORMAL,
                0,
                0,
                null);
        Files.writeString(map, "newer");
        PluginLayoutMigrator.migrate(root);
        assertEquals("newer", Files.readString(map));
        Files.copy(store.activeConfigFile(id), map, StandardCopyOption.REPLACE_EXISTING);
        PluginLayoutMigrator.migrate(root);
        assertTrue(Files.exists(local));
        for (var old : List.of(map, base, manifest)) assertFalse(Files.exists(old), old.toString());
        assertTrue(Files.isRegularFile(store.activeConfigFile(id)));
        assertTrue(Files.isDirectory(store.currentWorldDir(id)));
    }

    @Test
    void partialDirectoryMigrationResumesWithoutFollowingLinks() throws Exception {
        var conflict = file("bingo/areas/custom.yml");
        var current = file("games/bingo/areas/custom.yml");
        file("bingo/areas/other.yml");
        file("prepare_sessions/person.yml");
        Files.createDirectories(root.resolve("state/prepare-sessions"));
        var external = Files.createDirectory(root.resolve("external"));
        Files.createSymbolicLink(root.resolve("state/exports"), external);
        var export = file("exports/event.json");
        var link = Files.createSymbolicLink(root.resolve("bingo/linked"), external);
        Files.createSymbolicLink(root.resolve("config"), external);
        var gui = file("gui.yml");
        PluginLayoutMigrator.migrate(root);
        PluginLayoutMigrator.migrate(root);
        assertTrue(Files.isSymbolicLink(link));
        assertTrue(Files.exists(gui));
        assertTrue(Files.exists(export));
        try (var entries = Files.list(external)) {
            assertEquals(0, entries.count());
        }
        assertEquals("bingo/areas/custom.yml", Files.readString(conflict));
        assertEquals("games/bingo/areas/custom.yml", Files.readString(current));
        assertEquals(
                "bingo/areas/other.yml",
                Files.readString(root.resolve("games/bingo/areas/other.yml")));
        assertEquals(
                "prepare_sessions/person.yml",
                Files.readString(root.resolve("state/prepare-sessions/person.yml")));
    }

    @Test
    void upgradesOnlyTheShadowedFeastDefaultAndKeepsCustomMessages() throws Exception {
        var path = file("config/message.yml");
        for (var custom : List.of(false, true)) {
            var text = custom ? "custom" : "&#bababa[&#fff566人机验证&#bababa]&#ededed 各队已进入起点，准备开始验证！";
            Files.writeString(
                    path,
                    "dont-edit-this: {version: 75}\n"
                            + "code-text:\n"
                            + "  crafting-feast:\n"
                            + "    start-preparation: '"
                            + text
                            + "'\n    supply-label: custom\n");
            PluginLayoutMigrator.migrate(root);
            var upgraded = YamlConfiguration.loadConfiguration(path.toFile());
            assertEquals(77, upgraded.getInt("dont-edit-this.version"));
            assertEquals("custom", upgraded.getString("code-text.crafting-feast.supply-label"));
            String key = "code-text.crafting-feast.start-preparation";
            assertEquals(
                    custom
                            ? "custom"
                            : ink.ziip.championshipscore.support.BundledYaml.load("message.yml")
                                    .getString(key),
                    upgraded.getString(key));
        }
    }

    @Test
    void movesOnlyDerivedBlueprintsAndPreservesExistingCache() throws Exception {
        file("games/buildmart/blueprints/tower.yml");
        var paired = file("games/buildmart/blueprints/tower.ccbp");
        var standalone = file("games/buildmart/blueprints/single.ccbp");
        var cached = root.resolve("state/cache/buildmart-blueprints/tower.ccbp");
        PluginLayoutMigrator.migrate(root);
        assertTrue(Files.isRegularFile(standalone));
        assertFalse(Files.exists(paired));
        assertEquals("games/buildmart/blueprints/tower.ccbp", Files.readString(cached));
        Files.writeString(paired, "stale");
        PluginLayoutMigrator.migrate(root);
        assertFalse(Files.exists(paired));
        assertEquals("games/buildmart/blueprints/tower.ccbp", Files.readString(cached));
    }

    @Test
    void v26SeparatesSettingsAndPreservesBingoCustomizations() throws Exception {
        var config =
                Files.writeString(
                        root.resolve("config.yml"),
                        """
                        dont-edit-this: {version: 26}
                        enabled-games: [Bingo, AceRace]
                        leaderboard-sync: {enabled-games: [AceRace], key-id: custom}
                        formal-events:
                          frostbite-showdown: {maps: [old]}
                          FrostbiteFrenzy: {maps: []}
                          Bingo: {maps: [island]}
                        daily:
                          enabled-games: [Bingo]
                          games:
                            Bingo: {min-players: 3, countdown-seconds: 49}
                        parkourtag: {max-chaser-times: 7}
                        chat:
                          player: '§x§1§2§3§4§5§6hello§r'
                          daily: '§cdaily'
                          spectator: '§bspectator'
                          refugee: '§arefugee'
                        """);
        var old =
                Files.writeString(
                        file("games/bingo/config.yml"),
                        """
                        dont-edit-this: {version: 3}
                        locale: en_US
                        prefix: '[Custom]'
                        cards: {selected: ocean, tierlist: my-list, difficulty-weights: [1,2,3,4,5]}
                        filters: {exclude: [tedious], caps: {kill: 3}, blocked-materials: [STONE]}
                        remix: {chance: 0.05}
                        daily-vote: {genesis-seconds: 30, genesis-options: 9, seconds: 20}
                        """);
        PluginLayoutMigrator.migrate(root);
        var yaml = YamlConfiguration.loadConfiguration(config.toFile());
        assertEquals(27, yaml.getInt("dont-edit-this.version"));
        assertEquals("custom", yaml.getString("leaderboard-sync.key-id"));
        assertEquals("&#123456hello&r", yaml.getString("chat.player"));
        assertFalse(Files.readString(config).contains("§"));
        for (var path :
                List.of(
                        "daily",
                        "enabled-games",
                        "leaderboard-sync.enabled-games",
                        "formal-events",
                        "parkourtag")) assertFalse(yaml.contains(path));
        assertFalse(Files.exists(old));
        var target = root.resolve("config/games.yml");
        var games = GamesConfig.parse(YamlConfiguration.loadConfiguration(target.toFile()));
        assertEquals(List.of("island"), games.entry(GameTypeEnum.Bingo).formalMaps());
        assertEquals(List.of(), games.entry(GameTypeEnum.FrostbiteFrenzy).formalMaps());
        assertEquals(7, games.parkourTag().rules().maxChaserTimes());
        assertEquals(
                List.of("Bingo", "AceRace"), games.names(GamesConfigSnapshot.GameEntry::enabled));
        assertEquals(List.of("Bingo"), games.names(GamesConfigSnapshot.GameEntry::dailyEnabled));
        assertEquals(
                List.of("AceRace"), games.names(GamesConfigSnapshot.GameEntry::leaderboardSync));
        assertEquals(3, games.entry(GameTypeEnum.Bingo).daily().rules().minPlayers());
        var rules = games.bingo().rules();
        assertEquals(5D, rules.remix().chance());
        assertEquals("en_US", rules.locale());
        assertEquals("[Custom]", rules.prefix());
        assertEquals("my-list", rules.cards().tierlist());
        assertEquals(List.of(1, 2, 3, 4, 5), rules.cards().difficultyWeights());
        assertEquals(List.of("STONE"), rules.filters().blockedMaterials());
        assertEquals(3, rules.filters().caps().get("kill"));
        assertEquals(20, rules.dailyVote().seconds());
        Files.writeString(old, "locale: zh_CN");
        PluginLayoutMigrator.migrate(root);
        assertFalse(Files.exists(old));
        games = GamesConfig.parse(YamlConfiguration.loadConfiguration(target.toFile()));
        assertEquals("zh_CN", games.bingo().rules().locale());
        assertEquals("ocean", games.bingo().rules().cards().selected());
        assertEquals(7, games.parkourTag().rules().maxChaserTimes());
    }

    @Test
    void invalidBingoDoesNotDeleteOrAdvanceSourceFiles() throws Exception {
        var config = Files.writeString(root.resolve("config.yml"), "dont-edit-this: {version: 26}");
        var bingo =
                Files.writeString(
                        file("games/bingo/config.yml"), "cards: {difficulty-weights: [0,0,0,0,0]}");
        assertThrows(IllegalArgumentException.class, () -> PluginLayoutMigrator.migrate(root));
        assertTrue(Files.exists(bingo));
        assertFalse(Files.exists(root.resolve("config/games.yml")));
        assertEquals("dont-edit-this: {version: 26}", Files.readString(config));
    }

    @Test
    void unifiesCommandRulesAndHyphenatedAnnouncementsExactlyOnce() throws Exception {
        Files.writeString(
                file("rules.yml"),
                """
                dont-edit-this: {version: 1}
                titles: {goal: 自定义}
                riptide: {goal: [冲向终点]}
                """);
        Files.writeString(
                file("schedule-message.yml"),
                """
                dont-edit-this: {version: 15}
                next-round-soon: ['━', '准备', '━']
                riptide-rush: ['&#696969━━', '&#ff6b26激流', '━━']
                parkour-tag-points: ['&#ff6b26计分']
                """);
        PluginLayoutMigrator.migrate(root);
        var file = root.resolve("config/rules.yml");
        var yaml = YamlConfiguration.loadConfiguration(file.toFile());
        assertEquals(2, yaml.getInt("dont-edit-this.version"));
        assertEquals("自定义", yaml.getString("titles.goal"));
        assertEquals(List.of("冲向终点"), yaml.getStringList("games.RiptideRush.goal"));
        assertEquals(
                List.of("&#ff6b26激流"),
                yaml.getStringList("games.RiptideRush.announcement.introduction"));
        assertEquals(
                List.of("&#ff6b26计分"), yaml.getStringList("games.ParkourTag.announcement.points"));
        assertEquals(List.of("准备"), yaml.getStringList("schedule.next-round-soon"));
        assertFalse(Files.exists(root.resolve("config/schedule-message.yml")));
        var before = Files.readString(file);
        PluginLayoutMigrator.migrate(root);
        assertEquals(before, Files.readString(file));
    }

    @Test
    void upgradesBothSidebarHeadersAndOnlyKnownBoardTokens() throws Exception {
        var path = file("config/scoreboards.yml");
        for (String header : List.of("dont-edit-this.version", "version")) {
            var yaml = PluginLayoutMigrator.bundled("scoreboards.yml");
            yaml.set("dont-edit-this", null);
            yaml.set(header, 1);
            yaml.set("settings.papi-fallback", false);
            yaml.set("style.footer", "%cc_player_points%");
            yaml.set("boards.lobby.title", "My %schedule_round_total%/%schedule_round_max%");
            yaml.set(
                    "boards.lobby.lines", List.of("%cc_player_points% %other_custom%", "", "100%"));
            var map = "boards.games.ParkourWarrior.maps.custom.";
            yaml.set(map + "title", "%parkourwarrior_player_total_main_checkpoints_[areaName]%");
            yaml.set(
                    map + "lines",
                    List.of(
                            "{parkourwarrior.main}"
                                + " %parkourwarrior_player_progress_sub_checkpoint_[areaName]_sub3%",
                            "%parkourwarrior_player_main_checkpoints_fixed%"));
            yaml.save(path.toFile());
            PluginLayoutMigrator.migrate(root);
            var result = YamlConfiguration.loadConfiguration(path.toFile());
            assertEquals(2, result.get("dont-edit-this.version"));
            assertFalse(result.contains("version"));
            assertEquals("%cc_player_points%", result.getString("style.footer"));
            var parsed =
                    ink.ziip.championshipscore.core.presentation.sidebar.SidebarConfiguration.load(
                            path.toFile());
            assertFalse(parsed.papiFallback());
            assertEquals("My {lobby.round-total}/{lobby.round-max}", parsed.lobby().title());
            assertEquals(
                    List.of("{lobby.player-points} %other_custom%", "", "100%"),
                    parsed.lobby().lines());
            var override = parsed.game(GameTypeEnum.ParkourWarrior).templateFor("custom");
            assertEquals("{parkourwarrior.main-total}", override.title());
            assertEquals(
                    List.of(
                            "{parkourwarrior.star2} {parkourwarrior.sub3}",
                            "%parkourwarrior_player_main_checkpoints_fixed%"),
                    override.lines());
            var content = Files.readString(path);
            PluginLayoutMigrator.migrate(root);
            assertEquals(content, Files.readString(path));
        }
    }

    @Test
    void invalidSidebarIsNeverReplaced() throws Exception {
        var path = file("config/scoreboards.yml");
        var yaml = PluginLayoutMigrator.bundled("scoreboards.yml");
        yaml.set("dont-edit-this.version", 1);
        yaml.set("boards.lobby.lines", List.of());
        yaml.save(path.toFile());
        var content = Files.readString(path);
        assertThrows(IllegalArgumentException.class, () -> PluginLayoutMigrator.migrate(root));
        assertEquals(content, Files.readString(path));
    }

    @Test
    void upgradesWritableGameDocumentsOnlyOnce() throws Exception {
        var draft = file("templates/laserbox/square/draft/map.yml");
        var area = file("games/bingo/areas/forest.yml");
        var lesson = file("games/riptiderush/introduction.yml");
        var invalid = file("templates/laserbox/invalid/draft/map.yml");
        Files.writeString(
                draft,
                """
                dont-edit-this: {version: 5}
                name: square
                copy-count: 7
                scoring: {kill: 12}
                potion-spawn-points: []
                prepare: {revision: 9}
                """);
        Files.writeString(
                area,
                """
                dont-edit-this: {version: 5}
                spectator-spawn-point: {world: nether, x: 1, y: 2, z: 3}
                line-bonus: 67
                timer: 512
                """);
        Files.writeString(
                lesson,
                """
                dont-edit-this: {version: 1}
                world-name: old
                spawn: {world: old, x: 1, y: 2, z: 3}
                prototype-version: 4
                """);
        var rejected = "dont-edit-this: {version: 99}\ncopy-count: 7\n";
        Files.writeString(invalid, rejected);
        PluginLayoutMigrator.migrate(root);
        var map = YamlConfiguration.loadConfiguration(draft.toFile());
        assertEquals(1, map.getInt("dont-edit-this.version"));
        assertEquals(7, map.getInt("replication.count"));
        assertEquals(9, map.getInt("prepare.revision"));
        assertFalse(map.contains("scoring"));
        assertFalse(map.contains("potion-spawn-points"));
        var bingo = YamlConfiguration.loadConfiguration(area.toFile());
        assertEquals("nether", bingo.getString("spawns.spectator.world"));
        assertEquals(512, bingo.getInt("timer"));
        assertFalse(bingo.contains("line-bonus"));
        assertFalse(Files.readString(lesson).contains("world"));
        assertEquals(
                4,
                YamlConfiguration.loadConfiguration(lesson.toFile()).getInt("prototype-version"));
        assertEquals(rejected, Files.readString(invalid));
        var content = Files.readString(draft);
        PluginLayoutMigrator.migrate(root);
        assertEquals(content, Files.readString(draft));
    }
}
