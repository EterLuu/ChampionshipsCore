package ink.ziip.championshipscore.core.presentation.sidebar;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;

public final class SidebarFixture {
    private SidebarFixture() {}

    public static List<String> expandRanking(
            ArenaSlot<?> area,
            SidebarConfiguration config,
            Map<String, String> values,
            List<String> lines) {
        var sidebar =
                new SidebarContribution(
                        config,
                        config.game(GameTypeEnum.Bingo),
                        values,
                        UUID.randomUUID(),
                        null,
                        true,
                        lines,
                        lines.size());
        area.contributeSidebar(sidebar);
        return sidebar.expand("{ranking}");
    }
}
