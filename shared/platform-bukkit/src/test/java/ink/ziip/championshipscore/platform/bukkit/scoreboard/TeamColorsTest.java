package ink.ziip.championshipscore.platform.bukkit.scoreboard;

import static org.junit.jupiter.api.Assertions.*;

import net.kyori.adventure.text.format.NamedTextColor;

import org.bukkit.Color;
import org.junit.jupiter.api.Test;

class TeamColorsTest {
    @Test
    void rosterFormatsResolveToTheSameRgbForCardsAndEquipment() {
        for (String code : new String[] {"&6", "&#FFAA00", "#ffaa00", "FFAA00"}) {
            assertEquals(NamedTextColor.GOLD.value(), TeamColors.parse(code).value());
            assertEquals(0xffaa00, TeamColors.fromHex(code).asRGB());
        }
        assertEquals(0, TeamColors.parse("&0").value());
    }

    @Test
    void missingAndInvalidColorsRetainTheCallersFallback() {
        assertNull(TeamColors.parse(null));
        assertNull(TeamColors.parse("invalid"));
        assertEquals(Color.BLACK, TeamColors.fromHex("zzzzzz"));
    }
}
