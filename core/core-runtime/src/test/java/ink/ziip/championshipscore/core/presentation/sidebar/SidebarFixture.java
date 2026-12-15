package ink.ziip.championshipscore.core.presentation.sidebar;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.entity.Player;

import java.util.*;

public final class SidebarFixture {
    private SidebarFixture() {}

    public static List<String> expandRanking(
            ArenaSlot<?> area,
            SidebarConfiguration config,
            Map<String, String> values,
            List<String> lines) {
        var sidebar = contribution(config, GameTypeEnum.Bingo, values, null, lines);
        area.contributeSidebar(sidebar);
        return sidebar.expand("{ranking}");
    }

    public static SidebarContribution contribution(
            SidebarConfiguration config,
            GameTypeEnum game,
            Map<String, String> values,
            ChampionshipTeam team,
            List<String> lines) {
        var id = UUID.randomUUID();
        return new SidebarContribution(
                config,
                config.game(game),
                values,
                proxy(Player.class, (p, m, a) -> m.getName().equals("getUniqueId") ? id : null),
                team,
                team == null,
                lines,
                lines.size());
    }
}
