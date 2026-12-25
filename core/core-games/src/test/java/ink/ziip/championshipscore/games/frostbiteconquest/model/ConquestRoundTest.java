package ink.ziip.championshipscore.games.frostbiteconquest.model;

import static ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class ConquestRoundTest {
    private static final int ROLLOUT = 10 * 20;
    private static final int P1_MID = 55 * 20;
    private static final int SEAL = 100 * 20;
    private static final int P2_MID = 150 * 20;
    private static final int CORE = 200 * 20;
    private static final int P3_MID = 250 * 20;
    private static final int LIMIT = 300 * 20;

    private final List<List<UUID>> teams =
            IntStream.range(0, 16)
                    .mapToObj(i -> List.of(UUID.randomUUID(), UUID.randomUUID()))
                    .toList();

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void deathQuitResumesExactlyOneWave(boolean early) {
        var round = game(2, 0);
        var id = teams.getFirst().getFirst();
        assertTrue(round.queueWaveRespawn(id, 211));
        int due = round.seat(id).waveRespawnAt();
        round.connect(id, false, 211);
        assertFalse(round.queueWaveRespawn(id, 212));
        round.advance(due - 1);
        if (early) {
            round.connect(id, true, due - 1);
            assertEquals(State.QUEUED, round.seat(id).state());
        }
        round.advance(due);
        if (!early) round.connect(id, true, due + 1);
        round.advance(due + 2);
        assertEquals(State.QUEUED, round.seat(id).state());
        assertEquals(0, round.seat(id).returns());
        assertTrue(round.completeWaveRespawn(id, due + 2));
        assertFalse(round.completeWaveRespawn(id, due + 2));
        assertEquals(State.ACTIVE, round.seat(id).state());
        assertEquals(1, round.seat(id).returns());
        round.forfeit(id);
        round.connect(id, true, 0);
        assertEquals(State.OUT, round.seat(id).state());
    }

    private List<Integer> ids(int n) {
        return IntStream.rangeClosed(1, n).boxed().toList();
    }

    private ConquestRound game(int teamCount, int boutIndex) {
        return game(teamCount, boutIndex, true);
    }

    private ConquestRound game(int teamCount, int boutIndex, boolean dualHarbor) {
        var sub = teams.subList(0, teamCount);
        var r =
                new ConquestRound(
                        sub,
                        ids(teamCount),
                        new Timing(ROLLOUT, SEAL, CORE, CORE, LIMIT, 0),
                        boutIndex,
                        dualHarbor);
        sub.forEach(t -> t.forEach(id -> r.connect(id, true, 0)));
        return r;
    }

    @Test
    void constantFourMovingHardpointsAndEightSecondPreviewWindow() {
        var r = game(16, 0);
        // Rollout: 0 active sites; preview opens only within PREVIEW_TICKS (8s = 160t) of rollout!
        assertEquals(0, openSites(r, 0).size());
        assertTrue(previewSites(r, ROLLOUT - PREVIEW_TICKS - 1).isEmpty());
        assertEquals(Set.of(2, 5, 8, 11), previewSites(r, ROLLOUT - PREVIEW_TICKS));

        // P1a opens central C sites (2, 5, 8, 11); P1b rotates to wing sites (0, 3, 6, 9)
        assertEquals(Set.of(2, 5, 8, 11), openSites(r, ROLLOUT));
        assertTrue(previewSites(r, P1_MID - PREVIEW_TICKS - 1).isEmpty());
        assertEquals(Set.of(0, 3, 6, 9), previewSites(r, P1_MID - PREVIEW_TICKS));

        assertEquals(Set.of(0, 3, 6, 9), openSites(r, P1_MID));
        assertFalse(r.bridgesOpen(SEAL - 1));
        assertTrue(r.bridgesOpen(SEAL));

        // P2a & P2b pair one bridge-side C site with one opposite-bank wing site
        assertEquals(Set.of(2, 4, 8, 10), openSites(r, SEAL));
        assertEquals(Set.of(1, 5, 7, 11), openSites(r, P2_MID));

        assertFalse(r.gangwaysOpen(CORE - 1));
        assertTrue(r.gangwaysOpen(CORE));
        assertEquals(Set.of(2, 12, 8, 13), openSites(r, CORE));
        assertEquals(Set.of(5, 12, 11, 13), openSites(r, P3_MID));

        assertFalse(r.finished(LIMIT - 1));
        assertTrue(r.finished(LIMIT));
        assertFalse(r.overtime());
        assertEquals(680.0, r.halfCapacitySeconds(0), 1e-6);
    }

    @Test
    void balancedSectorsForEveryRosterSizeAndOrthogonalSixteenTeamLatinSquare() {
        for (int n = 12; n <= 16; n++) {
            for (int bout = 0; bout < 3; bout++) {
                var r = game(n, bout);
                int[] perSector = new int[4];
                int[] perHalf = new int[2];
                for (int t = 0; t < n; t++) {
                    perSector[r.sectorOfTeam(t)]++;
                    perHalf[r.halfOfTeam(t)]++;
                }
                int minSec = Arrays.stream(perSector).min().orElseThrow();
                int maxSec = Arrays.stream(perSector).max().orElseThrow();
                assertTrue(
                        minSec >= 3, "Empty or underpopulated sector for n=" + n + " bout=" + bout);
                assertTrue(maxSec - minSec <= 1, "Unbalanced sectors for n=" + n + " bout=" + bout);
                assertTrue(
                        Math.abs(perHalf[0] - perHalf[1]) <= 1,
                        "Unbalanced halves for n=" + n + " bout=" + bout);
            }
        }

        int[][] pairSameSectorCount = new int[16][16];
        for (int bout = 0; bout < 3; bout++) {
            var r = game(16, bout);
            for (int a = 0; a < 16; a++) {
                for (int b = a + 1; b < 16; b++) {
                    if (r.sectorOfTeam(a) == r.sectorOfTeam(b)) {
                        pairSameSectorCount[a][b]++;
                    }
                }
            }
        }
        for (int a = 0; a < 16; a++) {
            for (int b = a + 1; b < 16; b++) {
                assertTrue(pairSameSectorCount[a][b] <= 1);
            }
        }
    }

    @Test
    void teamScalingAndLegacyFallbackMaintainConsistentActiveSites() {
        for (int n = 2; n <= 16; n++) {
            for (int bout = 0; bout < 3; bout++) {
                var r = game(n, bout);
                Set<Integer> starts = new HashSet<>();
                for (int t = 0; t < n; t++) starts.add(r.start(t));
                assertEquals(n, starts.size());

                int expectedOpen = (n <= 5) ? 1 : (n <= 11 ? 2 : 4);
                for (int sampleTick : new int[] {ROLLOUT, P1_MID, SEAL, P2_MID, CORE, P3_MID}) {
                    assertEquals(expectedOpen, openSites(r, sampleTick).size());
                }
            }
        }

        // Legacy 13-objective map runs a unified single-pool fallback without site 13.
        var legacy = game(16, 0, false);
        assertFalse(legacy.dualHalfActive());
        for (int t = 0; t < 16; t++) assertEquals(0, legacy.halfOfTeam(t));
        assertFalse(legacy.open(13, CORE));
        assertTrue(legacy.open(12, CORE));
    }

    @Test
    void tieInterruptsTakeoverAbsentOwnerLosesControlAndContestedPluralityProduces() {
        var r = game(16, 0);
        int site = 2; // Open during P1a

        // 1. Tie interrupts incomplete 60-tick takeover (59 leading + 1 tie + 1 leading must NOT
        // capture!)
        SiteStatus lead59 = r.stepSite(site, new int[] {2, 1}, ROLLOUT, 59);
        assertEquals(-1, lead59.ownerTeam());
        assertEquals(0, lead59.claimingTeam());
        assertEquals(1, lead59.claimRemainingTicks());

        SiteStatus tie1 = r.stepSite(site, new int[] {2, 2}, ROLLOUT + 59, 1);
        assertTrue(tie1.tied());
        assertEquals(-1, tie1.claimingTeam());

        SiteStatus restart1 = r.stepSite(site, new int[] {2, 1}, ROLLOUT + 60, 1);
        assertEquals(-1, restart1.ownerTeam());
        assertEquals(0, restart1.claimingTeam());
        assertEquals(59, restart1.claimRemainingTicks());

        // Complete the remaining 59 consecutive ticks -> Team 0 captures!
        SiteStatus captured = r.stepSite(site, new int[] {2, 1}, ROLLOUT + 61, 59);
        assertEquals(0, captured.ownerTeam());
        assertTrue(captured.producing());
        assertTrue(captured.contested());
        assertFalse(captured.tied());

        // 2. Contested 2v1 owner continues producing AND reports producing=true, tied=false!
        SiteStatus prod = r.stepSite(site, new int[] {2, 1}, ROLLOUT + 120, 20);
        assertTrue(prod.producing());
        assertFalse(prod.tied());
        assertTrue(prod.contested());
        assertEquals(1, r.score(0));

        // 3. Absent owner (0 effective votes while enemies remain) immediately loses ownership!
        SiteStatus enemyChallenge = r.stepSite(site, new int[] {0, 2, 2}, ROLLOUT + 140, 20);
        assertEquals(-1, enemyChallenge.ownerTeam());
        assertTrue(enemyChallenge.tied());
        // Returning with 2v1 now requires a fresh 60-tick takeover instead of instant production!
        SiteStatus mustRecapture = r.stepSite(site, new int[] {2, 1, 0}, ROLLOUT + 160, 20);
        assertEquals(-1, mustRecapture.ownerTeam());
        assertEquals(0, mustRecapture.claimingTeam());
        assertEquals(40, mustRecapture.claimRemainingTicks());

        // 4. Deck Core produces +2/s and pulses every 10 production seconds (not every 5s!).
        r.stepSite(12, new int[] {3, 1}, CORE, 60);
        for (int sec = 1; sec <= 9; sec++) {
            SiteStatus st = r.stepSite(12, new int[] {3, 1}, CORE + 60 + sec * 20, 20);
            assertEquals(-1, st.pulsedTeam());
        }
        SiteStatus pulse10 = r.stepSite(12, new int[] {3, 1}, CORE + 260, 20);
        assertEquals(0, pulse10.pulsedTeam());
    }

    @Test
    void waveWaitNeverExceedsFiveSecondsAndDisconnectCannotShortenFreezePenalty() {
        for (int t = 0; t <= 500; t++) {
            int wave = nextWaveBoundary(t);
            int wait = wave - t;
            assertEquals(0, wave % WAVE_INTERVAL_TICKS);
            assertTrue(
                    wait >= 1 && wait <= WAVE_INTERVAL_TICKS, "Invalid wait " + wait + " at " + t);
        }

        var r = game(8, 0);
        UUID a = teams.get(0).get(0);
        UUID b = teams.get(0).get(1);

        // Player A freezes at tick 30 (coldDeadline = 110 -> normal expiry wave = 200).
        // Disconnecting at tick 35 and reconnecting at tick 40 must NOT get the tick-100 wave!
        assertTrue(r.freeze(a, 30));
        r.connect(a, false, 35);
        r.connect(a, true, 40);
        assertEquals(State.QUEUED, r.seat(a).state());
        assertEquals(200, r.seat(a).waveRespawnAt());

        // Normal crawl transition & rescue check on Player B
        assertTrue(r.freeze(b, 110));
        List<UUID> crawled = new ArrayList<>();
        r.advance(134, crawled::add, ignored -> {}, ignored -> {});
        assertEquals(List.of(b), crawled);
        assertEquals(State.CRAWLING, r.seat(b).state());
        assertTrue(r.rescue(b, 145));
        assertTrue(r.seat(b).heated(180));
        assertTrue(r.seat(b).canCapture(150));
    }

    @Test
    void settlementEnforcesAntiStallFloorsHighlightCapsAndUndilutedPersonalPoints() {
        var r = game(16, 0);
        int site = 2; // West-North open in P1a
        r.stepSite(site, new int[] {2}, ROLLOUT, 60 + 170 * 20);
        assertEquals(170, r.score(0));

        UUID p0 = teams.get(0).get(0);
        UUID p0Mate = teams.get(0).get(1);
        UUID enemy1 = teams.get(1).get(0);
        UUID enemy2 = teams.get(1).get(1);
        UUID enemy3 = teams.get(2).get(0);

        assertEquals(4, r.recordHighlight(p0, enemy1, HighlightKind.FREEZE, 200));
        assertEquals(0, r.recordHighlight(p0, enemy1, HighlightKind.FREEZE, 350));
        assertEquals(4, r.recordHighlight(p0, enemy2, HighlightKind.FREEZE, 250));
        assertEquals(0, r.recordHighlight(p0, enemy3, HighlightKind.FREEZE, 300));
        assertEquals(4, r.recordHighlight(p0, enemy3, HighlightKind.FREEZE, 460));
        assertEquals(12, r.highlightWeight(p0));

        Settlement s = r.settleScores(300.0);
        assertEquals(816.0, s.teamObjectivePoints()[0], 1e-6);
        assertEquals(44.0, s.teamRankPoints()[0], 1e-6);
        assertEquals(0.0, s.teamRankPoints()[1], 1e-6);
        assertEquals(48.0, s.personalPoints().get(p0), 1e-6);
        assertEquals(478.0, s.totalPlayerPoints().get(p0), 1e-6);
        assertEquals(430.0, s.totalPlayerPoints().get(p0Mate), 1e-6);
    }

    private static Set<Integer> openSites(ConquestRound round, int tick) {
        Set<Integer> out = new LinkedHashSet<>();
        for (int i = 0; i < SITE_COUNT; i++) if (round.open(i, tick)) out.add(i);
        return out;
    }

    private static Set<Integer> previewSites(ConquestRound round, int tick) {
        Set<Integer> out = new LinkedHashSet<>();
        for (int i = 0; i < SITE_COUNT; i++) if (round.preview(i, tick)) out.add(i);
        return out;
    }
}
