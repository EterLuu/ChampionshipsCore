package ink.ziip.championshipscore.core.presentation.sidebar;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorFocus;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.spi.game.*;
import ink.ziip.championshipscore.support.BundledYaml;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class DualModeSidebarTest {
    private static void clean(Component line) {
        String text = PlainTextComponentSerializer.plainText().serialize(line);
        assertFalse(text.matches(".*(\\{[^}]*}|§|&[a-fA-F0-9k-orK-OR#]).*"), text);
    }

    @Test
    void nonGameBoardsIncludeFullVoteAndMapWindows() throws Exception {
        var config = SidebarConfiguration.parse(BundledYaml.load("scoreboards.yml"));
        var fields = new HashMap<String, Component>();
        for (String key :
                ("""
                lobby.round-total lobby.round-max lobby.round-weight lobby.player-points lobby.player-rank lobby.team-points lobby.team-rank viewer.team
                vote.round vote.round-max vote.weight vote.time vote.turnout vote.my-choice vote.rank vote.game vote.count
                daily.selected-game daily.queue-state daily.party-leader daily.party-size daily.queue-players daily.countdown
                world.name map.count map.publish-status map.runtime-status map.revision map.name
                edit.game edit.map edit.world edit.world-status edit.progress-color edit.done edit.total edit.error-color edit.errors edit.publish-status edit.revision edit.warning
                """)
                        .strip()
                        .split("\\s+")) fields.put("{" + key + "}", Component.text("sample"));
        for (var board :
                List.of(
                        config.lobby(),
                        config.voting(),
                        config.dailyLobby(),
                        config.mapStatus(),
                        config.mapEdit())) {
            for (boolean spectator : List.of(true, false)) {
                clean(ComponentTemplates.render(board.title(), fields));
                var expanded = new ArrayList<String>();
                for (String row : board.lines(spectator))
                    switch (row) {
                        case "{vote.top-entries}" ->
                                expanded.addAll(Collections.nCopies(4, config.votingEntry()));
                        case "{map.entries}" ->
                                expanded.addAll(
                                        Collections.nCopies(
                                                4,
                                                config.mapPresentation()
                                                        .mapEntry(
                                                                GameTypeEnum.Bingo,
                                                                "{map.name}",
                                                                true,
                                                                true)));
                        default -> expanded.add(row);
                    }
                assertTrue(expanded.size() <= 15, expanded.toString());
                expanded.forEach(line -> clean(ComponentTemplates.render(line, fields)));
            }
        }
    }

    @Test
    void heldSpectatorUsesLobbyBetweenFormalRoundsAfterSessionRelease() throws Exception {
        var config = SidebarConfiguration.parse(BundledYaml.load("scoreboards.yml"));
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(plugin.getTeamManager().getTeamByPlayer(player)).thenReturn(null);
        var slot = mock(ArenaSlot.class);
        when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.TNTRun);
        var board =
                new CoreSidebarManager(plugin)
                        .renderGame(
                                player,
                                new CoreSidebarManager.GameView(slot, true, SidelineReason.WAITING),
                                config);
        assertEquals(config.lobby().lines().size(), board.lines().size());
        board.lines().forEach(DualModeSidebarTest::clean);
        verify(slot, never()).contributeSidebar(any());
    }

    @Test
    void everyGameRendersPersonalFollowAndOverviewWithFullDynamicRows() throws Exception {
        var config = SidebarConfiguration.parse(BundledYaml.load("scoreboards.yml"));
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var teams =
                IntStream.rangeClosed(1, 16)
                        .mapToObj(
                                i ->
                                        (ChampionshipTeam)
                                                new ChampionshipTeam(
                                                        i, "Team" + i, "red", "", null) {})
                        .toList();
        var own = teams.getLast();
        when(plugin.getTeamManager().getTeamByPlayer(player)).thenReturn(own);
        var manager = new CoreSidebarManager(plugin);
        var holders = IntStream.range(0, 64).mapToObj(i -> UUID.randomUUID()).toList();
        for (var type : GameTypeEnum.values()) {
            var slot = mock(ArenaSlot.class, RETURNS_DEEP_STUBS);
            when(slot.getGameTypeEnum()).thenReturn(type);
            when(slot.getGameConfig().getConfigName()).thenReturn("Test");
            when(slot.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
            when(slot.getRunMode()).thenReturn(GameRunMode.GAME);
            when(slot.getGameTeams()).thenReturn(teams);
            when(slot.getPlayerPointsSnapshot()).thenReturn(Map.of(id, 81d));
            doAnswer(
                            invocation -> {
                                SidebarContribution view = invocation.getArgument(0);
                                view.matchup(teams.getFirst(), own);
                                // Only game-specific scalar facts are stubbed. Unknown placeholders
                                // must survive and fail.
                                for (String key :
                                        ("""
                                        acerace.checkpoint acerace.finished acerace.lap-times acerace.lap acerace.position battlebox.kit battlebox.wool
                                        buildmart.completed buildmart.golden-blueprint buildmart.stars conquest.next conquest.score conquest.state
                                        frosthunter.prey frosthunter.players frosthunter.teams frosthunter.ring
                                        craftingfeast.completed craftingfeast.delivered craftingfeast.missed craftingfeast.rating craftingfeast.score craftingfeast.streak
                                        decarnival.egg decarnival.left-points decarnival.right-points decarnival.round
                                        dodgebolt.left-alive dodgebolt.left-team dodgebolt.left-wins dodgebolt.right-alive dodgebolt.right-team dodgebolt.right-wins dodgebolt.round dodgebolt.shots
                                        frostbite.kills frostbite.state hoty.alive-players hoty.alive-teams hoty.holder-count hoty.phase hoty.skill hoty.state
                                        laserbox.kills laserbox.left-progress laserbox.right-progress lasershowdown.kills parkourtag.role parkourtag.runners parkourtag.status
                                        parkourwarrior.main-total parkourwarrior.star2 parkourwarrior.star3 parkourwarrior.star4 parkourwarrior.star5
                                        parkourwarrior.sub1 parkourwarrior.sub2 parkourwarrior.sub3 parkourwarrior.sub4
                                        riptide.alive riptide.challenge riptide.progress robot.room skyisland.alive skyisland.border-distance skyisland.teams
                                        sulfursoccer.left-goals sulfursoccer.right-goals sulfursoccer.state sulfursoccer.target tgttos.arrived tgttos.team-remaining tntrun.alive tntrun.rain-countdown viewer.tasks
                                        """)
                                                .strip()
                                                .split("\\s+")) view.put(key, "sample");
                                if (view.hasSlot("{ranking}"))
                                    view.ranking(teams, t -> 12, t -> 4, false);
                                if (view.hasSlot("{hoty.holders}"))
                                    view.holders(holders, u -> "Holder");
                                return null;
                            })
                    .when(slot)
                    .contributeSidebar(any());
            when(plugin.getPlayerManager().getPlayerName(id)).thenReturn("Target");
            for (int mode = 0; mode < 3; mode++) {
                when(plugin.getGameManager().getSpectatorManager().focus(player, slot))
                        .thenReturn(
                                mode == 1
                                        ? new SpectatorFocus(3, own, id)
                                        : SpectatorFocus.OVERVIEW);
                var reason = mode == 2 ? SidelineReason.ELIMINATED : null;
                var board =
                        manager.renderGame(
                                player,
                                new CoreSidebarManager.GameView(slot, mode != 0, reason),
                                config);
                clean(board.title());
                assertTrue(board.lines().size() <= 15);
                board.lines().forEach(DualModeSidebarTest::clean);
                var text =
                        board.lines().stream()
                                .map(PlainTextComponentSerializer.plainText()::serialize)
                                .toList();
                assertTrue(text.getLast().contains("HAMMER"), type + " " + text);
                assertEquals(
                        mode == 2,
                        text.stream().anyMatch(line -> line.contains("已出局")),
                        type + " " + text);
                assertEquals(
                        mode == 1,
                        text.stream().anyMatch(line -> line.endsWith("• 观战")),
                        type + " " + text);
                if (mode == 2)
                    assertTrue(
                            text.stream()
                                    .anyMatch(
                                            line ->
                                                    line.contains("你的身份")
                                                            && line.contains("Team16")),
                            type + " " + text);
                if (type == GameTypeEnum.MineHunt) {
                    assertEquals(
                            mode != 1,
                            text.stream().anyMatch(line -> line.contains("Team16")),
                            type + " " + text);
                    assertFalse(
                            text.stream().anyMatch(line -> line.contains("81")), type + " " + text);
                } else if (mode == 0
                        && type != GameTypeEnum.SulfurSoccer
                        && type != GameTypeEnum.Dodgebolt)
                    assertTrue(
                            text.stream().anyMatch(line -> line.contains("81")), type + " " + text);
                if (config.game(type).base().lines(mode != 0).contains("{ranking}"))
                    assertEquals(15, text.size());
            }
        }
    }
}
