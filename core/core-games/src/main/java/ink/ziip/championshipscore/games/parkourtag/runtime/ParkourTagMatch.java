package ink.ziip.championshipscore.games.parkourtag.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.parkourtag.geometry.ParkourTagGeometry;
import ink.ziip.championshipscore.games.parkourtag.geometry.ParkourTagLayout;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One team-vs-team Parkour Tag match in a single stamped arena copy. A match runs two cages at
 * once: in the RIGHT cage the right team's chaser hunts the left team's escapees, and in the LEFT
 * cage the left team's chaser hunts the right team's escapees (so each team simultaneously chases
 * and escapes). All geometry is copy-0's config template shifted onto this copy via {@link
 * ParkourTagLayout#delta(int)}. This class holds the per-match geometry and live state (chasers,
 * survive times); the {@link ParkourTagSession} coordinator drives lifecycle, scoring, messaging
 * and boss bars across all matches.
 */
@Getter
public class ParkourTagMatch {
    private final int copyIndex;
    private final ChampionshipTeam right;
    private final ChampionshipTeam left;
    private final ParkourTagGeometry geometry;
    private final ParkourTagRotation rotation;
    private boolean assigned;
    private Set<UUID> admitted;
    private final Set<UUID> creditedClears = new HashSet<>();

    int clearPoints(UUID chaser, int survival, int duration, int base) {
        if (chaser == null || duration <= 0 || survival < 0 || !creditedClears.add(chaser))
            return 0;
        return base * Math.max(0, duration - survival) / duration;
    }

    boolean cleared() {
        return rightTeamSurviveTime >= 0 && leftTeamSurviveTime >= 0;
    }

    int survivors(List<UUID> escapees) {
        return (int) escapees.stream().filter(id -> !playerSurviveTimes.containsKey(id)).count();
    }

    @Setter private UUID rightAreaChaser;
    @Setter private UUID leftAreaChaser;
    @Setter private int rightTeamSurviveTime = -1;
    @Setter private int leftTeamSurviveTime = -1;
    private final Map<UUID, Integer> playerSurviveTimes = new ConcurrentHashMap<>();

    ParkourTagMatch(
            int copyIndex,
            ChampionshipTeam right,
            ChampionshipTeam left,
            ParkourTagGeometry geometry,
            ParkourTagRotation rotation) {
        this.rotation = rotation;
        this.copyIndex = copyIndex;
        this.right = right;
        this.left = left;
        this.geometry = geometry;
    }

    /** Both roles must be possible before either player's quota is consumed. */
    void assignChasers() {
        assignChasers(null);
    }

    void assignChasers(Set<UUID> present) {
        if (assigned) return;
        admitted = present == null ? null : Set.copyOf(present);
        UUID rightId = candidate(right, rightAreaChaser);
        UUID leftId = candidate(left, leftAreaChaser);
        rotation.record(rightId);
        rotation.record(leftId);
        rightAreaChaser = rightId;
        leftAreaChaser = leftId;
        assigned = true;
    }

    private UUID candidate(ChampionshipTeam team, UUID requested) {
        if (admitted == null) return rotation.candidate(team, requested);
        var available = new HashSet<>(team.getMembers());
        available.retainAll(admitted);
        return rotation.candidate(team, requested, available, true);
    }

    public Location getRightPrepareSpot() {
        return geometry.getRightPrepareSpot();
    }

    public Location getLeftPrepareSpot() {
        return geometry.getLeftPrepareSpot();
    }

    public Location getRightChaserButton() {
        return geometry.getRightChaserButton();
    }

    public Location getLeftChaserButton() {
        return geometry.getLeftChaserButton();
    }

    public Location getSpectatorSpawn() {
        return geometry.getSpectatorSpawn();
    }

    public Location getLeftAreaChaserSpawn() {
        return geometry.getLeftZone().getChaserSpawn();
    }

    public List<Location> getLeftAreaEscapeeSpawns() {
        return geometry.getLeftZone().getEscapeeSpawns();
    }

    public Location getRightAreaChaserSpawn() {
        return geometry.getRightZone().getChaserSpawn();
    }

    public List<Location> getRightAreaEscapeeSpawns() {
        return geometry.getRightZone().getEscapeeSpawns();
    }

    public boolean contains(Player player) {
        UUID uuid = player.getUniqueId();
        return right.getMembers().contains(uuid) || left.getMembers().contains(uuid);
    }

    public boolean isInLeftArea(Location location) {
        return geometry.getLeftZone().contains(location);
    }

    public boolean isInRightArea(Location location) {
        return geometry.getRightZone().contains(location);
    }

    public boolean isInArea(Location location) {
        return isInLeftArea(location) || isInRightArea(location);
    }

    public BoundingBox getLeftAreaBox() {
        return geometry.getLeftZone().box();
    }

    public BoundingBox getRightAreaBox() {
        return geometry.getRightZone().box();
    }

    /** Right team's escapees (everyone on the right team except its chaser). */
    public List<UUID> getRightTeamEscapees() {
        List<UUID> escapees = new ArrayList<>();
        for (UUID uuid : right.getMembers()) {
            if ((admitted == null || admitted.contains(uuid)) && !uuid.equals(rightAreaChaser))
                escapees.add(uuid);
        }
        return escapees;
    }

    /** Left team's escapees (everyone on the left team except its chaser). */
    public List<UUID> getLeftTeamEscapees() {
        List<UUID> escapees = new ArrayList<>();
        for (UUID uuid : left.getMembers()) {
            if ((admitted == null || admitted.contains(uuid)) && !uuid.equals(leftAreaChaser))
                escapees.add(uuid);
        }
        return escapees;
    }

    /** Players in the RIGHT cage's escapee role: the left team's online non-chasers. */
    public List<Player> getRightAreaEscapees() {
        List<Player> escapees = new ArrayList<>();
        for (Player player : left.getOnlinePlayers()) {
            if (!player.getUniqueId().equals(leftAreaChaser)) escapees.add(player);
        }
        return escapees;
    }

    /** Players in the LEFT cage's escapee role: the right team's online non-chasers. */
    public List<Player> getLeftAreaEscapees() {
        List<Player> escapees = new ArrayList<>();
        for (Player player : right.getOnlinePlayers()) {
            if (!player.getUniqueId().equals(rightAreaChaser)) escapees.add(player);
        }
        return escapees;
    }

    @Nullable
    public Player getRightAreaChaserPlayer() {
        return rightAreaChaser == null ? null : Bukkit.getPlayer(rightAreaChaser);
    }

    @Nullable
    public Player getLeftAreaChaserPlayer() {
        return leftAreaChaser == null ? null : Bukkit.getPlayer(leftAreaChaser);
    }

    /** Use the same assigned cage for a reconnect and a forced move outside this copy. */
    @Nullable
    Location cageSpawn(UUID player) {
        if (player.equals(rightAreaChaser)) return getRightAreaChaserSpawn();
        if (player.equals(leftAreaChaser)) return getLeftAreaChaserSpawn();
        List<Location> spawns;
        if (right.getMembers().contains(player)) spawns = getLeftAreaEscapeeSpawns();
        else if (left.getMembers().contains(player)) spawns = getRightAreaEscapeeSpawns();
        else return null;
        return spawns.isEmpty() ? null : spawns.getFirst();
    }

    public boolean isChaser(Player player) {
        UUID uuid = player.getUniqueId();
        return uuid.equals(rightAreaChaser) || uuid.equals(leftAreaChaser);
    }

    /** Records only the first elimination, whether caused by a tag or a disconnect. */
    public boolean recordElimination(UUID player, int elapsed) {
        if (player.equals(rightAreaChaser)
                || player.equals(leftAreaChaser)
                || (!right.getMembers().contains(player) && !left.getMembers().contains(player)))
            return false;
        return playerSurviveTimes.putIfAbsent(player, elapsed) == null;
    }

    /** The opposite cage hosts the surviving runners of the team whose chaser just cleared. */
    List<UUID> mirrorSurvivors(ChampionshipTeam caught) {
        var runners = caught.equals(right) ? getLeftTeamEscapees() : getRightTeamEscapees();
        return runners.stream().filter(id -> !playerSurviveTimes.containsKey(id)).toList();
    }

    public boolean isEscapee(Player player) {
        return getRightAreaEscapees().contains(player) || getLeftAreaEscapees().contains(player);
    }

    @Nullable
    public UUID getAreaChaser(Location location) {
        if (isInLeftArea(location)) return leftAreaChaser;
        if (isInRightArea(location)) return rightAreaChaser;
        return null;
    }

    /** Total escapees in the cage that {@code location} is in (used by placeholders). */
    public int getAreaEscapeesNums(Location location) {
        if (isInLeftArea(location)) return Math.max(0, getRightTeamEscapees().size());
        if (isInRightArea(location)) return Math.max(0, getLeftTeamEscapees().size());
        return 0;
    }

    /** Still-alive escapees in the cage that {@code location} is in (used by placeholders). */
    public int getAreaSurvivedEscapeesNums(Location location) {
        if (isInLeftArea(location)) return Math.max(0, survivors(getRightTeamEscapees()));
        if (isInRightArea(location)) return Math.max(0, survivors(getLeftTeamEscapees()));
        return 0;
    }

    /**
     * Recomputes whether either team has now been fully caught, stamping its survive time at {@code
     * elapsed} seconds. Returns the teams that became fully caught on THIS call (for the
     * coordinator to announce).
     */
    public List<ChampionshipTeam> updateTeamSurviveTimes(int elapsed) {
        List<ChampionshipTeam> newlyCaught = new ArrayList<>();
        int rightSurvivor = survivors(getRightTeamEscapees());
        int leftSurvivor = survivors(getLeftTeamEscapees());
        if (rightAreaChaser != null && rightSurvivor == 0 && rightTeamSurviveTime == -1) {
            rightTeamSurviveTime = elapsed;
            newlyCaught.add(right);
        }
        if (leftAreaChaser != null && leftSurvivor == 0 && leftTeamSurviveTime == -1) {
            leftTeamSurviveTime = elapsed;
            newlyCaught.add(left);
        }
        return newlyCaught;
    }

    private final Set<UUID> spentFeathers = new HashSet<>();

    boolean useFeather(UUID id) {
        return (id.equals(rightAreaChaser) || id.equals(leftAreaChaser)) && spentFeathers.add(id);
    }

    void reconcileRunners(java.util.function.Predicate<UUID> present) {
        for (var runners : List.of(getRightTeamEscapees(), getLeftTeamEscapees()))
            for (var id : runners) if (!present.test(id)) recordElimination(id, 0);
    }
}
