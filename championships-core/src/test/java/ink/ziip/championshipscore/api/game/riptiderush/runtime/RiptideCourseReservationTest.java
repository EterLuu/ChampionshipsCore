package ink.ziip.championshipscore.api.game.riptiderush.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.riptiderush.support.RiptideTestFixtures;
import ink.ziip.championshipscore.api.game.start.ArenaSelection;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;
import ink.ziip.championshipscore.api.game.start.StartTargets;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;

class RiptideCourseReservationTest {
    private final StartTargets targets = new StartTargets(slot -> true);

    private final UUID event = UUID.randomUUID();
    private final UUID scoring = UUID.randomUUID();
    private final GameExecutionContext owner = GameExecutionContext.formalRun(event, scoring, 2);

    @Test
    void onlyTheRightFormalRoundCanUseAReadyCourse() throws Exception {
        var area = idleArea();
        var other = idleArea();
        var reservation = reserve(area, owner);
        assertFalse(area.mayStart(owner));
        assertFalse(area.canSaveMap());
        var outsider = GameExecutionContext.forRunMode(GameRunMode.TEST_EVENT);
        assertTrue(other.mayStart(outsider));
        assertEquals(
                List.of(other),
                targets.forGame(
                        GameTypeEnum.RiptideRush, List.of(area, other), 1, ArenaSelection.all()));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        targets.forGame(
                                GameTypeEnum.RiptideRush, List.of(area), 1, ArenaSelection.all()));
        assertThrows(IllegalArgumentException.class, () -> area.new CourseReservation(outsider));
        readiness(reservation).complete(true);
        assertTrue(area.mayStart(owner));
        assertFalse(area.mayStart(GameExecutionContext.formalRun(event, scoring, 3)));
        assertFalse(area.mayStart(GameExecutionContext.formalRun(UUID.randomUUID(), scoring, 2)));
        var team =
                new ChampionshipTeam(
                        1, "test", "red", "#ffffff", Set.of(UUID.randomUUID()), null) {};
        area.prepareRunMode(GameRunMode.TEST_EVENT);
        assertFalse(area.tryStartGame(List.of(team)));
        assertFalse(area.tryStartGame(List.of(team), List.copyOf(team.getMembers())));
        assertEquals(GameStageEnum.WAITING, area.getGameStageEnum());
        assertTrue(area.mayStart(owner));
    }

    @Test
    void cancellationInvalidatesOnlyTheOldPreparationAndNeverClaimsItsSuccessor() throws Exception {
        var area = idleArea();
        var server = field(Bukkit.class, "server");
        var previous = server.get(null);
        server.set(
                null,
                proxy(
                        Server.class,
                        (p, m, a) -> {
                            if (m.getName().equals("getWorld")) return null;
                            throw new AssertionError(m.getName());
                        }));
        try {
            var first = reserve(area, owner);
            var oldReady = first.readiness().toCompletableFuture();
            first.close();
            assertFalse(oldReady.join());
            assertFalse(area.hasPendingPreparation());
            assertTrue(area.mayStart(GameExecutionContext.forRunMode(GameRunMode.TEST_EVENT)));
            var later = GameExecutionContext.formalRun(UUID.randomUUID(), scoring, 2);
            var second = reserve(area, later);
            assertFalse(readiness(first).complete(true));
            first.close();
            assertTrue(area.hasPendingPreparation());
            assertFalse(area.mayStart(owner));
            assertFalse(area.mayStart(later));
            readiness(second).completeExceptionally(new IllegalStateException("preload failed"));
            assertFalse(area.mayStart(later));
            second.close();
            assertFalse(area.hasPendingPreparation());
            var third = reserve(area, later);
            readiness(third).complete(true);
            second.close();
            assertTrue(area.mayStart(later));
            assertFalse(area.mayStart(owner));
        } finally {
            server.set(null, previous);
        }
    }

    private static RiptideRushArea idleArea() throws Exception {
        var area = allocate(RiptideRushArea.class);
        set(area, "plugin", allocate(ChampionshipsCore.class));
        set(area, "gameConfig", RiptideTestFixtures.config());
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        set(area, "courseTickets", new HashSet<>());
        return area;
    }

    private static RiptideRushArea.CourseReservation reserve(
            RiptideRushArea area, GameExecutionContext owner) throws Exception {
        var reservation = area.new CourseReservation(owner);
        set(area, "upcomingCourse", reservation);
        return reservation;
    }

    @SuppressWarnings("unchecked")
    private static CompletableFuture<Boolean> readiness(
            RiptideRushArea.CourseReservation reservation) throws Exception {
        return (CompletableFuture<Boolean>) field(reservation.getClass(), "ready").get(reservation);
    }
}
