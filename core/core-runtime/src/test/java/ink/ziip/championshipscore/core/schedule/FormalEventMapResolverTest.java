package ink.ziip.championshipscore.core.schedule;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.daily.DailyGameRegistry;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.*;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

class FormalEventMapResolverTest {
    @Test
    void integrationGuideCoversTheRegisteredTopologyAndRoundPlans() throws IOException {
        var root = Path.of("").toAbsolutePath();
        if (!Files.isDirectory(root.resolve("docs"))) root = root.getParent().getParent();
        var guide = Files.readString(root.resolve("docs/04-development/06-game-integration.md"));
        var rows =
                guide.lines()
                        .dropWhile(line -> !line.equals("## Game integration table"))
                        .skip(1)
                        .takeWhile(line -> !line.startsWith("## "))
                        .filter(line -> line.startsWith("| `"))
                        .map(line -> line.split("[|]"))
                        .collect(
                                Collectors.toMap(
                                        cells ->
                                                GameTypeEnum.valueOf(
                                                        cells[1].strip().replace("`", "")),
                                        cells -> cells));
        assertEquals(EnumSet.allOf(GameTypeEnum.class), rows.keySet());
        rows.forEach(
                (game, cells) -> {
                    var topology = GameStartRules.topology(game);
                    String label =
                            switch (topology) {
                                case PAIRED_COPIES -> "Paired copies";
                                case PAIRED_FINAL -> "Final";
                                case MULTI_TEAM -> "Multi-team";
                            };
                    assertEquals("`" + game.commandName() + "`", cells[2].strip(), game.name());
                    assertEquals(label, cells[3].strip(), game.name());
                    assertEquals(
                            GameStartRules.internalArenas(game) ? "Yes" : "No",
                            cells[4].strip(),
                            game.name());
                    assertEquals(
                            DailyGameRegistry.supportedGames().contains(game) ? "Yes" : "No",
                            cells[6].strip(),
                            game.name());
                    String rotation = cells[5].strip();
                    if (game == GameTypeEnum.MineHunt) {
                        assertEquals("Daily only", rotation);
                        assertEquals("Yes", cells[6].strip());
                        return;
                    }
                    if (FinaleGameRegistry.isRegistered(game)) {
                        assertEquals("Final", rotation, game.name());
                        return;
                    }
                    var maps = List.of("a", "b");
                    List<String> expected =
                            switch (rotation) {
                                case "In order" -> maps;
                                case "First map three times" -> List.of("a", "a", "a");
                                case "Cycle three rounds" -> List.of("a", "b", "a");
                                case "Pairings" ->
                                        Collections.nCopies(
                                                FormalPairingScheduler.totalRounds(6), "a");
                                default -> throw new AssertionError(game.name() + " " + rotation);
                            };
                    assertEquals(
                            expected, FormalEventMapResolver.roundMaps(game, maps, 6), game.name());
                });
    }

    @Test
    void roundSelectionCyclesUpToThreeMapsAndLeavesAnEmptySelectionEmpty() {
        var examples =
                Map.of(
                        List.<String>of(), List.<String>of(),
                        List.of("raft"), List.of("raft", "raft", "raft"),
                        List.of("a", "b"), List.of("a", "b", "a"),
                        List.of("a", "b", "c", "d"), List.of("a", "b", "c"));
        for (var example : examples.entrySet()) {
            assertEquals(
                    example.getValue(),
                    FormalEventMapResolver.cycle(example.getKey(), 3),
                    "selected=" + example.getKey());
        }
    }

    @Test
    void mapsAreFrozenBeforeConfigurationChanges() {
        var configured = new ArrayList<>(List.of("raft"));
        var rounds = FormalEventMapResolver.cycle(configured, 3);
        configured.clear();
        assertEquals(List.of("raft", "raft", "raft"), rounds);
        assertThrows(UnsupportedOperationException.class, () -> rounds.set(0, "other"));
    }

    @Test
    void cycleSupportsOtherRoundCounts() {
        assertEquals(List.of(), FormalEventMapResolver.cycle(List.of("a", "b"), 0));
        assertEquals(
                List.of("a", "b", "a", "b"), FormalEventMapResolver.cycle(List.of("a", "b"), 4));
    }

    @Test
    void busySingleIsVotableOnlyWhenTheRegisteredRosterFits() {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var game = GameTypeEnum.SkyWars;
        var manager = plugin.getGameManager().getAreaManager(game);
        when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game))
                .thenReturn(List.of("area1"));
        when(plugin.getPrepareSessionManager().canStart(game, "area1")).thenReturn(true);
        when(manager.getMapConfig("area1").formalCapacity(1))
                .thenReturn(FormalCapacity.teams(12, "team-spawn-points"));
        doReturn(mock(ArenaSlot.class)).when(manager).getArea("area1");
        when(manager.getArea("area1").getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
        assertTrue(FormalEventMapResolver.hasCapacity(plugin, game, 12));
        assertFalse(FormalEventMapResolver.hasCapacity(plugin, game, 13));
        assertFalse(FormalEventMapResolver.hasCapacity(plugin, game, 16));
    }

    @Test
    void explicitMapIsTheOnlyOverrideAndWarnsLoggerAndSender() {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var game = GameTypeEnum.SkyWars;
        var manager = plugin.getGameManager().getAreaManager(game);
        var team = mock(ChampionshipTeam.class);
        when(team.getMembers())
                .thenReturn(
                        java.util.Set.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
        var teams = List.of(team, team);
        when(plugin.getTeamManager().getTeamList()).thenReturn(teams);
        when(manager.getAreaNameList()).thenReturn(List.of("area1"));
        when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game))
                .thenReturn(List.of("area1"));
        when(plugin.getPrepareSessionManager().canStart(game, "area1")).thenReturn(true);
        when(plugin.getPrepareSessionManager().canStart(game, "area1", GameRunMode.EVENT))
                .thenReturn(true);
        var config = manager.getMapConfig("area1");
        var slot = mock(ArenaSlot.class);
        when(slot.getGameStageEnum()).thenReturn(GameStageEnum.WAITING);
        doReturn(List.of(slot)).when(manager).getMapInstances("area1");
        when(plugin.getGameManager().admission().targets(GameRunMode.EVENT))
                .thenReturn(new StartTargets(s -> true));
        for (var cap :
                List.of(
                        FormalCapacity.teams(1, "team-spawn-points"),
                        FormalCapacity.players(5, "spawn-points"),
                        new FormalCapacity(2, 2, 6, "side-spawns"))) {
            when(config.formalCapacity(1)).thenReturn(cap);
            assertFalse(FormalEventMapResolver.hasCapacity(plugin, game, teams));
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            new GameStartService(plugin)
                                    .planMap(game, "area1", teams, ArenaSelection.auto()));
            var warnings = new ArrayList<String>();
            var plan =
                    FormalEventMapResolver.plan(
                            plugin,
                            new GameStartArguments(game, "area1", List.of(), ArenaSelection.auto()),
                            warnings::add);
            assertEquals("area1", plan.rounds().getFirst().name());
            assertEquals(1, warnings.size());
            var line = warnings.getFirst();
            for (var field :
                    List.of(
                            "SkyWars",
                            "area1",
                            "requiredTeams=2",
                            "requiredPlayers=6",
                            cap.limitingPath())) assertTrue(line.contains(field));
            verify(plugin.getLogger()).warning(line);
        }
    }

    @Test
    void auditNamesEveryProblemAndDoesNotBlockStartup() {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var game = GameTypeEnum.SkyWars;
        var manager = plugin.getGameManager().getAreaManager(game);
        when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game))
                .thenReturn(List.of("missing", "draft", "small", "small"));
        when(plugin.getTeamManager().getTeamList()).thenReturn(List.of());
        when(manager.getMapConfig("missing")).thenReturn(null);
        doReturn(mock(ArenaSlot.class)).when(manager).getArea("small");
        when(manager.getArea("small").hasPublishedTemplate()).thenReturn(true);
        when(manager.getMapConfig("small").formalCapacity(1))
                .thenReturn(FormalCapacity.teams(12, "team-spawn-points"));
        assertDoesNotThrow(() -> FormalMapAudit.run(plugin));
        verify(plugin.getLogger()).warning(contains("missing"));
        verify(plugin.getLogger()).warning(contains("unpublished"));
        verify(plugin.getLogger()).warning(contains("requiredTeams=16"));
        verify(plugin.getLogger(), times(3)).warning(anyString());
    }

    @Test
    void automaticSelectionDropsOneBasinButKeepsFourForAllThreeRounds() throws Exception {
        ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var game = GameTypeEnum.HotyCodyDusky;
        var manager = plugin.getGameManager().getAreaManager(game);
        var maps = List.of("trial_zone", "area");
        when(manager.getAreaNameList()).thenReturn(maps);
        when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game)).thenReturn(maps);
        var teams = new ArrayList<ChampionshipTeam>();
        for (int i = 0; i < 16; i++) {
            var team = mock(ChampionshipTeam.class);
            when(team.getId()).thenReturn(i);
            when(team.getMembers())
                    .thenReturn(
                            java.util.Set.of(
                                    new UUID(i, 0),
                                    new UUID(i, 1),
                                    new UUID(i, 2),
                                    new UUID(i, 3)));
            teams.add(team);
        }
        when(plugin.getTeamManager().getTeamList()).thenReturn(teams);
        when(plugin.getGameManager().admission().targets(GameRunMode.EVENT))
                .thenReturn(new StartTargets(s -> true));
        for (var name : maps) {
            var slot = mock(ArenaSlot.class);
            int count = name.equals("area") ? 4 : 1;
            when(slot.subArenaCount()).thenReturn(count);
            when(slot.getGameStageEnum()).thenReturn(GameStageEnum.WAITING);
            when(slot.subArenaPolicy())
                    .thenReturn(
                            ink.ziip.championshipscore.spi.game.SubArenaPolicy.PARTITIONED_GRID);
            when(slot.playableSubArenaIndices())
                    .thenReturn(java.util.stream.IntStream.range(0, count).boxed().toList());
            doReturn(List.of(slot)).when(manager).getMapInstances(name);
            when(manager.getMapConfig(name).formalCapacity(anyList()))
                    .thenReturn(FormalCapacity.players(16 * count, "formal-max-players-per-arena"));
            when(plugin.getPrepareSessionManager().canStart(game, name)).thenReturn(true);
            when(plugin.getPrepareSessionManager().canStart(game, name, GameRunMode.EVENT))
                    .thenReturn(true);
        }
        assertTrue(FormalEventMapResolver.hasCapacity(plugin, game, teams));
        var plan =
                FormalEventMapResolver.plan(
                        plugin,
                        new GameStartArguments(game, null, List.of(), ArenaSelection.auto()));
        assertEquals(3, plan.rounds().size());
        for (var round : plan.rounds()) {
            assertEquals("area", round.name());
            assertEquals(List.of(0, 1, 2, 3), round.arenas().indices());
        }
        when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game))
                .thenReturn(List.of("trial_zone"));
        assertFalse(FormalEventMapResolver.hasCapacity(plugin, game, teams));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        FormalEventMapResolver.plan(
                                plugin,
                                new GameStartArguments(
                                        game, null, List.of(), ArenaSelection.auto())));
        var warnings = new ArrayList<String>();
        var forced =
                FormalEventMapResolver.plan(
                        plugin,
                        new GameStartArguments(
                                game, "trial_zone", List.of(), ArenaSelection.auto()),
                        warnings::add);
        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains("requiredPlayers=64"));
        assertEquals(List.of(0), forced.rounds().getLast().arenas().indices());
    }
}
