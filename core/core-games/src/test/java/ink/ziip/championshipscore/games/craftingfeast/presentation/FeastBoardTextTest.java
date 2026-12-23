package ink.ziip.championshipscore.games.craftingfeast.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.junit.jupiter.api.Test;

class FeastBoardTextTest {
    @Test
    void measuresTheDefaultFontIncludingBoldAndTags() {
        assertEquals(12, FeastBoardText.width("<primary>#7"));
        assertEquals(14, FeastBoardText.width("<primary><bold>#7</bold>"));
        assertEquals(18, FeastBoardText.width("<muted>堂食"));
        assertEquals(20, FeastBoardText.width("<accent><bold>堂食</bold>"));
        assertEquals(20, FeastBoardText.width("#7<accent>★"));
    }

    @Test
    void everyRowIsExactlyAsWideAsTheBoard() {
        for (int number = 1; number < 2000; number = number * 3 + 1)
            for (String badge : new String[] {"", "<accent>★", "<special>✦", "<info>?", " ✔"})
                for (int seconds : new int[] {5, 28, 105}) {
                    String left = "<primary>#" + number + badge;
                    String right = "<success>" + seconds + "s";
                    String row = FeastBoardText.row(left, right, 96);
                    assertEquals(96, FeastBoardText.width(row), row);
                    String shown = LegacyText.plainText(row);
                    assertTrue(shown.startsWith("#" + number));
                    assertTrue(shown.endsWith(seconds + "s"));
                }
        assertEquals(96, FeastBoardText.width(FeastBoardText.row("<bold>外卖</bold>", "", 96)));
    }

    @Test
    void textsThatFillTheRowStayApart() {
        assertEquals("ab cd", LegacyText.plainText(FeastBoardText.row("ab", "cd", 10)));
    }
}
