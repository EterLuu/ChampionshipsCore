package ink.ziip.championshipscore.core.presentation.sidebar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.URISyntaxException;
import java.util.List;

class SidebarConfigurationTest {
    @Test
    void workerFreezesMineHuntParticipantAndSpectatorTemplatesIndependently() throws Exception {
        var yaml =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        new File(requireResource().toURI()));
        var base = "boards.games.MineHunt.";
        yaml.set(base + "title", "Hunt");
        yaml.set(
                base + "lines",
                List.of("{hunt.elapsed}", "{hunt.runners} / {hunt.hunters}", "{hunt.phase}"));
        yaml.set(base + "spectator-lines", List.of("Spectators", "{hunt.phase}"));
        var config = SidebarConfiguration.parse(yaml);
        var snapshot = config.worldWorkerFields(GameTypeEnum.MineHunt);
        assertEquals("Hunt", snapshot.get("sidebar.title"));
        assertEquals("3", snapshot.get("sidebar.line-count"));
        assertEquals("{hunt.elapsed}", snapshot.get("sidebar.line.0"));
        assertEquals("{hunt.runners} / {hunt.hunters}", snapshot.get("sidebar.line.1"));
        assertEquals("2", snapshot.get("sidebar.spectator-line-count"));
        assertEquals("Spectators", snapshot.get("sidebar.spectator-line.0"));
        assertFalse(
                config.worldWorkerFields(GameTypeEnum.Bingo).get("sidebar.title").equals("Hunt"));
    }

    @Test
    void votingTemplateReservesFourRowsAndFallsBackForExistingFiles() throws Exception {
        var yaml =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        new File(requireResource().toURI()));
        var config = SidebarConfiguration.parse(yaml);
        var lines = config.voting().lines();
        assertTrue(lines.contains("{vote.top-entries}"));
        assertTrue(lines.size() + 3 <= 15);
        assertEquals(config.lobby().lines().getLast(), lines.getLast());
        assertTrue(config.votingEntry().contains("{vote.count}"));
        yaml.set("boards.voting.lines", java.util.Collections.nCopies(4, "{vote.top-entries}"));
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> SidebarConfiguration.parse(yaml));
        yaml.set("boards.voting", null);
        assertEquals(config.voting(), SidebarConfiguration.parse(yaml).voting());
    }

    @Test
    void requiresV2ButAllowsExternalFallbackInCustomBoards() throws Exception {
        var yaml =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        new File(requireResource().toURI()));
        yaml.set("boards.lobby.lines", List.of("{lobby.round-weight} %external_custom%"));
        var config = SidebarConfiguration.parse(yaml);
        assertTrue(config.papiFallback());
        assertEquals(List.of("{lobby.round-weight} %external_custom%"), config.lobby().lines());
        for (Object version : List.of(0, 1, 3, "2", 2.5)) {
            yaml.set("dont-edit-this.version", version);
            org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalArgumentException.class, () -> SidebarConfiguration.parse(yaml));
        }
    }

    @Test
    void missingDailyBoardUsesBundledContentWithRuntimeStyles(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        var document =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        new File(requireResource().toURI()));
        document.set("style.title", "<success>Custom title");
        document.set("style.footer", "Custom footer");
        var file = directory.resolve("scoreboards.yml").toFile();
        document.save(file);
        var control = SidebarConfiguration.load(file);
        document.set("boards.daily-lobby", null);
        document.save(file);
        var result = SidebarConfiguration.load(file);
        var bundled = SidebarConfiguration.load(new File(requireResource().toURI()));
        assertEquals("<success>Custom title", result.dailyLobby().title());
        assertEquals("Custom footer", result.dailyLobby().lines().getLast());
        assertEquals(
                bundled.dailyLobby().lines().subList(0, bundled.dailyLobby().lines().size() - 1),
                result.dailyLobby().lines().subList(0, result.dailyLobby().lines().size() - 1));
        assertEquals(
                control.worldWorkerFields(ink.ziip.championshipscore.spi.game.GameTypeEnum.Bingo),
                result.worldWorkerFields(ink.ziip.championshipscore.spi.game.GameTypeEnum.Bingo));
        document.set("style", null);
        document.save(file);
        assertEquals(bundled.dailyLobby(), SidebarConfiguration.load(file).dailyLobby());
    }

    @Test
    void explicitDailyBoardIsNotReplacedByDefaults(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        var document =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        new File(requireResource().toURI()));
        document.set("boards.daily-lobby.title", "Custom");
        document.set("boards.daily-lobby.lines", List.of("", "own line"));
        var file = directory.resolve("scoreboards.yml").toFile();
        document.save(file);
        assertEquals(List.of("", "own line"), SidebarConfiguration.load(file).dailyLobby().lines());
        document.set("boards.daily-lobby.title", "");
        document.save(file);
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> SidebarConfiguration.load(file));
        document.set("boards.daily-lobby", "invalid section");
        document.save(file);
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> SidebarConfiguration.load(file));
    }

    @Test
    void bundledConfigurationCoversEveryGameAndWorkerBingo() throws URISyntaxException {
        File resource = new File(requireResource().toURI());
        SidebarConfiguration configuration = SidebarConfiguration.load(resource);

        assertTrue(configuration.enabled());
        assertEquals(20L, configuration.updateIntervalTicks());
        assertTrue(configuration.lobby().lines().size() <= SidebarConfiguration.MAX_LINES);
        assertFalse(configuration.dailyLobby().lines().isEmpty());
        assertTrue(configuration.dailyLobby().lines().size() <= SidebarConfiguration.MAX_LINES);
        assertEquals(configuration.lobby().title(), configuration.dailyLobby().title());
        assertEquals(
                configuration.lobby().lines().get(0), configuration.dailyLobby().lines().get(0));
        assertTrue(
                configuration.dailyLobby().lines().stream()
                        .noneMatch(
                                line ->
                                        line.contains("自由游玩")
                                                || line.contains("游玩场次")
                                                || line.contains("胜场")
                                                || line.contains("/cc play")));
        assertTrue(configuration.mapStatus().lines().size() <= SidebarConfiguration.MAX_LINES);
        assertTrue(configuration.mapEdit().lines().size() <= SidebarConfiguration.MAX_LINES);
        for (GameTypeEnum game : GameTypeEnum.values()) {
            SidebarConfiguration.GameTemplate template = configuration.game(game);
            assertNotNull(template, game.name());
            assertFalse(template.base().lines().isEmpty(), game.name());
            assertTrue(
                    template.base().lines().size() <= SidebarConfiguration.MAX_LINES, game.name());
        }

        var worker =
                configuration.worldWorkerFields(
                        ink.ziip.championshipscore.spi.game.GameTypeEnum.Bingo);
        assertTrue(worker.containsKey("sidebar.title"));
        assertTrue(worker.containsKey("sidebar.ranking-line"));
        assertTrue(worker.values().stream().anyMatch("{ranking}"::equals));
        assertEquals(
                configuration.game(GameTypeEnum.Bingo).base().lines().size(),
                Integer.parseInt(worker.get("sidebar.line-count")));

        var lasershowdown = configuration.game(GameTypeEnum.LaserShowdown);
        assertTrue(lasershowdown.base().lines().contains("{ranking}"));
        assertTrue(
                lasershowdown.base().lines().stream()
                        .noneMatch(line -> line.contains("lasershowdown_area_rank_")));
    }

    @Test
    void focusedGameSidebarsUseOnlyTheRequestedLiveFields() throws URISyntaxException {
        SidebarConfiguration configuration =
                SidebarConfiguration.load(new File(requireResource().toURI()));

        var mineHunt = configuration.game(GameTypeEnum.MineHunt).base();
        assertTrue(mineHunt.lines().stream().anyMatch(line -> line.contains("{viewer.team}")));
        assertTrue(mineHunt.lines().stream().noneMatch(line -> line.contains("{game.score-line}")));
        assertFalse(mineHunt.spectatorLines().isEmpty());
        assertTrue(
                mineHunt.spectatorLines().stream()
                        .noneMatch(
                                line ->
                                        line.contains("{viewer.team}")
                                                || line.contains("{game.score-line}")));

        var riptide = configuration.game(GameTypeEnum.RiptideRush).base().lines();
        assertTrue(riptide.stream().anyMatch(line -> line.contains("{riptide.progress}")));
        assertTrue(riptide.stream().anyMatch(line -> line.contains("{riptide.alive}")));
        assertTrue(riptide.stream().anyMatch(line -> line.contains("{riptide.challenge}")));
        assertFalse(
                riptide.stream().anyMatch(line -> line.contains("剩余时间") || line.contains("timer")));

        var frostbite = configuration.game(GameTypeEnum.FrostbiteShowdown).base().lines();
        assertTrue(frostbite.stream().anyMatch(line -> line.contains("{frostbite.kills}")));
        assertTrue(frostbite.stream().anyMatch(line -> line.contains("{frostbite.state}")));
        assertFalse(
                frostbite.stream()
                        .anyMatch(
                                line ->
                                        line.contains("当前道具")
                                                || line.contains("当前场地")
                                                || line.contains("剩余时间")
                                                || line.contains("timer")));

        var laserBox = configuration.game(GameTypeEnum.LaserBox).base().lines();
        assertTrue(laserBox.stream().anyMatch(line -> line.contains("{laserbox.kills}")));
        assertFalse(
                laserBox.stream()
                        .anyMatch(
                                line ->
                                        line.contains("护盾")
                                                || line.contains("重生倒计时")
                                                || line.contains("剩余时间")
                                                || line.contains("timer")));

        var hoty = configuration.game(GameTypeEnum.HotyCodyDusky).base().lines();
        assertTrue(hoty.stream().anyMatch(line -> line.contains("{hoty.phase}")));
        assertTrue(hoty.stream().anyMatch(line -> line.contains("{hoty.state}")));
        assertTrue(hoty.stream().anyMatch(line -> line.contains("{hoty.skill}")));
        assertTrue(hoty.stream().anyMatch(line -> line.contains("{hoty.alive-players}")));
        assertTrue(hoty.stream().anyMatch(line -> line.contains("{hoty.alive-teams}")));
        assertTrue(hoty.stream().anyMatch(line -> line.contains("{hoty.holder-count}")));
        assertTrue(hoty.stream().anyMatch("{hoty.holders}"::equals));
        assertFalse(
                hoty.stream().anyMatch(line -> line.contains("剩余时间") || line.contains("timer")));
        assertFalse(configuration.value("hoty.phase.scatter", "").isBlank());
        assertFalse(configuration.value("hoty.phase.frenzy", "").isBlank());
        assertFalse(configuration.value("hoty.state.holder", "").isBlank());
        assertFalse(configuration.value("hoty.state.runner", "").isBlank());
    }

    private static java.net.URL requireResource() {
        java.net.URL resource =
                SidebarConfigurationTest.class.getClassLoader().getResource("scoreboards.yml");
        if (resource == null) throw new AssertionError("missing scoreboards.yml test resource");
        return resource;
    }
}
