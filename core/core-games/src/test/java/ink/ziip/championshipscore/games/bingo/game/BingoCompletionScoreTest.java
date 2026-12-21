package ink.ziip.championshipscore.games.bingo.game;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.games.bingo.card.CardSize;
import ink.ziip.championshipscore.games.bingo.execution.BingoManifestFactory;
import ink.ziip.championshipscore.games.bingo.task.AllOfTask;
import ink.ziip.championshipscore.games.bingo.task.EventTask;
import ink.ziip.championshipscore.games.bingo.task.GameTask;
import ink.ziip.championshipscore.games.bingo.task.ItemTask;
import ink.ziip.championshipscore.games.bingo.task.OneOfTask;
import ink.ziip.championshipscore.games.bingo.task.StatisticHandle;
import ink.ziip.championshipscore.games.bingo.task.StatisticTask;
import ink.ziip.championshipscore.games.bingo.task.TaskData;
import ink.ziip.championshipscore.games.bingo.task.TaskGenerator;
import ink.ziip.championshipscore.games.bingo.task.pool.Dimension;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.CompletionObservation;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class BingoCompletionScoreTest {

    @Test
    void distinctEventsAndStatisticDeltasShareTheSameMilestoneRules() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.NONE);
        var tasks = f.round.card().getTasks();
        tasks.get(0).data = new EventTask("craft_unique", "", 3, Dimension.OVERWORLD);
        tasks.get(1).data = new StatisticTask(new StatisticHandle(Statistic.JUMP), 10);
        var seen = new ArrayList<String>();
        f.round.onMilestone((p, task, step) -> seen.add(step.done() + "/" + step.total()));
        var player = statisticPlayer(RED, 100);
        f.round.ensureLayoutBaselines(player);
        int tick = 0;
        for (String item : List.of("TORCH", "TORCH", "FURNACE", "LADDER")) {
            f.round.eventTracker().recordDistinct(RED, "craft_unique", item);
            f.round.tryCompletePollableEvents(player, f.red, ++tick);
        }
        for (int jumps : List.of(104, 105, 108, 109, 110, 109))
            f.round.tryCompleteStatistics(statisticPlayer(RED, jumps), f.red, ++tick);
        assertEquals(List.of("1/3", "2/3", "5/10", "9/10"), seen);
        assertEquals(60, f.round.score(f.red));
    }

    @Test
    void localProgressUsesPersonalHighWaterMarksAndStopsAfterTeamCompletion() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.NONE);
        var tasks = f.round.card().getTasks();
        var materials = List.of(Material.TORCH, Material.SOUL_TORCH, Material.STONE, Material.DIRT);
        tasks.get(0).data =
                new AllOfTask(Set.copyOf(materials), Material.TORCH, null, 1, Dimension.OVERWORLD);
        tasks.get(1).data = new ItemTask(Material.COAL, 20);
        var seen = new ArrayList<String>();
        f.round.onMilestone((player, task, step) -> seen.add(step.done() + "/" + step.total()));
        var contents = new ItemStack[5];
        var inventory = proxy(PlayerInventory.class, (p, m, a) -> contents);
        var player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> RED;
                                    case "getName" -> RED.toString();
                                    case "getInventory" -> inventory;
                                    default -> throw new AssertionError(m.getName());
                                });
        int tick = 0;
        for (int count : List.of(1, 0, 1, 2, 1, 2, 3, 4, 1)) {
            for (int i = 0; i < 4; i++) contents[i] = i < count ? stack(materials.get(i), 1) : null;
            f.round.tryCompleteItems(player, f.red, ++tick);
        }
        for (int count : List.of(9, 10, 10, 8, 12, 17, 18, 16, 19, 20, 12)) {
            contents[4] = stack(Material.COAL, count);
            f.round.tryCompleteItems(player, f.red, ++tick);
        }
        assertEquals(List.of("1/4", "2/4", "3/4", "10/20", "18/20"), seen);
        assertEquals(60, f.round.score(f.red));
    }

    private static final UUID RED = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID MATE = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID BLUE = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final int[] POINTS = {30, 20, 10};

    @Test
    void completeSetsAndAlternativesUseOneWholeInventorySnapshotAndPerMemberCounts() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.NONE);
        var members = Set.of(Material.TORCH, Material.SOUL_TORCH);
        var tasks = f.round.card().getTasks();
        tasks.get(0).data = new AllOfTask(members, Material.TORCH, null, 2, Dimension.OVERWORLD);
        tasks.get(1).data = new OneOfTask(members, Material.TORCH, null, 2, Dimension.OVERWORLD);
        var reads = new AtomicInteger();
        var contents = new ItemStack[41];
        contents[0] = stack(Material.TORCH, 1);
        contents[40] = stack(Material.SOUL_TORCH, 1);
        var inventory =
                proxy(
                        PlayerInventory.class,
                        (p, m, a) -> {
                            assertEquals("getContents", m.getName());
                            reads.incrementAndGet();
                            return contents;
                        });
        var player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> RED;
                                    case "getName" -> RED.toString();
                                    case "getInventory" -> inventory;
                                    default -> throw new AssertionError(m.getName());
                                });
        assertTrue(f.round.tryCompleteItems(player, f.red, 1).isEmpty());
        assertEquals(1, reads.get());
        contents[1] = stack(Material.TORCH, 1);
        assertSame(tasks.get(1), f.round.tryCompleteItems(player, f.red, 2).getFirst().task());
        assertEquals(2, reads.get());
        contents[40] = stack(Material.SOUL_TORCH, 2);
        assertSame(tasks.get(0), f.round.tryCompleteItems(player, f.red, 3).getFirst().task());
        assertEquals(3, reads.get());
        assertTrue(f.round.tryCompleteItems(player, f.red, 4).isEmpty());
        assertEquals(3, reads.get());
        assertEquals(60, f.round.score(f.red));
    }

    private static ItemStack stack(Material material, int amount) {
        return new ItemStack() {
            @Override
            public Material getType() {
                return material;
            }

            @Override
            public int getAmount() {
                return amount;
            }
        };
    }

    @Test
    void consecutiveCompletionsKeepTheirOwnClaimRankLineBonusAndFrozenAwards() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.NONE);
        f.complete(RED, 0, 1).orElseThrow();
        f.complete(RED, 1, 2).orElseThrow();
        var first = f.complete(RED, 2, 3).orElseThrow();
        f.complete(BLUE, 3, 4).orElseThrow();
        var second = f.complete(RED, 3, 5).orElseThrow();
        assertEquals(30, first.cellDelta());
        assertEquals(50, first.lineDelta());
        assertEquals(20, second.cellDelta());
        assertEquals(0, second.lineDelta());
        assertEquals(210, f.round.score(f.red));
        assertEquals(Map.of(RED, 80, MATE, 50), awards(first));
        assertEquals(Map.of(RED, 20), awards(second));
        assertSame(f.round.card().getTasks().get(2), first.task());
        assertSame(f.round.card().getTasks().get(3), second.task());
        assertTrue(f.complete(RED, 2, 6).isEmpty());
        assertEquals(210, f.round.score(f.red));
    }

    @Test
    void ridingChecksOnlyTheCurrentStatisticAndKeepsTheTenBlockThreshold() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.NONE);
        var tasks = f.round.card().getTasks();
        var riding = new StatisticTask(new StatisticHandle(Statistic.HORSE_ONE_CM), 2);
        assertEquals(2000, riding.threshold());
        assertEquals(64000, new StatisticTask(riding.statistic(), Integer.MAX_VALUE).threshold());
        tasks.get(0).data = riding;
        tasks.get(1).data = new StatisticTask(new StatisticHandle(Statistic.JUMP), 1);
        var player = statisticPlayer(RED, 0);
        f.round.ensureLayoutBaselines(player);
        var moved = statisticPlayer(RED, 9);
        var source = BingoRidingTravel.Source.PLAYER;
        assertTrue(f.round.riding(moved, f.red, Statistic.BOAT_ONE_CM, 10000, source, 1).isEmpty());
        assertTrue(
                f.round.riding(moved, f.red, Statistic.HORSE_ONE_CM, 1999.5, source, 2).isEmpty());
        f.round.ensureLayoutBaselines(moved);
        var matched = f.round.riding(moved, f.red, Statistic.HORSE_ONE_CM, 0.5, source, 3);
        assertEquals(1, matched.size());
        assertSame(tasks.get(0), matched.getFirst().task());
        assertEquals(3, matched.getFirst().observedGameTick());
        assertTrue(f.round.riding(moved, f.red, Statistic.HORSE_ONE_CM, 1, source, 4).isEmpty());
        assertSame(tasks.get(1), f.round.tryCompleteStatistics(moved, f.red, 5).getFirst().task());
    }

    @Test
    void variationRetiresPreviousSignalsWithoutResettingEarnedCounters() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.VARIATION);
        var tasks = f.round.card().getTasks();
        var oldSignal = ((EventTask) tasks.get(0).data).param();
        tasks.get(1).data = new EventTask("craft_unique", "", 1, Dimension.OVERWORLD);
        var player = player(RED);
        f.round.eventTracker().recordDistinct(RED, "craft_unique", "FURNACE");
        assertTrue(f.round.tryCompleteEventSignal(player, f.red, "craft_unique", "", 1).isEmpty());
        assertEquals(1, f.round.tryCompletePollableEvents(player, f.red, 2).size());
        f.round.advanceRemix();
        assertTrue(f.round.tryCompleteEventSignal(player, f.red, "eat", oldSignal, 3).isEmpty());
        assertEquals(1, f.round.eventTracker().distinctCount(RED, "craft_unique"));
        assertTrue(f.complete(RED, 0, 4).isPresent());
    }

    @Test
    void aSingleStatisticScanReturnsIndependentDecisionsForEveryCompletedCell() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.NONE);
        f.round.card().getTasks().get(2).data =
                new StatisticTask(new StatisticHandle(Statistic.JUMP), 2);
        f.round.card().getTasks().get(3).data =
                new StatisticTask(new StatisticHandle(Statistic.DEATHS), 1);
        f.complete(RED, 0, 1).orElseThrow();
        f.complete(RED, 1, 2).orElseThrow();
        for (var member : List.of(RED, BLUE))
            f.round.ensureLayoutBaselines(
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> member;
                                        case "getStatistic" -> 0;
                                        default -> throw new AssertionError(m.getName());
                                    }));
        assertEquals(1, f.round.tryCompleteStatistics(statisticPlayer(BLUE, 0), f.blue, 3).size());
        var batch = f.round.tryCompleteStatistics(statisticPlayer(RED, 2), f.red, 4);
        assertEquals(
                List.of(30, 20),
                batch.stream().map(BingoRound.CompletionResult::cellDelta).toList());
        assertEquals(
                List.of(50, 0),
                batch.stream().map(BingoRound.CompletionResult::lineDelta).toList());
        assertEquals(Map.of(RED, 80, MATE, 50), awards(batch.getFirst()));
        assertEquals(Map.of(RED, 20), awards(batch.getLast()));
        assertEquals(210, f.round.score(f.red));
        assertTrue(f.round.tryCompleteStatistics(statisticPlayer(RED, 2), f.red, 5).isEmpty());
    }

    private static Player statisticPlayer(UUID id, int jumps) {
        return proxy(
                Player.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> id;
                            case "getName" -> id.toString();
                            case "getStatistic" -> a[0] == Statistic.JUMP ? jumps : 1;
                            default -> throw new AssertionError(m.getName());
                        });
    }

    @ParameterizedTest
    @EnumSource(CardSize.class)
    void localAndRemoteAgreeAcrossAllModesAndScoringRemixes(CardSize size) {
        for (var mode : BingoMode.values()) {
            for (var remix :
                    List.of(
                            BingoRemix.NONE,
                            BingoRemix.COOP,
                            BingoRemix.CHAIN,
                            BingoRemix.DIFFERENTIAL,
                            BingoRemix.VARIATION,
                            BingoRemix.PARALLAX,
                            BingoRemix.BLIND)) {
                var f = new Fixture(size, mode, remix);
                long sequence = 0;
                boolean ended = false;
                for (int cell = 0; cell < size.fullCardSize; cell++) {
                    for (UUID player : List.of(RED, BLUE)) {
                        if (ended) {
                            assertTrue(f.complete(player, cell, sequence + 1).isEmpty());
                            continue;
                        }
                        int id = player.equals(RED) ? 0 : 1;
                        long time = ++sequence;
                        var remote =
                                f.remote.apply(
                                        new CompletionObservation(
                                                f.matchId, 1, sequence, id, player, cell, time));
                        var local = f.complete(player, cell, time);
                        ended =
                                f.remote.hasWon(id)
                                        || ((mode == BingoMode.POINTS
                                                        || mode == BingoMode.DOMINATION)
                                                && f.remote.boardFullyClaimed());
                        assertEquals(ended, local.isPresent() && local.get().end() != null);
                        String context = size + "/" + mode + "/" + remix + "/" + cell + "/" + id;
                        assertEquals(remote.accepted(), local.isPresent(), context);
                        local.ifPresent(
                                completion -> {
                                    assertEquals(
                                            remote.cellPoints(), completion.cellDelta(), context);
                                    assertEquals(
                                            remote.linePointsPerMember(),
                                            completion.lineDelta(),
                                            context);
                                    assertEquals(remote.awards(), completion.awards(), context);
                                });
                        for (var team : List.of(f.red, f.blue)) {
                            int teamId = team == f.red ? 0 : 1;
                            assertEquals(f.remote.score(teamId), f.round.score(team), context);
                            assertEquals(
                                    f.remote.completedCount(teamId),
                                    f.round.completedCount(team),
                                    context);
                            assertEquals(
                                    f.remote.completedLines(teamId),
                                    f.round.countCompletedLines(team),
                                    context);
                            assertEquals(f.remote.hasWon(teamId), f.round.hasWon(team), context);
                            assertEquals(
                                    f.remote.lastCompletionTick(teamId),
                                    f.round.lastCompletionTick(team),
                                    context);
                            assertArrayEquals(
                                    f.remote.completedIndices(teamId),
                                    f.round.completedIndices(team),
                                    context);
                        }
                        assertEquals(
                                f.remote.boardFullyClaimed(), f.round.boardFullyClaimed(), context);
                    }
                }
            }
        }
    }

    @Test
    void wrongTeamMemberCannotMutateCardsOrScoreAndANewRoundStartsEmpty() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.NONE);
        assertTrue(
                f.round
                        .tryCompleteEventSignal(player(BLUE), f.red, "eat", "cell-0-42", 1)
                        .isEmpty());
        assertFalse(f.round.card().getTasks().getFirst().isCompleted());
        assertEquals(0, f.round.score(f.red));
        f.complete(RED, 0, 2).orElseThrow();
        var next = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.NONE);
        assertEquals(0, next.round.completedCount(next.red));
        assertEquals(0, next.round.score(next.red));
        assertEquals(Long.MAX_VALUE, next.round.lastCompletionTick(next.red));
    }

    @Test
    void chainAndExplicitTaskLocksRejectBeforeCommitting() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.CHAIN);
        f.complete(RED, 0, 1).orElseThrow();
        assertTrue(f.complete(RED, 8, 2).isEmpty());
        f.round.card().getTasks().get(1).setLocked(true);
        assertTrue(f.complete(RED, 1, 3).isEmpty());
        assertEquals(30, f.round.score(f.red));
        assertEquals(1, f.round.completedCount(f.red));
    }

    @Test
    void equalScoresUseCompletionTimeAndDifferentialFirstClaimsUseArrivalOrder() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.DIFFERENTIAL);
        f.complete(BLUE, 0, 1).orElseThrow();
        f.complete(RED, 1, 2).orElseThrow();
        assertEquals(List.of(f.blue, f.red), f.round.rankedTeams());
        assertSame(f.blue, f.round.winner());
        f.complete(RED, 0, 3).orElseThrow();
        assertEquals(1, f.round.countFirstCompletions(f.blue));
        assertEquals(1, f.round.countFirstCompletions(f.red));
    }

    @Test
    void teamCardDisplayFollowsThePermutationUntilEachClaimAndTheFinalReveal() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.PARALLAX);
        var card = f.round.card();
        var initial = f.round.parallaxDisplayOrder(f.red);
        var slot =
                java.util.stream.IntStream.range(0, initial.length)
                        .filter(index -> initial[index] != index)
                        .findFirst()
                        .orElseThrow();
        assertSame(card.getTasks().get(initial[slot]), card.atDisplaySlot(slot, initial));
        assertSame(card.getTasks().get(slot), card.atDisplaySlot(slot, null));
        f.complete(RED, slot, 1).orElseThrow();
        assertSame(
                card.getTasks().get(slot),
                card.atDisplaySlot(slot, f.round.parallaxDisplayOrder(f.red)));
        f.round.finish();
        for (int i = 0; i < initial.length; i++)
            assertSame(
                    card.getTasks().get(i),
                    card.atDisplaySlot(i, f.round.parallaxDisplayOrder(f.red)));
    }

    @Test
    void differentialUsesFrozenPlayerAndTeamLayoutsEvenBeforePlayersConnect() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.DIFFERENTIAL);
        var teamItem = stack(Material.FILLED_MAP, 1);
        var personalItem = stack(Material.FILLED_MAP, 1);
        f.round.setMapItem(f.red, teamItem);
        assertTrue(f.round.mapItem(RED, f.red).isEmpty());
        f.round.setPlayerMapItem(RED, personalItem);
        assertSame(personalItem, f.round.mapItem(RED, f.red).orElseThrow());
        assertTrue(f.round.mapItem(MATE, f.red).isEmpty());
        var deck = f.manifest.deck();
        assertEquals(Set.of(RED, MATE, BLUE), deck.players().keySet());
        assertEquals(Set.of(0, 1), deck.teams().keySet());
        assertNotEquals(deck.players().get(RED), deck.players().get(MATE));
        assertNotEquals(deck.teams().get(0), deck.teams().get(1));
        for (var id : List.of(RED, MATE, BLUE)) {
            var team = id.equals(BLUE) ? f.blue : f.red;
            var event = deck.players().get(id).get(0);
            var other = deck.players().get(id.equals(RED) ? MATE : RED).get(0);
            assertTrue(
                    f.round
                            .tryCompleteEventSignal(player(id), team, "eat", other.taskId(), 1)
                            .isEmpty());
            boolean firstForTeam = !id.equals(MATE);
            assertEquals(
                    firstForTeam,
                    f.round
                            .tryCompleteEventSignal(player(id), team, "eat", event.taskId(), 2)
                            .isPresent());
        }
        var expected = f.round.card().getTasks().getFirst().allCompletions();
        assertEquals(2, expected.size());
        assertEquals(
                expected,
                f.round
                        .cardForPlayer(MATE, f.red)
                        .orElseThrow()
                        .getTasks()
                        .getFirst()
                        .allCompletions());
        assertEquals(
                expected,
                f.round.cardFor(f.blue).orElseThrow().getTasks().getFirst().allCompletions());
    }

    @Test
    void variationPreservesBothTeamsClaimsAndReplaysTheSameAwardsAndHash() {
        var f = new Fixture(CardSize.X3, BingoMode.POINTS, BingoRemix.VARIATION);
        var replay = new BingoScoringEngine(f.manifest);
        var deck = f.manifest.deck();
        assertEquals(2, deck.variations().size());
        var expected = new ArrayList<>(deck.base());
        var claimed = new HashSet<Integer>();
        long sequence = 0;
        for (int cell : List.of(1, 4, 0, 8, 5, 3)) {
            var id = sequence % 2 == 0 ? RED : BLUE;
            var spec = expected.get(cell);
            var time = ++sequence;
            var observation =
                    new CompletionObservation(
                            f.matchId, 1, sequence, id.equals(RED) ? 0 : 1, id, cell, time);
            var decision = f.remote.apply(observation);
            assertEquals(decision, replay.apply(observation));
            assertEquals(decision, replay.apply(observation));
            var local =
                    f.round
                            .tryCompleteEventSignal(
                                    player(id),
                                    id.equals(RED) ? f.red : f.blue,
                                    "eat",
                                    spec.taskId(),
                                    time)
                            .orElseThrow();
            assertEquals(decision.awards(), local.awards());
            claimed.add(cell);
            if (time == 2 || time == 4) {
                var batch = deck.variations().get((int) time / 2 - 1);
                int index = 0;
                f.round.advanceRemix();
                for (int i = 0; i < expected.size(); i++) {
                    if (!claimed.contains(i)) expected.set(i, batch.get(index++));
                    assertEquals(
                            expected.get(i).taskId(),
                            ((EventTask) f.round.card().getTasks().get(i).data).param());
                }
            }
        }
        assertEquals(f.remote.result().resultHash(), replay.result().resultHash());
        assertEquals(f.remote.score(0), f.round.score(f.red));
        assertEquals(f.remote.score(1), f.round.score(f.blue));
    }

    @Test
    void sameSeedTimedRemixesMatchWorkerThroughLastLock() {
        for (var remix : List.of(BingoRemix.BLIND, BingoRemix.FINALE, BingoRemix.VARIATION)) {
            var f = new Fixture(CardSize.X3, BingoMode.POINTS, remix);
            var worker = f.remote.liveBoard(f.manifest.cardSeed(), id -> id);
            assertEquals(
                    f.complete(RED, 0, 1).orElseThrow().awards(),
                    worker.complete(0, 0, RED, 0, 1).orElseThrow().awards());
            for (int i = 0; i < 8; i++) {
                var change = f.round.advanceRemix();
                assertEquals(worker.advance(), change);
                assertFalse(change.cells().contains(0));
                for (int cell = 0; cell < 9; cell++) {
                    var task = f.round.card().getTasks().get(cell);
                    assertEquals(worker.hidden().contains(cell), task.isHidden());
                    assertEquals(worker.locked().contains(cell), task.isLocked());
                }
                if (remix == BingoRemix.FINALE) assertEquals(i == 7, change.end() != null);
                if (remix == BingoRemix.VARIATION)
                    assertTrue(worker.complete(i, 0, RED, 1, 2).isEmpty());
            }
            if (remix == BingoRemix.FINALE) assertTrue(worker.advance().cells().isEmpty());
        }
    }

    private static Map<UUID, Integer> awards(BingoRound.CompletionResult completion) {
        var result = new HashMap<UUID, Integer>();
        completion
                .awards()
                .forEach(award -> result.merge(award.playerId(), award.points(), Integer::sum));
        return result;
    }

    private static Player player(UUID uuid) {
        return proxy(
                Player.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> uuid;
                            case "getName" -> uuid.toString();
                            default -> throw new AssertionError(m.getName());
                        });
    }

    private static final class Fixture {
        final ChampionshipTeam red =
                new ChampionshipTeam(
                        -1,
                        "red",
                        "red",
                        "#ff0000",
                        new LinkedHashSet<>(List.of(RED, MATE)),
                        null) {};
        final ChampionshipTeam blue =
                new ChampionshipTeam(-2, "blue", "blue", "#0000ff", Set.of(BLUE), null) {};
        final UUID matchId = UUID.randomUUID();
        final BingoRound round;
        final BingoScoringEngine remote;
        final MatchManifest manifest;

        Fixture(CardSize size, BingoMode mode, BingoRemix remix) {
            var variant = new BingoVariantRules(mode, BingoDifficulty.NORMAL, 1, remix);
            round =
                    new BingoRound(
                            new TaskGenerator.GeneratorSettings(
                                    42, Set.of(TaskData.TaskType.EVENT), size, Set.of(), Map.of()),
                            List.of(red, blue),
                            POINTS,
                            50,
                            2,
                            25,
                            variant,
                            settings ->
                                    java.util.stream.IntStream.range(0, size.fullCardSize)
                                            .mapToObj(
                                                    i ->
                                                            new GameTask(
                                                                    new EventTask(
                                                                            "eat",
                                                                            "cell-"
                                                                                    + i
                                                                                    + "-"
                                                                                    + settings
                                                                                            .seed(),
                                                                            1,
                                                                            Dimension.OVERWORLD)))
                                            .toList());
            var rules = new BingoScoringRules(size.size, List.of(30, 20, 10), 50, 2, 25, variant);
            manifest =
                    new MatchManifest(
                            ProtocolVersion.CURRENT,
                            matchId,
                            1,
                            1,
                            "worker",
                            MatchRunMode.DAILY,
                            600,
                            42,
                            "config",
                            rules,
                            new BingoRuntimeRules(
                                    new BingoStartRules(10, 5, 6, 0, 32, 180, List.of()),
                                    false,
                                    45,
                                    List.of(),
                                    BingoIntroductionMode.ADVENTURE,
                                    null,
                                    null,
                                    new WorldMatchPresentation(java.util.Map.of())),
                            BingoManifestFactory.freezeDeck(
                                    round,
                                    List.of(red, blue),
                                    600,
                                    card ->
                                            java.util.stream.IntStream.range(0, card.size())
                                                    .mapToObj(
                                                            i -> {
                                                                var event =
                                                                        (EventTask)
                                                                                card.get(i).data;
                                                                return new BingoTaskSpec(
                                                                        i,
                                                                        event.param(),
                                                                        "event",
                                                                        Map.of(
                                                                                "trigger",
                                                                                event.trigger(),
                                                                                "param",
                                                                                event.param()));
                                                            })
                                                    .toList()),
                            List.of(
                                    new TeamSnapshot(
                                            0,
                                            "red",
                                            "red",
                                            "#ff0000",
                                            List.copyOf(red.getMembers())),
                                    new TeamSnapshot(
                                            1,
                                            "blue",
                                            "blue",
                                            "#0000ff",
                                            List.copyOf(blue.getMembers()))),
                            List.of(
                                    new PlayerSnapshot(RED, "red", ParticipantRole.PLAYER, 0),
                                    new PlayerSnapshot(MATE, "mate", ParticipantRole.PLAYER, 0),
                                    new PlayerSnapshot(BLUE, "blue", ParticipantRole.PLAYER, 1)));
            var codec = new BinaryProtocolCodec();
            var decoded = codec.decodeManifest(codec.encodeManifest(manifest));
            assertEquals(manifest, decoded);
            remote = new BingoScoringEngine(decoded);
        }

        Optional<BingoRound.CompletionResult> complete(UUID player, int cell, long time) {
            var team = player.equals(BLUE) ? blue : red;
            var task =
                    (EventTask)
                            round.cardForPlayer(player, team)
                                    .orElseThrow()
                                    .getTasks()
                                    .get(cell)
                                    .data;
            return round.tryCompleteEventSignal(
                    player(player), team, task.trigger(), task.param(), time);
        }
    }
}
