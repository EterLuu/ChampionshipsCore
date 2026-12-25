package ink.ziip.championshipscore.games.frostbiteconquest.model;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot;

import java.util.*;
import java.util.function.Consumer;

/**
 * Pure simulation and scoring model for a 5-minute Frostbite Conquest bout.
 *
 * <p>Uses server ticks (20 ticks = 1 second). Objectives 0..11 are onshore district facilities
 * grouped into four sectors (0..2 West-North, 3..5 West-South, 6..8 East-North, 9..11 East-South);
 * objectives 12 and 13 are the Port (West) and Starboard (East) Icebreaker Overdrive Deck Cores.
 */
public final class ConquestRound {
    public static final int SITE_COUNT = 14;
    public static final int ONSHORE_RADIUS = 9;
    public static final int DECK_RADIUS = 12;

    public static final int DWELL_TICKS = 10;
    public static final int TAKEOVER_TICKS = 60;
    public static final int PRODUCTION_INTERVAL_TICKS = 20;
    public static final int PREVIEW_TICKS = 160;
    public static final int PULSE_SECONDS_STEP = 10;

    public static final int SOLID_FREEZE_TICKS = 24;
    public static final int FROST_CRAWL_TICKS = 56;
    public static final int HYPOTHERMIA_TICKS = SOLID_FREEZE_TICKS + FROST_CRAWL_TICKS;

    public static final int MELEE_COOLDOWN_TICKS = 16;
    public static final int THAW_HEAT_TICKS = 36;
    public static final int CAMPFIRE_HEAT_TICKS = 20;
    public static final int EMBER_HEAT_TICKS = 24;
    public static final int SPAWN_PROTECT_TICKS = 40;

    public static final int WAVE_INTERVAL_TICKS = 100;

    public static final int HIGHLIGHT_DEDUP_TICKS = 300;
    public static final int HIGHLIGHT_WINDOW_TICKS = 200;
    public static final int HIGHLIGHT_WINDOW_CAP = 8;
    public static final double HIGHLIGHT_SITE_RANGE = 14.0;
    public static final double HIGHLIGHT_SABOTAGE_RANGE = 24.0;

    private static final int[] RANK_CURVE = {44, 40, 36, 32, 28, 24, 20, 16};
    private static final int[] BALANCED_SECTOR_ORDER = {0, 2, 1, 3};

    private static final int[][][] LATIN_16 = {
        {
            {0, 1, 2, 3},
            {4, 5, 6, 7},
            {8, 9, 10, 11},
            {12, 13, 14, 15}
        },
        {
            {0, 4, 8, 12},
            {1, 5, 9, 13},
            {2, 6, 10, 14},
            {3, 7, 11, 15}
        },
        {
            {0, 5, 10, 15},
            {1, 4, 11, 14},
            {2, 7, 8, 13},
            {3, 6, 9, 12}
        }
    };

    public record Timing(int rollout, int seal, int core, int fast, int limit, int overtime) {
        public Timing(GamesConfigSnapshot.FrostbiteConquestRules rules, int seconds) {
            this(
                    rules.rolloutSeconds() * 20,
                    rules.sealSeconds() * 20,
                    rules.coreSeconds() * 20,
                    rules.fastSeconds() * 20,
                    seconds * 20,
                    rules.overtimeSeconds() * 20);
        }

        public Timing(int seal, int core, int fast, int limit, int overtime) {
            this(200, seal, core, fast, limit, overtime);
        }

        public int p1Mid() {
            return rollout + Math.max(0, seal - rollout) / 2;
        }

        public int p2Mid() {
            return seal + Math.max(0, core - seal) / 2;
        }

        public int p3Mid() {
            return core + Math.max(0, limit - core) / 2;
        }

        public int nextTransitionTick(int tick) {
            for (int boundary : new int[] {rollout, p1Mid(), seal, p2Mid(), core, p3Mid(), limit}) {
                if (tick < boundary) return boundary;
            }
            return limit;
        }
    }

    private static final GamesConfigSnapshot.FrostbiteConquestRules DEFAULT_RULES =
            GamesConfig.defaults().frostbiteConquest().rules();
    private static final Timing DEFAULTS =
            new Timing(DEFAULT_RULES, DEFAULT_RULES.roundLimitSeconds());

    public enum State {
        ACTIVE,
        FROZEN,
        CRAWLING,
        QUEUED,
        OUT
    }

    public enum HighlightKind {
        FREEZE(4),
        RESCUE(4),
        SPAWNFIRE_BREAK(2),
        SNOWMAN_BREAK(1);

        public final int weight;

        HighlightKind(int weight) {
            this.weight = weight;
        }
    }

    public static final class Seat {
        public final int team;
        private State state = State.ACTIVE;
        private int crawlAtTick;
        private int coldDeadline;
        private int thawHeatUntil;
        private int spawnProtectUntil;
        private int nextMeleeAt;
        private int waveRespawnAt;
        private boolean connected;
        private int returns;

        Seat(int team) {
            this.team = team;
        }

        public State state() {
            return state;
        }

        public int returns() {
            return returns;
        }

        public boolean cooling() {
            return state == State.FROZEN || state == State.CRAWLING;
        }

        public int coldRemaining(int now) {
            return cooling() ? Math.max(0, coldDeadline - now) : 0;
        }

        public int solidRemaining(int now) {
            return state == State.FROZEN ? Math.max(0, crawlAtTick - now) : 0;
        }

        public int waveRemaining(int now) {
            return state == State.QUEUED ? Math.max(0, waveRespawnAt - now) : 0;
        }

        public int waveRespawnAt() {
            return waveRespawnAt;
        }

        public boolean spawnProtected(int now) {
            return connected && state == State.ACTIVE && now < spawnProtectUntil;
        }

        public boolean heated(int now) {
            return connected
                    && state == State.ACTIVE
                    && (now < thawHeatUntil || now < spawnProtectUntil);
        }

        public boolean canCapture(int now) {
            return canAct(now) && now >= spawnProtectUntil;
        }

        public boolean canAct(int now) {
            return connected && state == State.ACTIVE;
        }

        public boolean canCrawl(int now) {
            return connected && state == State.CRAWLING && now < coldDeadline;
        }
    }

    public record SiteStatus(
            boolean open,
            int ownerTeam,
            int rate,
            boolean contested,
            boolean producing,
            boolean tied,
            int claimingTeam,
            int claimRemainingTicks,
            int pulsedTeam) {}

    public record Control(int team, int rate) {}

    public record Settlement(
            double[] teamObjectivePoints,
            double[] teamRankPoints,
            Map<UUID, Double> personalPoints,
            Map<UUID, Double> totalPlayerPoints) {}

    private static final class SiteState {
        int ownerTeam = -1;
        int claimTeam = -1;
        int claimTicks;
        int productionTicks;
        int ownerProductionSeconds;

        void reset() {
            ownerTeam = -1;
            claimTeam = -1;
            claimTicks = 0;
            productionTicks = 0;
            ownerProductionSeconds = 0;
        }
    }

    private record HighlightEvent(int tick, int weight) {}

    public final Timing timing;
    public final int boutIndex;
    public final boolean dualHarborMap;

    private final List<List<UUID>> teamMembers;
    private final Map<UUID, Seat> roster = new LinkedHashMap<>();
    private final int[] scores;
    private final int[] starts;
    private final int[] teamHalf;
    private final int[] teamSector;
    private final boolean[] activeHalves = new boolean[2];
    private final boolean dualSitesPerHalf;
    private final boolean bridgesAlwaysOpen;
    private final SiteState[] sites = new SiteState[SITE_COUNT];

    private final Map<UUID, Integer> highlightWeights = new HashMap<>();
    private final Map<UUID, ArrayDeque<HighlightEvent>> highlightWindows = new HashMap<>();
    private final Map<String, Integer> highlightPairLastTick = new HashMap<>();

    private int finishAt = Integer.MAX_VALUE;

    public ConquestRound(List<List<UUID>> teams, List<Integer> teamIds) {
        this(teams, teamIds, DEFAULTS, 0, true);
    }

    public ConquestRound(List<List<UUID>> teams, List<Integer> teamIds, Timing timing) {
        this(teams, teamIds, timing, 0, true);
    }

    public ConquestRound(
            List<List<UUID>> teams,
            List<Integer> teamIds,
            Timing timing,
            int boutIndex,
            boolean dualHarborMap) {
        this.timing = Objects.requireNonNull(timing);
        this.boutIndex = Math.floorMod(boutIndex, 3);
        this.dualHarborMap = dualHarborMap;
        int n = teams.size();
        if (n < 2 || n > 16) throw new IllegalArgumentException("2-16 teams required");
        if (teamIds.size() != n) throw new IllegalArgumentException("teamIds size mismatch");

        List<List<UUID>> copiedTeams = new ArrayList<>(n);
        for (int t = 0; t < n; t++) {
            var members = teams.get(t);
            if (members.isEmpty() || members.size() > 4)
                throw new IllegalArgumentException("1-4 players per team required");
            copiedTeams.add(List.copyOf(members));
            for (UUID id : members) {
                if (roster.put(Objects.requireNonNull(id), new Seat(t)) != null)
                    throw new IllegalArgumentException("Duplicate player");
                highlightWeights.put(id, 0);
            }
        }
        this.teamMembers = List.copyOf(copiedTeams);
        this.scores = new int[n];
        this.starts = new int[n];
        this.teamHalf = new int[n];
        this.teamSector = new int[n];
        for (int i = 0; i < SITE_COUNT; i++) sites[i] = new SiteState();

        if (!dualHarborMap) {
            this.dualSitesPerHalf = n >= 6;
            this.bridgesAlwaysOpen = true;
            assignLegacyUnifiedPool(n, teamIds);
        } else {
            this.dualSitesPerHalf = n >= 12 || (n >= 6 && n <= 8);
            this.bridgesAlwaysOpen = (n >= 9 && n <= 11) || n == 5;
            assignTeams(n);
        }
    }

    private void assignLegacyUnifiedPool(int n, List<Integer> teamIds) {
        activeHalves[0] = true;
        activeHalves[1] = false;
        boolean[] used = new boolean[16];
        for (int i = 0; i < n; i++) {
            int pad = Math.floorMod(teamIds.get(i) - 1 + boutIndex * 5, 16);
            while (used[pad]) pad = (pad + 1) % 16;
            used[pad] = true;
            starts[i] = pad;
            teamSector[i] = pad / 4;
            teamHalf[i] = 0;
        }
    }

    private void assignTeams(int n) {
        if (n == 16) {
            activeHalves[0] = true;
            activeHalves[1] = true;
            int[][] layout = LATIN_16[boutIndex];
            for (int sector = 0; sector < 4; sector++) {
                for (int slot = 0; slot < 4; slot++) {
                    int team = layout[sector][slot];
                    starts[team] = sector * 4 + slot;
                    teamSector[team] = sector;
                    teamHalf[team] = sector / 2;
                }
            }
            return;
        }

        if (n >= 12) {
            activeHalves[0] = true;
            activeHalves[1] = true;
            List<Integer> ordered = latinOrder(n, boutIndex);
            int[] sectorCounts = new int[4];
            for (int i = 0; i < n; i++) {
                int team = ordered.get(i);
                int sector = BALANCED_SECTOR_ORDER[i % 4];
                int localPad = sectorCounts[sector]++;
                starts[team] = sector * 4 + localPad;
                teamSector[team] = sector;
                teamHalf[team] = sector / 2;
            }
            return;
        }

        if (n >= 9) {
            activeHalves[0] = true;
            activeHalves[1] = true;
            List<Integer> order = permutedTeams(n, boutIndex);
            int westCount = (n + 1) / 2;
            assignHalfPads(order.subList(0, westCount), 0, true);
            assignHalfPads(order.subList(westCount, n), 1, true);
            return;
        }

        int targetHalf = (boutIndex == 1 && dualHarborMap) ? 1 : 0;
        activeHalves[targetHalf] = true;
        List<Integer> order = permutedTeams(n, boutIndex);
        if (n >= 6) {
            int northCount = (n + 1) / 2;
            int northSector = targetHalf * 2;
            int southSector = targetHalf * 2 + 1;
            for (int i = 0; i < northCount; i++) {
                int team = order.get(i);
                starts[team] = northSector * 4 + i;
                teamSector[team] = northSector;
                teamHalf[team] = targetHalf;
            }
            for (int i = northCount; i < n; i++) {
                int team = order.get(i);
                starts[team] = southSector * 4 + (i - northCount);
                teamSector[team] = southSector;
                teamHalf[team] = targetHalf;
            }
        } else {
            assignHalfPads(order, targetHalf, n == 5);
        }
    }

    private static List<Integer> latinOrder(int n, int bout) {
        List<Integer> out = new ArrayList<>(n);
        int[][] layout = LATIN_16[bout];
        for (int slot = 0; slot < 4; slot++) {
            for (int sector = 0; sector < 4; sector++) {
                int candidate = layout[sector][slot];
                if (candidate < n) out.add(candidate);
            }
        }
        return out;
    }

    private void assignHalfPads(List<Integer> halfTeams, int half, boolean splitAcrossCanal) {
        int northSector = half * 2;
        int southSector = half * 2 + 1;
        for (int i = 0; i < halfTeams.size(); i++) {
            int team = halfTeams.get(i);
            int sector;
            int local;
            if (!splitAcrossCanal || i < 4 && halfTeams.size() <= 4) {
                sector = northSector;
                local = i;
            } else if (halfTeams.size() == 5) {
                sector = i < 4 ? northSector : southSector;
                local = i < 4 ? i : 0;
            } else {
                sector = (i % 2 == 0) ? northSector : southSector;
                local = i / 2;
            }
            starts[team] = sector * 4 + Math.min(3, local);
            teamSector[team] = sector;
            teamHalf[team] = half;
        }
    }

    private static List<Integer> permutedTeams(int n, int bout) {
        List<Integer> order = new ArrayList<>(n);
        if (bout == 0) {
            for (int i = 0; i < n; i++) order.add(i);
        } else if (bout == 1) {
            for (int i = 0; i < n; i += 2) order.add(i);
            for (int i = 1; i < n; i += 2) order.add(i);
        } else {
            for (int i = 0; i < n; i++) if (i % 4 == 0 || i % 4 == 3) order.add(i);
            for (int i = 0; i < n; i++) if (i % 4 == 1 || i % 4 == 2) order.add(i);
        }
        return order;
    }

    public static int radius(int site) {
        return site >= 12 ? DECK_RADIUS : ONSHORE_RADIUS;
    }

    public static int siteHalf(int site) {
        if (site == 12) return 0;
        if (site == 13) return 1;
        return site < 6 ? 0 : 1;
    }

    public int siteRate(int site) {
        return site >= 12 ? 2 : 1;
    }

    public Seat seat(UUID id) {
        return roster.get(id);
    }

    public int teamCount() {
        return scores.length;
    }

    public int start(int team) {
        return starts[team];
    }

    public int halfOfTeam(int team) {
        return teamHalf[team];
    }

    public int sectorOfTeam(int team) {
        return teamSector[team];
    }

    public boolean dualHalfActive() {
        return dualHarborMap && activeHalves[0] && activeHalves[1];
    }

    public boolean halfActive(int half) {
        return half >= 0 && half < 2 && activeHalves[half];
    }

    public boolean bridgesOpen(int tick) {
        return bridgesAlwaysOpen || tick >= timing.seal();
    }

    public boolean gangwaysOpen(int tick) {
        return tick >= timing.core();
    }

    public int score(int team) {
        return scores[team];
    }

    public int highlightWeight(UUID player) {
        return highlightWeights.getOrDefault(player, 0);
    }

    public boolean overtime() {
        return false;
    }

    public int remaining(int tick) {
        return Math.max(0, (Math.min(finishAt, timing.limit()) - tick + 19) / 20);
    }

    /**
     * Index 2 in each sector is the central harbor-side facility C (equidistant rollout target and
     * closest to the canal bridges); indices 0 and 1 are the symmetric outer wing facilities A & B.
     */
    private int northCentral(int half) {
        return half * 6 + 2;
    }

    private int southCentral(int half) {
        return half * 6 + 5;
    }

    private int northWing(int half, int step) {
        return half * 6 + Math.floorMod(step + boutIndex, 2);
    }

    private int southWing(int half, int step) {
        return half * 6 + 3 + Math.floorMod(step + boutIndex, 2);
    }

    private int deckSite(int half) {
        return dualHarborMap ? 12 + half : 12;
    }

    public boolean open(int point, int tick) {
        if (point < 0 || point >= SITE_COUNT) return false;
        if (!dualHarborMap && point == 13) return false;
        if (tick < timing.rollout() || tick >= timing.limit()) return false;

        if (!dualHarborMap) {
            return isLegacySiteOpen(point, tick);
        }

        for (int half = 0; half < 2; half++) {
            if (!activeHalves[half]) continue;
            if (isHalfSiteOpen(half, point, tick)) return true;
        }
        return false;
    }

    private boolean isLegacySiteOpen(int point, int tick) {
        int offset = boutIndex * 2;
        if (!dualSitesPerHalf) {
            if (tick < timing.p1Mid()) return point == Math.floorMod(offset, 8);
            if (tick < timing.seal()) return point == Math.floorMod(offset + 3, 8);
            if (tick < timing.p2Mid()) return point == 8 + Math.floorMod(boutIndex, 4);
            if (tick < timing.core()) return point == 8 + Math.floorMod(boutIndex + 2, 4);
            return point == 12;
        }
        if (tick < timing.p1Mid())
            return point == Math.floorMod(offset, 8) || point == Math.floorMod(offset + 4, 8);
        if (tick < timing.seal())
            return point == Math.floorMod(offset + 2, 8) || point == Math.floorMod(offset + 6, 8);
        if (tick < timing.p2Mid()) return point == 8 || point == 10;
        if (tick < timing.core()) return point == 9 || point == 11;
        return point == 12 || point == (tick < timing.p3Mid() ? 8 : 10);
    }

    private boolean isHalfSiteOpen(int half, int point, int tick) {
        if (dualSitesPerHalf) {
            // P1a opens the equidistant central sector courtyard C in both sectors!
            if (tick < timing.p1Mid())
                return point == northCentral(half) || point == southCentral(half);
            // P1b rotates 48m to wing A or B inside each sector.
            if (tick < timing.seal())
                return point == northWing(half, 0) || point == southWing(half, 0);
            // P2a & P2b pair one bridge-adjacent C site with one opposite-bank wing site (~110m
            // transfer).
            if (tick < timing.p2Mid())
                return point == northCentral(half) || point == southWing(half, 1);
            if (tick < timing.core())
                return point == northWing(half, 1) || point == southCentral(half);
            // P3a & P3b pair the 2x Icebreaker Deck Core with one rotating onshore site.
            if (tick < timing.p3Mid())
                return point == deckSite(half) || point == northCentral(half);
            return point == deckSite(half) || point == southCentral(half);
        }

        // Single-hotspot schedule per active half (2..5 or 9..11 teams).
        if (tick < timing.p1Mid()) return point == northCentral(half);
        if (tick < timing.seal())
            return point == (bridgesAlwaysOpen ? southCentral(half) : northWing(half, 0));
        if (tick < timing.p2Mid()) return point == southWing(half, 0);
        if (tick < timing.core()) return point == northWing(half, 1);
        return point == deckSite(half);
    }

    public boolean preview(int point, int tick) {
        if (point < 0 || point >= SITE_COUNT || open(point, tick)) return false;
        int nextTick = timing.nextTransitionTick(tick);
        if (nextTick >= timing.limit()) return false;
        return (nextTick - tick) <= PREVIEW_TICKS && open(point, nextTick);
    }

    public double halfCapacitySeconds(int half) {
        if (!halfActive(half)) return 0.0;
        double p1 = Math.max(0, timing.seal() - timing.rollout()) / 20.0;
        double p2 = Math.max(0, timing.core() - timing.seal()) / 20.0;
        double p3 = Math.max(0, timing.limit() - timing.core()) / 20.0;
        return dualSitesPerHalf
                ? (2.0 * p1 + 2.0 * p2 + 3.0 * p3)
                : (1.0 * p1 + 1.0 * p2 + 2.0 * p3);
    }

    public SiteStatus stepSite(int point, int[] effectiveVotes, int tick, int deltaTicks) {
        SiteState state = sites[point];
        if (!open(point, tick)) {
            state.reset();
            return new SiteStatus(false, -1, 0, false, false, false, -1, 0, -1);
        }

        int first = 0;
        int second = 0;
        int leader = -1;
        int total = 0;
        int limit = Math.min(scores.length, effectiveVotes.length);
        for (int t = 0; t < limit; t++) {
            int v = Math.max(0, effectiveVotes[t]);
            total += v;
            if (v > first) {
                second = first;
                first = v;
                leader = t;
            } else if (v > second) {
                second = v;
            }
        }

        int rate = siteRate(point);
        if (total == 0) {
            state.reset();
            return new SiteStatus(true, -1, rate, false, false, false, -1, 0, -1);
        }

        // An owner with zero effective votes on site immediately loses residual ownership.
        if (state.ownerTeam >= 0
                && (state.ownerTeam >= limit
                        || Math.max(0, effectiveVotes[state.ownerTeam]) == 0)) {
            state.ownerTeam = -1;
            state.productionTicks = 0;
            state.ownerProductionSeconds = 0;
        }

        // Top tie interrupts any incomplete 60-tick takeover and pauses production.
        if (first == second) {
            state.claimTeam = -1;
            state.claimTicks = 0;
            return new SiteStatus(true, state.ownerTeam, rate, true, false, true, -1, 0, -1);
        }

        int pulsedTeam = -1;
        if (state.ownerTeam == leader) {
            state.claimTeam = -1;
            state.claimTicks = 0;
            state.productionTicks += deltaTicks;
            while (state.productionTicks >= PRODUCTION_INTERVAL_TICKS) {
                state.productionTicks -= PRODUCTION_INTERVAL_TICKS;
                scores[leader] += rate;
                state.ownerProductionSeconds++;
                if (state.ownerProductionSeconds % PULSE_SECONDS_STEP == 0) {
                    pulsedTeam = leader;
                }
            }
            boolean contested = total > first;
            return new SiteStatus(true, leader, rate, contested, true, false, -1, 0, pulsedTeam);
        }

        if (state.claimTeam != leader) {
            state.claimTeam = leader;
            state.claimTicks = 0;
        }
        state.claimTicks += deltaTicks;
        if (state.claimTicks >= TAKEOVER_TICKS) {
            int overflow = state.claimTicks - TAKEOVER_TICKS;
            state.ownerTeam = leader;
            state.claimTeam = -1;
            state.claimTicks = 0;
            state.ownerProductionSeconds = 0;
            state.productionTicks = overflow;
            while (state.productionTicks >= PRODUCTION_INTERVAL_TICKS) {
                state.productionTicks -= PRODUCTION_INTERVAL_TICKS;
                scores[leader] += rate;
                state.ownerProductionSeconds++;
                if (state.ownerProductionSeconds % PULSE_SECONDS_STEP == 0) {
                    pulsedTeam = leader;
                }
            }
            boolean contested = total > first;
            return new SiteStatus(true, leader, rate, contested, true, false, -1, 0, pulsedTeam);
        }

        return new SiteStatus(
                true,
                state.ownerTeam,
                rate,
                true,
                false,
                false,
                leader,
                Math.max(0, TAKEOVER_TICKS - state.claimTicks),
                -1);
    }

    public Control capture(int point, int[] counts, int tick) {
        SiteStatus status = stepSite(point, counts, tick, PRODUCTION_INTERVAL_TICKS);
        return status.ownerTeam() >= 0
                ? new Control(status.ownerTeam(), status.rate())
                : new Control(-1, 0);
    }

    public SiteStatus siteStatus(int point, int tick) {
        SiteState s = sites[point];
        if (!open(point, tick)) return new SiteStatus(false, -1, 0, false, false, false, -1, 0, -1);
        int rem = s.claimTeam >= 0 ? Math.max(0, TAKEOVER_TICKS - s.claimTicks) : 0;
        boolean producing = s.ownerTeam >= 0 && s.claimTeam < 0;
        return new SiteStatus(
                true,
                s.ownerTeam,
                siteRate(point),
                s.claimTeam >= 0,
                producing,
                false,
                s.claimTeam,
                rem,
                -1);
    }

    public int siteOwner(int point) {
        return sites[point].ownerTeam;
    }

    public static int nextWaveBoundary(int tick) {
        return (Math.floorDiv(Math.max(0, tick), WAVE_INTERVAL_TICKS) + 1) * WAVE_INTERVAL_TICKS;
    }

    public void connect(UUID id, boolean online, int tick) {
        Seat s = seat(id);
        s.connected = online;
        if (!online) {
            if (s.state == State.OUT) return;
            if (s.state == State.QUEUED) return;
            int earliest = s.cooling() ? Math.max(tick, s.coldDeadline) : tick;
            s.crawlAtTick = 0;
            s.coldDeadline = 0;
            s.state = State.QUEUED;
            s.waveRespawnAt = nextWaveBoundary(earliest);
            return;
        }
        if (s.state == State.OUT) return;
        if (tick == 0) {
            s.state = State.ACTIVE;
            s.crawlAtTick = 0;
            s.coldDeadline = 0;
            s.waveRespawnAt = 0;
        }
    }

    public boolean canMeleeEnemy(UUID attacker, int tick) {
        Seat s = seat(attacker);
        return s != null && s.canAct(tick) && tick >= s.nextMeleeAt;
    }

    public void recordEnemyAttack(UUID attacker, int tick) {
        Seat s = seat(attacker);
        if (s == null) return;
        s.nextMeleeAt = tick + MELEE_COOLDOWN_TICKS;
        cancelProtectionOnAttack(attacker, tick);
    }

    public void cancelProtectionOnAttack(UUID attacker, int tick) {
        Seat s = seat(attacker);
        if (s == null) return;
        if (s.thawHeatUntil > tick) s.thawHeatUntil = tick;
        if (s.spawnProtectUntil > tick) s.spawnProtectUntil = tick;
    }

    public boolean freeze(UUID id, int tick) {
        Seat s = seat(id);
        if (s == null || !s.canAct(tick) || s.heated(tick)) return false;
        s.state = State.FROZEN;
        s.crawlAtTick = tick + SOLID_FREEZE_TICKS;
        s.coldDeadline = tick + HYPOTHERMIA_TICKS;
        return true;
    }

    public void warm(UUID id, int until) {
        Seat s = seat(id);
        if (s != null && s.connected && s.state == State.ACTIVE) {
            s.thawHeatUntil = Math.max(s.thawHeatUntil, until);
        }
    }

    public boolean rescue(UUID id, int tick) {
        return rescueWithHeat(id, tick, THAW_HEAT_TICKS);
    }

    public boolean rescueWithHeat(UUID id, int tick, int heatTicks) {
        Seat s = seat(id);
        if (s == null || !s.connected || !s.cooling() || tick >= s.coldDeadline) return false;
        s.state = State.ACTIVE;
        s.crawlAtTick = 0;
        s.coldDeadline = 0;
        s.thawHeatUntil = Math.max(s.thawHeatUntil, tick + heatTicks);
        return true;
    }

    /** Sends an active, frozen, or crawling player into the next 5-second synchronous wave. */
    public boolean queueWaveRespawn(UUID id, int tick) {
        Seat s = seat(id);
        if (s == null || s.state == State.OUT || s.state == State.QUEUED) return false;
        s.state = State.QUEUED;
        s.crawlAtTick = 0;
        s.coldDeadline = 0;
        s.thawHeatUntil = 0;
        s.spawnProtectUntil = 0;
        s.waveRespawnAt = nextWaveBoundary(tick);
        return true;
    }

    public void lose(UUID id, int tick) {
        queueWaveRespawn(id, tick);
    }

    public void forfeit(UUID id) {
        Seat s = seat(id);
        if (s == null) return;
        s.state = State.OUT;
        s.crawlAtTick = 0;
        s.coldDeadline = 0;
        s.waveRespawnAt = 0;
    }

    public void advance(int tick) {
        advance(tick, ignored -> {}, ignored -> {}, ignored -> {});
    }

    public void advance(int tick, Consumer<UUID> onDownedToWave) {
        advance(tick, ignored -> {}, onDownedToWave, ignored -> {});
    }

    public void advance(
            int tick,
            Consumer<UUID> onEnterCrawl,
            Consumer<UUID> onDownedToWave,
            Consumer<UUID> onWaveRespawn) {
        int connectedTeams = 0;
        for (var entry : roster.entrySet()) {
            UUID id = entry.getKey();
            Seat s = entry.getValue();
            if (s.state == State.FROZEN && tick >= s.crawlAtTick && tick < s.coldDeadline) {
                s.state = State.CRAWLING;
                if (s.connected) onEnterCrawl.accept(id);
            }
            if (s.cooling() && tick >= s.coldDeadline) {
                queueWaveRespawn(id, tick);
                if (s.connected) onDownedToWave.accept(id);
            } else if (s.state == State.QUEUED && s.connected && tick >= s.waveRespawnAt) {
                onWaveRespawn.accept(id);
            }
            if (s.connected && s.state != State.OUT) {
                connectedTeams |= 1 << s.team;
            }
        }
        if (tick >= timing.rollout()) {
            int activeTeams = Integer.bitCount(connectedTeams);
            if (activeTeams <= 1) {
                finishAt = Math.min(finishAt, tick + (activeTeams == 0 ? 0 : 100));
            } else {
                finishAt = Integer.MAX_VALUE;
            }
        }
    }

    public boolean completeWaveRespawn(UUID id, int tick) {
        Seat s = seat(id);
        if (s == null || s.state != State.QUEUED || !s.connected || tick < s.waveRespawnAt)
            return false;
        s.state = State.ACTIVE;
        s.crawlAtTick = 0;
        s.coldDeadline = 0;
        s.waveRespawnAt = 0;
        s.returns++;
        s.thawHeatUntil = 0;
        s.spawnProtectUntil = tick + SPAWN_PROTECT_TICKS;
        return true;
    }

    public int recordHighlight(UUID actor, UUID target, HighlightKind kind, int tick) {
        if (actor == null || !roster.containsKey(actor) || actor.equals(target)) return 0;
        if (target != null) {
            String pairKey = actor + ":" + target;
            Integer last = highlightPairLastTick.get(pairKey);
            if (last != null && tick - last < HIGHLIGHT_DEDUP_TICKS) return 0;
        }
        ArrayDeque<HighlightEvent> window =
                highlightWindows.computeIfAbsent(actor, ignored -> new ArrayDeque<>());
        while (!window.isEmpty() && tick - window.peekFirst().tick() >= HIGHLIGHT_WINDOW_TICKS) {
            window.pollFirst();
        }
        int recent = window.stream().mapToInt(HighlightEvent::weight).sum();
        int granted = Math.max(0, Math.min(kind.weight, HIGHLIGHT_WINDOW_CAP - recent));
        if (granted <= 0) return 0;
        if (target != null) {
            highlightPairLastTick.put(actor + ":" + target, tick);
        }
        window.addLast(new HighlightEvent(tick, granted));
        highlightWeights.merge(actor, granted, Integer::sum);
        return granted;
    }

    public Settlement settleScores(GamesConfigSnapshot.FrostbiteConquestScoring scoring) {
        double perTeamBudget =
                (scoring.roundBudgetPoints() / 16.0) * scoring.capturePointMultiplier();
        return settleScores(perTeamBudget);
    }

    public Settlement settleScores(double perTeamBudget) {
        int n = scores.length;
        double[] teamObj = new double[n];
        double[] teamRank = new double[n];
        Map<UUID, Double> personal = new LinkedHashMap<>();
        Map<UUID, Double> totals = new LinkedHashMap<>();
        for (UUID id : roster.keySet()) {
            personal.put(id, 0.0);
            totals.put(id, 0.0);
        }

        for (int half = 0; half < 2; half++) {
            if (!activeHalves[half]) continue;
            List<Integer> halfTeams = new ArrayList<>();
            List<UUID> halfPlayers = new ArrayList<>();
            for (int t = 0; t < n; t++) {
                if (teamHalf[t] == half) {
                    halfTeams.add(t);
                    halfPlayers.addAll(teamMembers.get(t));
                }
            }
            if (halfTeams.isEmpty()) continue;

            int hTeams = halfTeams.size();
            double halfBudget = perTeamBudget * hTeams;

            // 1. 68% Team Objective Pool (with 50% capacity anti-stall floor).
            double objPool = 0.68 * halfBudget;
            int sumW = halfTeams.stream().mapToInt(t -> scores[t]).sum();
            double floorW = Math.max(1.0, halfCapacitySeconds(half) * 0.5);
            double denomW = Math.max(sumW, floorW);
            for (int t : halfTeams) {
                teamObj[t] = scores[t] > 0 ? objPool * (scores[t] / denomW) : 0.0;
            }

            // 2. 22% Personal Highlight Pool (with 16.5 * H_teams floor).
            double personalPool = 0.22 * halfBudget;
            int sumC = halfPlayers.stream().mapToInt(this::highlightWeight).sum();
            double floorC = Math.max(1.0, 16.5 * hTeams);
            double denomC = Math.max(sumC, floorC);
            for (UUID id : halfPlayers) {
                int c = highlightWeight(id);
                personal.put(id, c > 0 ? personalPool * (c / denomC) : 0.0);
            }

            // 3. 10% Half-Harbor Rank Pool (ties average spanned slots; 0 weight gets 0).
            double rankPool = 0.10 * halfBudget;
            int slots = Math.min(hTeams, RANK_CURVE.length);
            double curveSum = 0.0;
            for (int i = 0; i < slots; i++) curveSum += RANK_CURVE[i];
            double[] slotPoints = new double[hTeams];
            for (int i = 0; i < slots; i++) {
                slotPoints[i] = curveSum > 0 ? rankPool * (RANK_CURVE[i] / curveSum) : 0.0;
            }

            List<Integer> sorted =
                    halfTeams.stream()
                            .sorted(Comparator.comparingInt((Integer t) -> scores[t]).reversed())
                            .toList();
            int idx = 0;
            while (idx < sorted.size()) {
                int w = scores[sorted.get(idx)];
                int end = idx + 1;
                while (end < sorted.size() && scores[sorted.get(end)] == w) end++;
                if (w > 0) {
                    double avg = 0.0;
                    for (int k = idx; k < end; k++)
                        avg += slotPoints[Math.min(k, slotPoints.length - 1)];
                    avg /= (end - idx);
                    for (int k = idx; k < end; k++) teamRank[sorted.get(k)] = avg;
                }
                idx = end;
            }

            for (int t : halfTeams) {
                List<UUID> members = teamMembers.get(t);
                double teamShare = (teamObj[t] + teamRank[t]) / members.size();
                for (UUID id : members) {
                    totals.put(id, teamShare + personal.get(id));
                }
            }
        }

        return new Settlement(
                teamObj,
                teamRank,
                Collections.unmodifiableMap(personal),
                Collections.unmodifiableMap(totals));
    }

    public boolean finished(int tick) {
        return tick >= finishAt || tick >= timing.limit();
    }
}
