package ink.ziip.championshipscore.games.frosthunter.model;

import static ink.ziip.championshipscore.games.frosthunter.model.HuntRound.Action.*;
import static ink.ziip.championshipscore.games.frosthunter.model.HuntRound.Reason.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.FrostHunter;
import ink.ziip.championshipscore.games.frosthunter.model.HuntRound.Award;
import ink.ziip.championshipscore.games.frosthunter.model.Placements.Placement;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.stream.IntStream;

class HuntRoundTest {
    private static final FrostHunter DEFAULTS = GamesConfig.defaults().frostHunter();

    private static UUID id(int team, int seat) {
        return new UUID(team, seat);
    }

    private static UUID player(int team) {
        return id(team, 0);
    }

    private static Map<Integer, List<UUID>> teams(int count, int size) {
        var teams = new LinkedHashMap<Integer, List<UUID>>();
        for (int i = 0; i < count; i++) {
            int team = i;
            teams.put(i, IntStream.range(0, size).mapToObj(j -> id(team, j)).toList());
        }
        return teams;
    }

    private static HuntRound round(int count, int size, FrostHunter settings) {
        var teams = teams(count, size);
        var present = new HashSet<UUID>();
        teams.values().forEach(present::addAll);
        return new HuntRound(settings, teams, present, new Random(7));
    }

    private static HuntRound round(int count, int size) {
        return round(count, size, DEFAULTS);
    }

    private static HuntRound.Action arrow(HuntRound round, UUID shooter, UUID victim) {
        return round.arrowHit(UUID.randomUUID(), shooter, victim);
    }

    @Test
    void noPointsAtImpactAndHeatReachesZeroExactlyTenSecondsLater() {
        var game = round(2, 1);
        var a = player(0);
        var b = player(1);
        game.advanceTo(37);
        assertEquals(FROZEN, arrow(game, a, b));
        assertTrue(game.drainAwards().isEmpty());
        assertEquals(50, game.heat(b));
        assertEquals(1, game.living(1));
        assertFalse(game.canAct(b));
        assertEquals(IGNORED, arrow(game, b, a));
        assertEquals(IGNORED, arrow(game, a, b));
        for (int i = 1; i < 200; i++) {
            game.advanceTo(37 + i);
            assertEquals(50 - 0.25 * i, game.heat(b));
            assertTrue(game.alive(b));
        }
        game.advanceTo(237);
        assertFalse(game.alive(b));
        assertEquals(0, game.heat(b));
        assertEquals(
                List.of(new HuntRound.Elimination(b, HuntRound.Cause.HEAT, 237)),
                game.drainEliminations());
        assertEquals(List.of(new Award(a, FREEZE_KILL, 28)), game.drainAwards());
        assertNull(game.ring().prey(0));
        assertEquals(IGNORED, game.quit(b));
        assertEquals(
                List.of(new Placement(0, 1, 1, 320), new Placement(1, 2, 2, 272)), game.settle());
        assertEquals(
                List.of(new Award(a, SURVIVE, 20), new Award(a, ACCURACY, 16)), game.drainAwards());
        assertTrue(game.settle().isEmpty());
        assertFalse(game.canAct(a));
        assertTrue(game.drainAwards().isEmpty());
    }

    @Test
    void thawClearsCreditAndSameTeamRefreezePaysOnlyLatestFreezerEvenIfDead() {
        var game = round(2, 2);
        var a = player(0);
        var next = id(0, 1);
        var b = player(1);
        var ally = id(1, 1);
        assertEquals(FROZEN, arrow(game, a, b));
        game.advanceTo(10);
        assertEquals(THAWED, game.pick(ally, b));
        assertEquals(300, game.pickCooldown(ally));
        assertTrue(game.drainAwards().isEmpty());
        assertTrue(game.canAct(b));
        game.advanceTo(49);
        assertEquals(IMMUNE, arrow(game, next, b));
        assertEquals(IMMUNE, game.coldFreeze(b));
        game.advanceTo(50);
        assertEquals(FROZEN, arrow(game, next, b));
        assertEquals(COOLDOWN, game.pick(ally, b));
        game.quit(next);
        game.advanceTo(250);
        assertEquals(List.of(new Award(next, FREEZE_KILL, 28)), game.drainAwards());
        game.settle();
        var awards = game.drainAwards();
        assertTrue(
                awards.containsAll(
                        List.of(new Award(a, ACCURACY, 16), new Award(next, ACCURACY, 16))));
        assertFalse(awards.contains(new Award(next, SURVIVE, 20)));
    }

    @Test
    void frozenQuitPaysFreezerAndThawedOrOrdinaryQuitPaysNobody() {
        var game = round(2, 3);
        var a = player(0);
        var b = player(1);
        arrow(game, a, b);
        game.quit(b);
        assertEquals(List.of(new Award(a, FREEZE_KILL, 28)), game.drainAwards());
        var second = id(1, 1);
        arrow(game, a, second);
        assertEquals(THAWED, game.pick(id(1, 2), second));
        game.quit(second);
        game.quit(a);
        assertTrue(game.drainAwards().isEmpty());
        assertFalse(game.alive(second));
        assertEquals(IGNORED, game.coldFreeze(second));
    }

    @Test
    void environmentalEliminationPaysActiveFreezerOnceEvenAfterTheyQuit() {
        var game = round(2, 2);
        arrow(game, player(0), player(1));
        game.quit(player(0));
        assertEquals(ELIMINATED, game.environment(player(1)));
        assertEquals(IGNORED, game.environment(player(1)));
        assertEquals(List.of(new Award(player(0), FREEZE_KILL, 28)), game.drainAwards());
    }

    @Test
    void coldHasNoOwnerAndHealthyEnvironmentalDeathsHaveNoKiller() {
        var game = round(2, 3);
        var a = player(0);
        assertEquals(FROZEN, game.coldFreeze(player(1)));
        assertEquals(ELIMINATED, game.pick(a, player(1)));
        assertEquals(List.of(new Award(a, FINISHER, 12)), game.drainAwards());
        game.coldFreeze(id(1, 1));
        game.quit(id(1, 1));
        game.coldFreeze(id(1, 2));
        game.advanceTo(200);
        game.environment(id(0, 1));
        game.settle();
        assertEquals(
                List.of(new Award(a, SURVIVE, 20), new Award(id(0, 2), SURVIVE, 20)),
                game.drainAwards());
    }

    @Test
    void successfulPickPaysBothSharesToOnePlayerOrSplitsAcrossOpponents() {
        var game = round(3, 2);
        var a = player(0);
        var b = player(1);
        var c = player(2);
        assertEquals(ILLEGAL, game.pick(a, b));
        assertEquals(0, game.pickCooldown(a));
        arrow(game, a, b);
        assertEquals(ELIMINATED, game.pick(a, b));
        assertEquals(
                List.of(new Award(a, FREEZE_KILL, 28), new Award(a, FINISHER, 12)),
                game.drainAwards());
        assertEquals(300, game.pickCooldown(a));
        arrow(game, a, id(1, 1));
        assertEquals(ELIMINATED, game.pick(c, id(1, 1)));
        assertEquals(
                List.of(new Award(a, FREEZE_KILL, 28), new Award(c, FINISHER, 12)),
                game.drainAwards());
        game.advanceTo(299);
        game.coldFreeze(id(0, 1));
        assertEquals(COOLDOWN, game.pick(a, id(0, 1)));
        game.advanceTo(300);
        assertEquals(THAWED, game.pick(a, id(0, 1)));
        game.coldFreeze(c);
        assertEquals(COOLDOWN, game.pick(a, c));
        game.advanceTo(600);
        game.beginOvertime();
        game.coldFreeze(id(2, 1));
        assertEquals(IGNORED, game.pick(a, id(2, 1)));
        assertEquals(0, game.pickCooldown(a));
    }

    @Test
    void arrowOrderAndWrongTargetCostAccuracyEvenAfterALegalFreeze() {
        var game = round(4, 2);
        var order = game.ring().order();
        var a = player(order.getFirst());
        var b = player(order.get(1));
        var wrong = player(order.get(2));
        var hunter = player(order.get(3));
        var shot = UUID.randomUUID();
        assertEquals(IGNORED, game.arrowHit(shot, a, null));
        assertEquals(IGNORED, game.arrowHit(shot, a, b));
        assertEquals(IGNORED, arrow(game, a, a));
        assertEquals(IGNORED, arrow(game, a, id(order.getFirst(), 1)));
        assertEquals(IGNORED, arrow(game, a, UUID.randomUUID()));
        assertEquals(FROZEN, arrow(game, a, hunter));
        game.coldFreeze(wrong);
        assertEquals(ILLEGAL, game.pick(a, wrong));
        assertEquals(0, game.pickCooldown(a));
        game.pick(id(order.get(2), 1), wrong);
        assertEquals(IMMUNE, arrow(game, a, wrong));
        assertEquals(0, game.bowCooldown(a));
        game.advanceTo(40);
        game.coldFreeze(wrong);
        assertEquals(WRONG_TARGET, arrow(game, a, wrong));
        assertEquals(100, game.bowCooldown(a));
        assertFalse(game.canShoot(a));
        game.advanceTo(139);
        assertFalse(game.canShoot(a));
        game.advanceTo(140);
        assertTrue(game.canShoot(a));
        assertEquals(0, game.bowCooldown(a));
        game.settle();
        var awards = game.drainAwards();
        assertTrue(awards.contains(new Award(a, FREEZE_KILL, 28)));
        assertTrue(awards.stream().noneMatch(x -> x.reason() == ACCURACY));
    }

    @Test
    void cooldownSurvivesFreezingAndARescueAndDoesNotResetOnAnIllegalAttempt() {
        var game = round(2, 3);
        var actor = player(0);
        var teammate = id(0, 1);
        game.coldFreeze(teammate);
        assertEquals(THAWED, game.pick(actor, teammate));
        game.advanceTo(20);
        arrow(game, player(1), actor);
        assertEquals(IGNORED, game.pick(actor, player(1)));
        assertEquals(THAWED, game.pick(teammate, actor));
        assertEquals(280, game.pickCooldown(actor));
        assertEquals(COOLDOWN, game.pick(actor, player(1)));
        game.advanceTo(300);
        assertEquals(0, game.pickCooldown(actor));
        assertEquals(ILLEGAL, game.pick(actor, player(1)));
        assertEquals(0, game.pickCooldown(actor));
    }

    @Test
    void skippedUpdatesKeepActualWipeTicksWhenHeatExpiresOutOfRosterOrder() {
        var game = round(3, 2);
        game.coldFreeze(id(0, 1));
        game.coldFreeze(id(1, 1));
        game.advanceTo(10);
        game.coldFreeze(player(1));
        game.advanceTo(20);
        game.coldFreeze(player(0));
        game.advanceTo(500);
        assertEquals(
                List.of(
                        new Placement(2, 1, 1, 320),
                        new Placement(0, 2, 2, 272),
                        new Placement(1, 3, 3, 236)),
                game.settle());
        assertEquals(
                List.of(200L, 200L, 210L, 220L),
                game.drainEliminations().stream()
                        .map(HuntRound.Elimination::tick)
                        .sorted()
                        .toList());
    }

    @Test
    void frozenPlayersAreEliminatedBeforeRankingAndSimultaneousWipesTie() {
        var game = round(3, 1);
        arrow(game, player(0), player(1));
        game.coldFreeze(player(2));
        game.advanceTo(20);
        game.quit(player(0));
        assertEquals(
                List.of(
                        new Placement(0, 1, 3, 276),
                        new Placement(1, 1, 3, 276),
                        new Placement(2, 1, 3, 276)),
                game.settle());
        assertTrue(game.ring().order().isEmpty());
        assertEquals(
                List.of(new Award(player(0), FREEZE_KILL, 28), new Award(player(0), ACCURACY, 16)),
                game.drainAwards());
    }

    private static FrostHunter melee(int rescue, int chill) {
        var doc = BundledYaml.load("games.yml");
        doc.set("games.FrostHunter.rules.melee-rescue-heat", rescue);
        doc.set("games.FrostHunter.rules.melee-chill-heat", chill);
        return GamesConfig.parse(doc).frostHunter();
    }

    @Test
    void bareHandHeatDisabledByDefaultAndRollingRateLimitsOnlyCountEffectiveHits() {
        var game = round(2, 2);
        var a = player(0);
        var b = player(1);
        var ally = id(1, 1);
        game.coldFreeze(b);
        assertEquals(IGNORED, game.melee(ally, b));
        assertEquals(IGNORED, game.melee(a, b));
        game = round(2, 2, melee(1, 1));
        assertEquals(IGNORED, game.melee(ally, b));
        game.coldFreeze(b);
        for (int i = 0; i < 7; i++) assertEquals(WARMED, game.melee(ally, b));
        assertEquals(COOLDOWN, game.melee(ally, b));
        for (int i = 0; i < 8; i++) assertEquals(CHILLED, game.melee(a, b));
        assertEquals(COOLDOWN, game.melee(a, b));
        assertEquals(49, game.heat(b));
        game.advanceTo(19);
        assertEquals(COOLDOWN, game.melee(a, b));
        game.advanceTo(20);
        assertEquals(CHILLED, game.melee(a, b));
        assertEquals(WARMED, game.melee(ally, b));
        assertEquals(44, game.heat(b));
    }

    @Test
    void bareHandThresholdsThawAndPayFinalChillHit() {
        var game = round(2, 2, melee(50, 50));
        var a = player(0);
        var b = player(1);
        arrow(game, a, b);
        assertEquals(THAWED, game.melee(id(1, 1), b));
        game.advanceTo(40);
        arrow(game, a, b);
        assertEquals(ELIMINATED, game.melee(id(0, 1), b));
        assertEquals(
                List.of(new Award(a, FREEZE_KILL, 28), new Award(id(0, 1), FINISHER, 12)),
                game.drainAwards());
    }

    @ParameterizedTest
    @ValueSource(ints = {12, 16})
    void fullRoundsRankEveryTeamAndPreserveTotalAcrossTies(int count) {
        var game = round(count, 4);
        assertEquals(count, game.ring().order().size());
        for (int t = 0; t < count; t++) {
            game.advanceTo(t / 2);
            for (int i = 0; i < 4; i++) game.quit(id(t, i));
        }
        var ranks = game.settle();
        assertEquals(count, ranks.size());
        assertEquals(count - 2, ranks.getFirst().team());
        assertEquals(296, ranks.getFirst().teamTotal());
        assertEquals(
                count == 16 ? 2112 : 1976, ranks.stream().mapToDouble(Placement::teamTotal).sum());
        assertTrue(game.drainAwards().isEmpty());
    }

    @Test
    void absentTeamsNeverEnterAndSmallerRostersReceiveFullTeamTotals() {
        var teams = teams(3, 4);
        teams.put(0, teams.get(0).subList(0, 3));
        var present = new HashSet<>(teams.get(0));
        present.add(player(1));
        var game = new HuntRound(DEFAULTS, teams, present, new Random(2));
        assertEquals(Set.of(0, 1), Set.copyOf(game.ring().order()));
        assertEquals(0, game.living(2));
        assertFalse(game.alive(id(1, 1)));
        assertEquals(IGNORED, game.quit(player(2)));
        assertEquals(
                List.of(new Placement(0, 1, 1, 320), new Placement(1, 2, 2, 272)), game.settle());
        assertEquals(3, game.roster(0).size());
        assertEquals(4, game.roster(1).size());
        assertTrue(game.roster(2).isEmpty());
        assertEquals(4, game.drainAwards().size());
        assertTrue(new HuntRound(DEFAULTS, teams, Set.of(), new Random(9)).settle().isEmpty());
    }
}
