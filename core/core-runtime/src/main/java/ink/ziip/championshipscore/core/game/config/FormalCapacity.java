package ink.ziip.championshipscore.core.game.config;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;

import java.util.List;

/** Physical limits, measured on template-local points before mounting a world. */
public record FormalCapacity(int maxTeams, int maxTeamSize, int maxPlayers, String limitingPath) {
    public static final int ANY = Integer.MAX_VALUE;
    public static final FormalCapacity UNLIMITED =
            new FormalCapacity(ANY, ANY, ANY, "shared start");

    public boolean fits(int teams, int largest, int players) {
        return teams <= maxTeams && largest <= maxTeamSize && players <= maxPlayers;
    }

    public static FormalCapacity teams(int count, String path) {
        return new FormalCapacity(Math.max(0, count), ANY, ANY, path);
    }

    public static FormalCapacity players(long count, String path) {
        return new FormalCapacity(ANY, ANY, Math.clamp(count, 0, ANY), path);
    }

    public static FormalCapacity sides(int copies, int members, String path) {
        return new FormalCapacity(
                copies * 2, members, Math.clamp(2L * copies * members, 0, ANY), path);
    }

    public static int distinct(List<ConfiguredLocation> points) {
        if (points == null) return 0;
        return (int)
                points.stream()
                        .filter(java.util.Objects::nonNull)
                        .map(p -> new Position(p.x(), p.y(), p.z()))
                        .distinct()
                        .count();
    }

    private record Position(double x, double y, double z) {}

    public static boolean distinctSelected(
            List<ConfiguredLocation> points, List<Integer> selected) {
        if (points == null || selected.stream().anyMatch(i -> i < 0 || i >= points.size()))
            return false;
        return distinct(selected.stream().map(points::get).toList()) == selected.size();
    }
}
