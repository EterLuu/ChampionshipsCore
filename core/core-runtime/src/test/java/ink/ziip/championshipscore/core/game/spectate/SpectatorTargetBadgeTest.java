package ink.ziip.championshipscore.core.game.spectate;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.support.TestPairedArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class SpectatorTargetBadgeTest {
    @Test
    void menuSeparatesSidelinedCompetitorsFromGuestsAndTeammates() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var games = allocate(GameManager.class);
        set(plugin, "gameManager", games);
        var spectators = games.getSpectatorManager();
        set(spectators, "loaded", true);
        ArenaSlot<?> area = allocate(TestPairedArena.class);
        var competitor = UUID.randomUUID();
        var guest = UUID.randomUUID();
        new ParticipantFixture(games).claim(area, competitor);
        SpectatorFixture.assign(games, guest, area);

        assertEquals("", spectators.targetBadge(competitor, false));
        assertEquals(
                MessageConfig.codeText("spectator.teammate-badge"),
                spectators.targetBadge(competitor, true));
        assertEquals(
                MessageConfig.codeText("spectator.viewer-badge"),
                spectators.targetBadge(guest, false));
        games.presence().sideline(competitor, area, SidelineReason.RESPAWNING);
        assertTrue(spectators.targetBadge(competitor, true).contains("待复活"));
        games.presence().sideline(competitor, area, SidelineReason.FINISHED);
        assertTrue(spectators.targetBadge(competitor, false).contains("已完成"));
    }
}
