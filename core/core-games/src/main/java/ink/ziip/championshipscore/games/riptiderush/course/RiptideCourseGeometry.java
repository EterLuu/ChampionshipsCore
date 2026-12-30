package ink.ziip.championshipscore.games.riptiderush.course;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

/** Cardinal centre line for a reserved corridor or a planned course. */
public final class RiptideCourseGeometry {
    private final Location start;
    private final int stepX;
    private final int stepZ;
    private final int crossX;
    private final int crossZ;
    private final int totalSteps;
    private final int floorY;
    private final int halfWidth;
    private final int halfLength;

    private RiptideCourseGeometry(
            Location start,
            int stepX,
            int stepZ,
            int totalSteps,
            int floorY,
            int halfWidth,
            int halfLength) {
        if (!validLength(totalSteps)) throw new IllegalArgumentException("Invalid course length");
        this.start = start.clone();
        this.stepX = stepX;
        this.stepZ = stepZ;
        this.crossX = stepZ;
        this.crossZ = -stepX;
        this.totalSteps = totalSteps;
        this.floorY = floorY;
        this.halfWidth = halfWidth;
        this.halfLength = halfLength;
    }

    public static boolean validLength(Integer length) {
        return length != null && length >= 16 && length <= 4096;
    }

    public static boolean cardinalYaw(float yaw) {
        return yaw % 90 == 0;
    }

    public static boolean validDimension(int blocks) {
        return blocks >= 3 && blocks % 2 == 1;
    }

    public static @NotNull RiptideCourseGeometry resolve(
            @NotNull Location start, int length, int raftWidth, int raftLength) {
        if (!cardinalYaw(start.getYaw()) || start.getPitch() != 0)
            throw new IllegalArgumentException("Expected an axis-aligned start-point");
        if (!validDimension(raftWidth) || !validDimension(raftLength))
            throw new IllegalArgumentException("Invalid raft dimensions");
        int direction = Math.floorMod((int) ((start.getYaw() % 360) / 90), 4);
        int stepX = direction == 1 ? -1 : direction == 3 ? 1 : 0;
        int stepZ = direction == 0 ? 1 : direction == 2 ? -1 : 0;
        return new RiptideCourseGeometry(
                start, stepX, stepZ, length, start.getBlockY() - 1, raftWidth / 2, raftLength / 2);
    }

    /** Evenly maps the ordered logical level list to physical points on the centre line. */
    public int levelStep(int index, int levelCount) {
        if (index < 0 || index >= levelCount || levelCount < 1)
            throw new IllegalArgumentException("invalid level index");
        return (int) Math.round((index + 1D) * totalSteps / (levelCount + 1D));
    }

    /** Preserve the map anchor and direction while resolving a round's chosen finish. */
    public RiptideCourseGeometry withLength(int steps) {
        return new RiptideCourseGeometry(start, stepX, stepZ, steps, floorY, halfWidth, halfLength);
    }

    public @NotNull Location centerAt(int forwardStep) {
        return locationAt(forwardStep, 0);
    }

    public @NotNull Location locationAt(int forwardStep, int lateral) {
        return new Location(
                start.getWorld(),
                blockX(forwardStep, lateral) + 0.5D,
                floorY + 1D,
                blockZ(forwardStep, lateral) + 0.5D,
                start.getYaw(),
                start.getPitch());
    }

    /** Four separated deck positions, reused by each team's members. */
    public @NotNull Location teamSpawn(int memberIndex) {
        int slot = Math.floorMod(memberIndex, 4);
        int forward = (slot < 2 ? -1 : 1) * Math.min(2, halfLength);
        int lateral = (slot % 2 == 0 ? -1 : 1) * Math.min(2, halfWidth);
        return locationAt(forward, lateral);
    }

    /** All stopped decks end one block before their gold entrance. */
    public int stoppedStep(int entranceStep) {
        return entranceStep - halfLength - 1;
    }

    /** The stopped deck and its entrance occupy the same longitudinal span for every child type. */
    public int occupiedStart(RiptideCoursePlan.Level level) {
        return level.stopsRaft()
                ? stoppedStep(level.step()) - halfLength
                : level.step() - level.extent();
    }

    int occupiedEnd(RiptideCoursePlan.Level level) {
        return level.stopsRaft() ? level.step() : level.step() + level.extent();
    }

    public int blockX(int forwardStep, int lateralOffset) {
        return start.getBlockX() + stepX * forwardStep + crossX * lateralOffset;
    }

    public int blockZ(int forwardStep, int lateralOffset) {
        return start.getBlockZ() + stepZ * forwardStep + crossZ * lateralOffset;
    }

    /** Signed distance from the centre line; positive is left in the players' forward direction. */
    public double lateralOffset(@NotNull Location location, int forwardStep) {
        Location center = centerAt(forwardStep);
        return (location.getX() - center.getX()) * crossX
                + (location.getZ() - center.getZ()) * crossZ;
    }

    public double forwardOffset(@NotNull Location location, int forwardStep) {
        Location center = centerAt(forwardStep);
        return (location.getX() - center.getX()) * stepX
                + (location.getZ() - center.getZ()) * stepZ;
    }

    /** Positive-area overlap of the player's 0.6-block footprint with a physical deck cell. */
    public static boolean overlapsCell(Location feet, int x, int z) {
        double radius = 0.3D;
        double epsilon = 1e-7D;
        return feet.getX() + radius > x + epsilon
                && feet.getX() - radius < x + 1D - epsilon
                && feet.getZ() + radius > z + epsilon
                && feet.getZ() - radius < z + 1D - epsilon;
    }

    /**
     * Tests only the moving raft's footprint. Vertical support is deliberately separate because a
     * player may jump above the deck while temporarily outside the footprint.
     */
    public boolean containsMovingRaftHorizontally(
            @NotNull Location location, int completedSteps, double horizontalPadding) {
        if (location.getWorld() == null
                || start.getWorld() == null
                || !location.getWorld().getName().equals(start.getWorld().getName())) return false;
        Location center = centerAt(completedSteps);
        double dx = location.getX() - center.getX();
        double dz = location.getZ() - center.getZ();
        double along = dx * stepX + dz * stepZ;
        double across = dx * crossX + dz * crossZ;
        return Math.abs(along) <= halfLength + 0.5D + horizontalPadding
                && Math.abs(across) <= halfWidth + 0.5D + horizontalPadding;
    }

    public BlockBox area(int margin, int drop, int height) {
        int lateral = halfWidth + margin;
        return worldBounds(
                new BlockBox(
                        new Vector(-lateral, -drop, -halfLength - margin),
                        new Vector(lateral, height, totalSteps + halfLength + margin)));
    }

    /** Cardinal rotation keeps opposite corners diagonal in world space. */
    public BlockBox worldBounds(BlockBox local) {
        return BlockBox.between(worldBlock(local.min()), worldBlock(local.max()));
    }

    private Vector worldBlock(Vector point) {
        int forward = point.getBlockZ(), lateral = point.getBlockX();
        return new Vector(
                blockX(forward, lateral), floorY + point.getBlockY(), blockZ(forward, lateral));
    }

    public int stepX() {
        return stepX;
    }

    public int stepZ() {
        return stepZ;
    }

    public int totalSteps() {
        return totalSteps;
    }

    public int floorY() {
        return floorY;
    }

    public int halfWidth() {
        return halfWidth;
    }

    public int halfLength() {
        return halfLength;
    }

    public int raftWidth() {
        return halfWidth * 2 + 1;
    }

    public int raftLength() {
        return halfLength * 2 + 1;
    }

    /** Keep the deck lattice symmetric about both axes, with a full player margin. */
    private static int seats(int dimension) {
        int count = (int) ((dimension - .6) / SpawnScatterUtil.SPACING) + 1;
        return count - count % 2;
    }

    public int spawnCapacity() {
        return spawnCapacity(raftWidth(), raftLength());
    }

    public static int spawnCapacity(int width, int length) {
        return validDimension(width) && validDimension(length) ? seats(width) * seats(length) : 0;
    }

    public Location deckSpawn(int index) {
        int slot = Math.floorMod(index, spawnCapacity());
        int half = seats(raftWidth()) / 2;
        int quadrant = slot % 4;
        int rank = slot / 4;
        // Fill a square from the middle out, alternating quadrants at each distance.
        int depth = seats(raftLength()) / 2;
        int ring = 0;
        while (rank >= Math.min(half, ring + 1) * Math.min(depth, ring + 1)) ring++;
        int offset = rank - Math.min(half, ring) * Math.min(depth, ring);
        int row = ring < depth ? Math.min(half, ring + 1) : 0;
        double lateral =
                ((offset < row ? offset : ring) + .5)
                        * SpawnScatterUtil.SPACING
                        * (quadrant % 2 == 0 ? -1 : 1);
        double forward =
                ((offset < row ? ring : offset - row) + .5)
                        * SpawnScatterUtil.SPACING
                        * (quadrant < 2 ? -1 : 1);
        return centerAt(0)
                .add(stepX * forward + crossX * lateral, 0, stepZ * forward + crossZ * lateral);
    }
}
