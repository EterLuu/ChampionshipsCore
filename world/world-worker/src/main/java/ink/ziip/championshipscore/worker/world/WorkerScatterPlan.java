package ink.ziip.championshipscore.worker.world;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** Random team assignments to widely separated search areas inside the worker's world border. */
final class WorkerScatterPlan {
    static final int WORLD_SIZE = 16_000;
    static final int BORDER_BUFFER = 3_000;
    static final int MIN_COORDINATE = -WORLD_SIZE / 2 + BORDER_BUFFER;
    static final int MAX_COORDINATE = WORLD_SIZE / 2 - BORDER_BUFFER - 1;
    private static final int MAX_SEARCH_RADIUS = 512;
    private static final int MAX_TERRITORY_GAP = 1_024;

    private static final int MAX_LOCAL_ATTEMPTS = 8;
    private static final int CHUNK = 16;
    private static final int REGION = 512;

    private final Bounds bounds;
    private final Random random;
    private final Map<Integer, SearchArea> preferred;
    private final Map<Integer, SearchArea> reserved = new HashMap<>();
    private final Set<SearchArea> probed = new HashSet<>();
    private final int gap;
    private final int limit;
    private final int localAttempts;

    WorkerScatterPlan(Collection<Integer> teamIds, Random random, int limit) {
        this(teamIds, random, limit, WORLD_SIZE);
    }

    WorkerScatterPlan(Collection<Integer> teamIds, Random random, int limit, double diameter) {
        if (!Double.isFinite(diameter) || diameter < 32 || diameter > 60_000_000)
            throw new IllegalArgumentException("Border cannot fit a safe scatter chunk");
        // Preserve the default 3,000-block margin and shrink it for smaller dimensions.
        int extent =
                Math.max(
                        CHUNK,
                        (int)
                                Math.floor(
                                        diameter / 2
                                                - Math.min(
                                                        BORDER_BUFFER,
                                                        diameter * BORDER_BUFFER / WORLD_SIZE)));
        bounds = new Bounds(-extent, extent - 1);
        if (limit <= 0) throw new IllegalArgumentException("Invalid scatter attempt limit");
        this.random = random;
        this.limit = limit;
        preferred = bounds.create(teamIds, random);
        preferred.forEach(
                (team, area) -> reserved.put(team, bounds.expand(area, preferred.size())));
        gap = preferred.size() < 2 ? 0 : gap(bounds.spacing(preferred.size()));
        localAttempts =
                preferred.size() <= 1 ? limit : Math.clamp(limit / 2, 1, MAX_LOCAL_ATTEMPTS);
    }

    List<Integer> teams() {
        return List.copyOf(preferred.keySet());
    }

    /**
     * Unresolved teams own their entire expanded rectangle. After a safe column is found only the
     * selected chunk stays reserved. A relocation must claim its new chunk before starting I/O.
     */
    SearchArea next(int team, int attempt) {
        if (attempt >= limit) return null;
        SearchArea chunk;
        if (attempt < localAttempts) {
            SearchArea area =
                    attempt < Math.ceilDiv(localAttempts, 2)
                            ? preferred.get(team)
                            : reserved.get(team);
            chunk = sample(area);
        } else {
            chunk = relocate(team);
            if (chunk != null) reserved.put(team, chunk);
        }
        if (chunk != null) probed.add(chunk);
        return chunk;
    }

    void placed(int team, SearchArea chunk) {
        reserved.put(team, chunk);
    }

    private SearchArea sample(SearchArea area) {
        int x = Math.ceilDiv(area.minX, CHUNK);
        int z = Math.ceilDiv(area.minZ, CHUNK);
        int columns = Math.floorDiv(area.maxX + 1, CHUNK) - x;
        int rows = Math.floorDiv(area.maxZ + 1, CHUNK) - z;
        if (columns <= 0 || rows <= 0) return null;
        long count = (long) columns * rows;
        long start =
                count <= Integer.MAX_VALUE ? random.nextInt((int) count) : random.nextLong(count);
        for (int offset = 0; offset < count; offset++) {
            long i = (start + offset) % count;
            var chunk =
                    SearchArea.chunk(
                            (int) (x + i % columns) * CHUNK, (int) (z + i / columns) * CHUNK);
            if (!probed.contains(chunk)) return chunk;
        }
        return null;
    }

    private SearchArea relocate(int team) {
        // One random chunk per region spreads ocean retries across the map without loading any
        // terrain until the other teams' reservations and separation have been checked.
        int low = Math.floorDiv(bounds.min, REGION);
        int high = Math.floorDiv(bounds.max, REGION);
        int side = high - low + 1;
        long cells = (long) side * side;
        long start =
                cells <= Integer.MAX_VALUE ? random.nextInt((int) cells) : random.nextLong(cells);
        SearchArea near = null;
        SearchArea origin = bounds.expand(preferred.get(team), preferred.size());
        for (int i = 0; i < Math.min(cells, 4096); i++) {
            long index = (start + i) % cells;
            int x = (int) (low + index % side) * REGION;
            int z = (int) (low + index / side) * REGION;
            var region =
                    new SearchArea(
                            Math.max(bounds.min, x),
                            Math.min(bounds.max, x + REGION - 1),
                            Math.max(bounds.min, z),
                            Math.min(bounds.max, z + REGION - 1));
            var chunk = sample(region);
            if (chunk == null) continue;
            boolean free = true;
            for (var entry : reserved.entrySet()) {
                if (entry.getKey() != team && !chunk.separated(entry.getValue(), gap)) {
                    free = false;
                    break;
                }
            }
            if (!free) continue;
            if (chunk.separated(origin, 1)) return chunk;
            // With every neighbor still unresolved the team's own territory may be the only
            // legal choice. Use another unvisited chunk there until more reservations shrink.
            if (near == null) near = chunk;
        }
        return near;
    }

    private static int gap(double spacing) {
        return Math.min(MAX_TERRITORY_GAP, (int) Math.floor(spacing / 2));
    }

    static Map<Integer, SearchArea> create(Collection<Integer> teamIds, Random random) {
        return new Bounds(MIN_COORDINATE, MAX_COORDINATE).create(teamIds, random);
    }

    static SearchArea expand(SearchArea area, int teamCount) {
        return new Bounds(MIN_COORDINATE, MAX_COORDINATE).expand(area, teamCount);
    }

    private record Bounds(int min, int max) {
        Map<Integer, SearchArea> create(Collection<Integer> teamIds, Random random) {
            List<Integer> teams = new ArrayList<>(teamIds.stream().distinct().sorted().toList());
            if (teams.isEmpty()) return Map.of();
            if (teams.size() == 1)
                return Map.of(teams.getFirst(), new SearchArea(min, max, min, max));

            int side = (int) Math.ceil(Math.sqrt(teams.size()));
            int radius = radius(side);
            double low = min + radius;
            double high = max - radius;
            List<SearchArea> candidates = new ArrayList<>();
            for (int row = 0; row < side; row++) {
                for (int column = 0; column < side; column++) {
                    int x = (int) Math.round(low + (high - low) * column / (side - 1));
                    int z = (int) Math.round(low + (high - low) * row / (side - 1));
                    candidates.add(new SearchArea(x - radius, x + radius, z - radius, z + radius));
                }
            }
            // Randomize ties, then repeatedly select the area farthest from the closest selected
            // area.
            // Incomplete grids therefore spread across the whole map instead of filling adjacent
            // rows.
            Collections.shuffle(candidates, random);
            List<SearchArea> selected = new ArrayList<>();
            selected.add(candidates.removeLast());
            while (selected.size() < teams.size()) {
                SearchArea farthest = null;
                double greatestDistance = -1;
                for (SearchArea candidate : candidates) {
                    double nearest =
                            selected.stream()
                                    .mapToDouble(candidate::distanceSquared)
                                    .min()
                                    .orElseThrow();
                    if (nearest > greatestDistance) {
                        greatestDistance = nearest;
                        farthest = candidate;
                    }
                }
                selected.add(farthest);
                candidates.remove(farthest);
            }
            Collections.shuffle(teams, random);
            Map<Integer, SearchArea> result = new LinkedHashMap<>();
            for (int index = 0; index < teams.size(); index++)
                result.put(teams.get(index), selected.get(index));
            return Collections.unmodifiableMap(result);
        }

        private int radius(int side) {
            return Math.min(MAX_SEARCH_RADIUS, (max - min) / (4 * side));
        }

        private double spacing(int teamCount) {
            int side = (int) Math.ceil(Math.sqrt(teamCount));
            return (max - min - 2.0 * radius(side)) / (side - 1);
        }

        /** A larger, still isolated search area around the preferred spot. */
        SearchArea expand(SearchArea area, int teamCount) {
            if (teamCount <= 1) return area;
            double spacing = spacing(teamCount);
            double halfWidth = (spacing - gap(spacing)) / 2;
            double x = (area.minX() + area.maxX()) / 2.0;
            double z = (area.minZ() + area.maxZ()) / 2.0;
            return new SearchArea(
                    Math.max(min, (int) Math.ceil(x - halfWidth)),
                    Math.min(max, (int) Math.floor(x + halfWidth)),
                    Math.max(min, (int) Math.ceil(z - halfWidth)),
                    Math.min(max, (int) Math.floor(z + halfWidth)));
        }
    }

    record SearchArea(int minX, int maxX, int minZ, int maxZ) {
        private static SearchArea chunk(int x, int z) {
            return new SearchArea(x, x + CHUNK - 1, z, z + CHUNK - 1);
        }

        boolean separated(SearchArea other, int gap) {
            int dx = Math.max(0, Math.max(minX - other.maxX, other.minX - maxX));
            int dz = Math.max(0, Math.max(minZ - other.maxZ, other.minZ - maxZ));
            return (long) dx * dx + (long) dz * dz >= (long) gap * gap
                    && (Math.floorDiv(maxX, REGION) < Math.floorDiv(other.minX, REGION)
                            || Math.floorDiv(other.maxX, REGION) < Math.floorDiv(minX, REGION)
                            || Math.floorDiv(maxZ, REGION) < Math.floorDiv(other.minZ, REGION)
                            || Math.floorDiv(other.maxZ, REGION) < Math.floorDiv(minZ, REGION));
        }

        private double distanceSquared(SearchArea other) {
            double dx = (minX + maxX - other.minX - other.maxX) / 2.0;
            double dz = (minZ + maxZ - other.minZ - other.maxZ) / 2.0;
            return dx * dx + dz * dz;
        }
    }
}
