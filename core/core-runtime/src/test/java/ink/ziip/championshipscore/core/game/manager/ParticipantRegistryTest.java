package ink.ziip.championshipscore.core.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;

import org.junit.jupiter.api.Test;

import java.util.*;

class ParticipantRegistryTest {
    private final ParticipantRegistry registry = new ParticipantRegistry();
    private final UUID id = UUID.randomUUID();
    private final ChampionshipTeam team = new Team(id);

    private static final class Team extends ChampionshipTeam {
        Team(UUID player) {
            super(-1, "red", "red", "#ff0000", Set.of(player), null);
        }
    }

    private static TestArena area(GameRunMode mode) throws Exception {
        var area = allocate(TestArena.class);
        set(area, "gameTypeEnum", GameTypeEnum.RiptideRush);
        ink.ziip.championshipscore.support.TestObjects.gameMode(area, mode);
        return area;
    }

    @Test
    void delayedStopRestoresOnlyPartiesStillWaitingForQueueCommit() throws Exception {
        var departed = UUID.randomUUID();
        var players = Set.of(departed, id);
        assertTrue(registry.presence.queue(players, GameTypeEnum.RiptideRush));
        var admission = registry.claim(area(GameRunMode.DAILY), List.of(team), players, false);
        registry.release(admission, ParticipantRegistry.Exit.FINISHED, Set.of(id));
        assertEquals(GameTypeEnum.RiptideRush, registry.presence.presenceOf(id).queuedGame());
        assertFalse(registry.presence.isOccupied(departed));
        assertTrue(registry.release(admission, ParticipantRegistry.Exit.ROLLBACK).isEmpty());
        assertFalse(registry.presence.isOccupied(departed));
    }

    @Test
    void oldCompletionCannotReleaseReusedSlotOrRebuiltMap() throws Exception {
        var slot = area(GameRunMode.DAILY);
        var first = registry.claim(slot, List.of(team), List.of(id), false);
        assertEquals(Set.of(id), registry.release(first, ParticipantRegistry.Exit.FINISHED));
        var second = registry.claim(slot, List.of(team), List.of(id), false);
        assertTrue(registry.release(first, ParticipantRegistry.Exit.ROLLBACK).isEmpty());
        assertTrue(registry.detach(first, List.of(id)).isEmpty());
        assertSame(slot, registry.playerArea(UUID.fromString(id.toString())));
        assertSame(slot, registry.teamArea(team));
        registry.clear();
        var replacement = area(GameRunMode.DAILY);
        registry.claim(replacement, List.of(team), List.of(id), false);
        assertTrue(registry.release(second, ParticipantRegistry.Exit.NEXT_ROUND).isEmpty());
        assertSame(replacement, registry.playerArea(id));
        assertNull(registry.waitingArea(id));
    }

    @Test
    void overlappingClaimDoesNotPublishAnyPartOfRoster() throws Exception {
        var slot = area(GameRunMode.GAME);
        var other = area(GameRunMode.GAME);
        var extra = UUID.randomUUID();
        var otherTeam = new Team(extra);
        var owner = registry.claim(slot, List.of(team), List.of(id), false);
        assertThrows(
                IllegalStateException.class,
                () -> registry.claim(other, List.of(otherTeam), List.of(extra, id), false));
        assertSame(slot, registry.playerArea(id));
        assertNull(registry.current(other));
        assertNull(registry.teamArea(otherTeam));
        assertNull(registry.playerArea(extra));
        registry.detach(owner, Set.of(id));
        registry.claim(other, List.of(otherTeam), List.of(extra, id), false);
        assertTrue(registry.release(owner, ParticipantRegistry.Exit.FINISHED).isEmpty());
        assertSame(other, registry.playerArea(id));
    }

    @Test
    void failedHandoffRestoresOnlyMatchingRoundHolds() throws Exception {
        for (GameRunMode mode : List.of(GameRunMode.EVENT, GameRunMode.TEST_EVENT)) {
            var previous = area(mode);
            var next = area(mode);
            var first = registry.claim(previous, List.of(team), List.of(id), true);
            registry.release(first, ParticipantRegistry.Exit.NEXT_ROUND);
            assertSame(previous, registry.teamArea(team));
            assertNull(registry.playerArea(id));
            for (GameRunMode requested : GameRunMode.values())
                assertEquals(
                        requested != mode,
                        registry.unavailable(id, GameTypeEnum.RiptideRush, requested, false));
            assertTrue(registry.unavailable(id, GameTypeEnum.TNTRun, mode, false));
            assertThrows(
                    IllegalStateException.class,
                    () -> registry.claim(next, List.of(team), List.of(id), true));
            var attempted = registry.claim(next, List.of(team), List.of(id), false);
            assertNull(registry.waitingArea(id));
            registry.release(attempted, ParticipantRegistry.Exit.ROLLBACK);
            assertSame(previous, registry.waitingArea(id));
            var retry = registry.claim(next, List.of(team), List.of(id), false);
            registry.release(retry, ParticipantRegistry.Exit.FINISHED);
            assertNull(registry.teamArea(team));
        }
    }
}
