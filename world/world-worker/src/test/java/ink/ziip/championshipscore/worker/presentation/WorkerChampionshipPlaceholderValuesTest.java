package ink.ziip.championshipscore.worker.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation.Sideline;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.*;
import java.util.stream.Stream;

class WorkerChampionshipPlaceholderValuesTest {
    @Test
    void frozenCustomPlayerFormatsApplyToBothDailyAndChampionshipRoles() {
        var format =
                new ink.ziip.championshipscore.shared.presentation.PlayerTextFormat(
                        "<%label%> ", "Game %game%", "&7", "%player%", "%message%", "%message%");
        var values = new HashMap<>(PRESENTATION.messages());
        values.putAll(format.attributes());
        var frozen = new WorldMatchPresentation(values);
        values.put("presentation.player.prefix", "changed");
        assertEquals(
                "<Game 宾果时速> ",
                WorkerChampionshipPlaceholderValues.resolve(
                        PLAYER, TEAM, frozen, "tab_prefix", true, false, null));
        assertEquals(
                "<§x§f§f§f§5§6§6金队> ",
                WorkerChampionshipPlaceholderValues.resolve(
                        PLAYER, TEAM, frozen, "tab_prefix", false, false, null));
        assertEquals(
                "§7",
                WorkerChampionshipPlaceholderValues.resolve(
                        null, null, frozen, "tab_name_color", true, false, null));
        assertEquals(
                "§x§f§f§f§5§6§6",
                WorkerChampionshipPlaceholderValues.resolve(
                        PLAYER, TEAM, frozen, "tab_name_color", true, false, null));
    }

    @Test
    void incompleteSidelineLabelsFailBeforeAMatchStarts() {
        var fields =
                Map.of(
                        "spectator.viewer-badge",
                        "[Viewer]",
                        "spectator.waiting-badge",
                        "[Waiting]",
                        "spectator.eliminated-badge",
                        "[Out]",
                        "tab.eliminated-status",
                        " Out",
                        "tab.waiting-status",
                        " Waiting",
                        "sidebar.eliminated-status",
                        " Out",
                        "sidebar.waiting-status",
                        " Waiting");
        var presentation = new WorldMatchPresentation(fields);
        presentation.requireSidelineLabels();
        assertEquals(
                "[Viewer]",
                WorkerChampionshipPlaceholderValues.resolve(
                        SPECTATOR, null, presentation, "tab_prefix", true, false, null));
        assertEquals(
                "§x§8§8§8§8§8§8",
                WorkerChampionshipPlaceholderValues.resolve(
                        SPECTATOR, null, presentation, "tab_name_color", true, false, null));
        assertEquals(
                "§x§7§7§7§7§7§7",
                WorkerChampionshipPlaceholderValues.resolve(
                        SPECTATOR,
                        null,
                        presentation,
                        "tab_name_color",
                        false,
                        false,
                        Sideline.ELIMINATED));
        assertEquals(
                "[Out]",
                WorkerMenuService.targetBadge(presentation, SPECTATOR, Sideline.ELIMINATED));
        assertEquals(
                "[Waiting]", WorkerMenuService.targetBadge(presentation, PLAYER, Sideline.WAITING));
        assertEquals("[Viewer]", WorkerMenuService.targetBadge(presentation, SPECTATOR, null));
        assertEquals("", WorkerMenuService.targetBadge(presentation, PLAYER, null));
        for (String missing : fields.keySet()) {
            var partial = new HashMap<>(fields);
            partial.remove(missing);
            var error =
                    assertThrows(
                            IllegalArgumentException.class,
                            new WorldMatchPresentation(partial)::requireSidelineLabels);
            assertTrue(error.getMessage().contains(missing));
        }
    }

    @Test
    void tabSuffixUsesFrozenSidelineText() {
        var frozen =
                new WorldMatchPresentation(
                        Map.of("tab.eliminated-status", " Out", "tab.waiting-status", " Waiting"));
        assertEquals(
                " Out",
                WorkerChampionshipPlaceholderValues.resolve(
                        SPECTATOR, null, frozen, "tab_suffix", true, false, Sideline.ELIMINATED));
        assertEquals(
                " Waiting",
                WorkerChampionshipPlaceholderValues.resolve(
                        PLAYER, TEAM, frozen, "tab_suffix", false, false, Sideline.WAITING));
    }

    @Test
    void formalModeAdminAlwaysUsesAdminTagEvenWhenInTeam() {
        assertEquals(
                "§x§b§a§b§a§b§a[§x§f§f§6§b§2§6管理员§x§b§a§b§a§b§a]§r ",
                WorkerChampionshipPlaceholderValues.resolve(
                        PLAYER, TEAM, PRESENTATION, "tab_prefix", false, true, null));
        assertEquals(
                "§x§b§a§b§a§b§a[§x§f§f§f§5§6§6宾果时速§x§b§a§b§a§b§a]§r ",
                WorkerChampionshipPlaceholderValues.resolve(
                        PLAYER, TEAM, PRESENTATION, "tab_prefix", true, true, null));
    }

    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final WorldMatchPresentation PRESENTATION =
            new WorldMatchPresentation(
                    Map.of(
                            "game.name",
                            "宾果时速",
                            "papi.none",
                            "无",
                            "papi.spectator",
                            "旁观",
                            "presentation.daily-game",
                            "&6%game%",
                            "presentation.tab.team-footer",
                            "&f队伍: %team% &f| 积分: %points%",
                            "presentation.tab.daily-team-footer",
                            "&f队伍: %team%",
                            "presentation.tab.current-game-footer",
                            "&f当前游戏: &b%game%"));
    private static final TeamSnapshot TEAM =
            new TeamSnapshot(3, "金队", "YELLOW", "&#fff566", List.of(PLAYER_ID), 1234.5D);
    private static final PlayerSnapshot PLAYER =
            new PlayerSnapshot(PLAYER_ID, "Player", ParticipantRole.PLAYER, 3, true, 321.5D);

    private static final PlayerSnapshot SPECTATOR =
            new PlayerSnapshot(PLAYER_ID, "Viewer", ParticipantRole.SPECTATOR, null, false, 0D);

    static Stream<Arguments> placeholders() {
        return Stream.of(
                // Championship player: Core identity, rounded points and team tab prefix.
                Arguments.of(PLAYER, TEAM, false, "player_team_name_no_color", "金队"),
                Arguments.of(PLAYER, TEAM, false, "player_team_name", "§x§f§f§f§5§6§6金队"),
                Arguments.of(PLAYER, TEAM, false, "player_team_color_code", "&#fff566"),
                Arguments.of(PLAYER, TEAM, false, "player_team_color", "YELLOW"),
                Arguments.of(PLAYER, TEAM, false, "player_points", "322"),
                Arguments.of(PLAYER, TEAM, false, "player_team_points", "1235"),
                Arguments.of(PLAYER, TEAM, false, "tab_name_color", "§x§f§f§f§5§6§6"),
                Arguments.of(
                        PLAYER,
                        TEAM,
                        false,
                        "tab_footer_status",
                        "§f队伍: §x§f§f§f§5§6§6金队 §f| 积分: 1235"),
                Arguments.of(
                        PLAYER,
                        TEAM,
                        false,
                        "tab_prefix",
                        "§x§b§a§b§a§b§a[§x§f§f§f§5§6§6金队§x§b§a§b§a§b§a]§r "),
                Arguments.of(PLAYER, TEAM, false, "player_rank", null),
                Arguments.of(PLAYER, TEAM, false, "tab_suffix", ""),
                Arguments.of(SPECTATOR, null, true, "tab_suffix", ""),
                // Championship spectator: Core fallback text and zero points.
                Arguments.of(SPECTATOR, null, false, "player_team_name", "旁观"),
                Arguments.of(SPECTATOR, null, false, "player_team_color", "无"),
                Arguments.of(SPECTATOR, null, false, "player_team_points", "0"),
                Arguments.of(SPECTATOR, null, false, "tab_name_color", "§x§e§d§e§d§e§d"),
                // DAILY player: temporary color team without championship points.
                Arguments.of(PLAYER, TEAM, true, "player_team_name", "§x§f§f§f§5§6§6金队"),
                Arguments.of(PLAYER, TEAM, true, "player_team_color", "YELLOW"),
                Arguments.of(PLAYER, TEAM, true, "player_team_points", "0"),
                Arguments.of(
                        PLAYER,
                        TEAM,
                        true,
                        "tab_prefix",
                        "§x§b§a§b§a§b§a[§x§f§f§f§5§6§6宾果时速§x§b§a§b§a§b§a]§r "),
                Arguments.of(PLAYER, TEAM, true, "tab_footer_status", "§f队伍: §x§f§f§f§5§6§6金队"),
                Arguments.of(PLAYER, TEAM, true, "tab_name_color", "§x§f§f§f§5§6§6"),
                // DAILY spectator: the same game identity as Core.
                Arguments.of(
                        SPECTATOR,
                        null,
                        true,
                        "tab_prefix",
                        "§x§b§a§b§a§b§a[§6宾果时速§x§b§a§b§a§b§a]§r "),
                Arguments.of(SPECTATOR, null, true, "tab_footer_status", "§f当前游戏: §b宾果时速"));
    }

    @ParameterizedTest(name = "{0} daily={2} {3}")
    @MethodSource("placeholders")
    void resolvesCoreIdentityPointsAndTabTextForEveryRoleAndMode(
            PlayerSnapshot player,
            TeamSnapshot team,
            boolean daily,
            String params,
            String expected) {
        assertEquals(
                expected,
                WorkerChampionshipPlaceholderValues.resolve(
                        player, team, PRESENTATION, params, daily, false, null));
    }
}
