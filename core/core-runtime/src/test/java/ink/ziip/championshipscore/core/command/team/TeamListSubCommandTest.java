package ink.ziip.championshipscore.core.command.team;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.support.MessageConfigurations;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class TeamListSubCommandTest {
    @Test
    void wholeDefaultRowsRetainLabelsCountsColorsAndEmptyNames() throws Exception {
        MessageConfigurations.defaults().loadFromConfiguration(new YamlConfiguration());
        assertEquals(
                "\n"
                        + "<reset>&cRed <subtle>(2/3 在线)\n"
                        + "  <success>在线: <primary>Alice<muted>, <primary>Bob\n"
                        + "  <danger>离线: <primary>Cleo",
                TeamListSubCommand.formatTeam("&cRed", List.of("Alice", "Bob"), List.of("Cleo")));
        assertEquals(
                "\n"
                        + "<reset>&cRed <subtle>(0/0 在线)\n"
                        + "  <success>在线: <primary><subtle>无\n"
                        + "  <danger>离线: <primary><subtle>无",
                TeamListSubCommand.formatTeam("&cRed", List.of(), List.of()));
        assertEquals("\n<subtle>共 2 支队伍，2/3 名成员在线", TeamListSubCommand.formatSummary(2, 2, 3));
    }

    @Test
    void configuredOrderSeparatorsAndEmptyTemplatesAreNotReinterpreted() throws Exception {
        var config = MessageConfigurations.defaults();
        var document = new YamlConfiguration();
        document.set(
                "team.list.row",
                "%offline-names% | %team% | %online-names% (%online-count%/%member-count%)");
        document.set("team.list.names-separator", " / ");
        document.set("team.list.empty", "empty %team%");
        document.set("team.list.summary", "%members%/%online% in %teams%");
        config.loadFromConfiguration(document);
        assertEquals(
                "empty %team% | Team%online-count% | A%team% / B (2/2)",
                TeamListSubCommand.formatTeam(
                        "Team%online-count%", List.of("A%team%", "B"), List.of()));
        assertEquals("8/3 in 4", TeamListSubCommand.formatSummary(4, 3, 8));
        document.set("team.list.row", "");
        document.set("team.list.summary", "");
        config.loadFromConfiguration(document);
        assertEquals("", TeamListSubCommand.formatTeam("team", List.of("a"), List.of()));
        assertEquals("", TeamListSubCommand.formatSummary(1, 1, 1));
        document.set("team.list.row", 42);
        assertThrows(IllegalArgumentException.class, () -> config.loadFromConfiguration(document));
        assertEquals("", TeamListSubCommand.formatTeam("team", List.of("a"), List.of()));
    }
}
