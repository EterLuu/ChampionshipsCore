package ink.ziip.championshipscore.core.integration.papi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

class ChampionshipPlaceholderTest {
    @Test
    void tabSuffixNamesTheReasonAndStaysEmptyForPlayersAndGuests() {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var actors = new ActorPresenceRegistry();
        when(plugin.getGameManager().presence()).thenReturn(actors);
        var area = mock(ArenaSlot.class);
        when(area.getRunMode()).thenReturn(GameRunMode.EVENT);
        when(area.getGameTypeEnum()).thenReturn(GameTypeEnum.LaserBox);
        var id = UUID.randomUUID();
        var player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(id);
        var placeholder = new ChampionshipPlaceholder(plugin);

        for (String key :
                List.of("tab_prefix", "tab_suffix", "tab_name_color", "tab_footer_status"))
            assertEquals("", placeholder.onRequest(null, key));
        assertEquals("", placeholder.onRequest(player, "tab_suffix"));
        actors.watch(id, area);
        assertEquals("", placeholder.onRequest(player, "tab_suffix"));
        actors.clear();

        actors.claim(area, List.of(id), false);
        assertEquals("", placeholder.onRequest(player, "tab_suffix"));
        Map.of(
                        SidelineReason.RESPAWNING, " 待复活",
                        SidelineReason.ELIMINATED, " 已出局",
                        SidelineReason.FINISHED, " 已完成",
                        SidelineReason.WAITING, " 等待中")
                .forEach(
                        (reason, label) -> {
                            actors.sideline(id, area, reason);
                            assertEquals(
                                    label,
                                    ChatColor.stripColor(
                                            placeholder.onRequest(player, "tab_suffix")));
                        });
        actors.returnToField(id, area);
        assertEquals("", placeholder.onRequest(player, "tab_suffix"));
    }
}
