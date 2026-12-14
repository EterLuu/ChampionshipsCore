package ink.ziip.championshipscore.api.team;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class TeamMaterialsTest {
    @Test
    void everyDocumentedTeamColorResolvesItsHarnessAndBlocks() {
        for (var name : TeamColors.names()) {
            var team = new ChampionshipTeam(1, "QA", name, "#000000", null);
            for (String suffix : java.util.List.of("HARNESS", "WOOL", "CONCRETE"))
                assertSame(
                        Material.valueOf(name.toUpperCase(java.util.Locale.ROOT) + "_" + suffix),
                        team.coloredMaterial(suffix));
        }
    }
}
