package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.JointPlaza;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderHall;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
import ink.ziip.championshipscore.games.prepare.step.ConfirmWorldStep;
import ink.ziip.championshipscore.games.prepare.step.StampStep;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Prepare flow for I am not a ROBOT. Copy 0 is kept as the single editable master venue (Stage 0
 * modern city block, warehouse, and subsequent rooms); copies {@code 1..count-1} are automatically
 * cloned from Copy 0 along the 256-block venue grid.
 */
public final class RobotPrepareFlow extends PrepareFlowDefinition {
    public String worldName(SetupTarget target) {
        return target.worldName();
    }

    public boolean isInCorrectWorld(Player player, SetupTarget target) {
        return player.getWorld().getName().equals(target.worldName());
    }

    public Location copyZeroLocation(SetupTarget target) {
        return target.config().getSpectatorSpawnPoint();
    }

    public List<PrepareStep> buildSteps(SetupTarget target) {
        RobotConfig config = (RobotConfig) target.config();
        return List.of(
                new ConfirmWorldStep(
                        p -> isInCorrectWorld(p, target),
                        target.worldName(),
                        !config.isWorldLocked()),
                new StampStep(
                        RobotPrepareFlow::roomTemplate,
                        EntryTrack.GRID,
                        (t, n) -> config.recordLaneLayout(n),
                        VerificationCourse.MAX_LANES) {
                    @Override
                    public boolean isSet(PrepareSession session) {
                        return super.isSet(session) && config.isLaneLayoutReady();
                    }

                    @Override
                    protected void stampCopies(
                            RuntimePlugin plugin, World world, File file, ArenaGrid grid, int count)
                            throws IOException {
                        configureLanes(plugin, world, config, count);
                    }
                });
    }

    /**
     * Only a new draft can seed Copy 0. The caller records the validated layout with its stamp or
     * publication metadata after this method returns.
     */
    public static void configureLanes(
            RuntimePlugin plugin, World world, RobotConfig config, int lanes) throws IOException {
        if (lanes < 1 || lanes > VerificationCourse.MAX_LANES)
            throw new IOException(MessageConfig.codeText("robot.settings"));

        if (world == null || !world.getName().equals(config.getConfiguredWorld()))
            throw new IOException(MessageConfig.codeText("robot.venue-state"));
        if (!config.isPrepareWorldBuilt()) {
            for (Vector floor : floors(0))
                if (!empty(world, floor))
                    throw new IOException(MessageConfig.codeText("robot.venue-state"));
            if (!config.beginMasterInitialization())
                throw new IOException(MessageConfig.codeText("robot.venue-state"));
            buildMasterVenue(plugin, world);
            requireFloors(world, 0);
            if (!config.completeMasterInitialization())
                throw new IOException(MessageConfig.codeText("robot.venue-state"));
        } else {
            if (!config.beginLaneReplication(config.lanesToClear()))
                throw new IOException(MessageConfig.codeText("robot.venue-state"));
            requireFloors(world, 0);
        }
        int previousLanes = config.lanesToClear();
        if (previousLanes < 1 || previousLanes > VerificationCourse.MAX_LANES)
            throw new IOException(MessageConfig.codeText("robot.settings"));
        replicateMasterVenue(plugin, world, config, previousLanes, lanes);
        for (int lane = 1; lane < lanes; lane++) requireFloors(world, lane);
    }

    private static List<Vector> floors(int lane) {
        var points = new ArrayList<Vector>();
        for (int slot = 0; slot < EntryTrack.COUNT; slot++) {
            points.add(
                    EntryTrack.origin(lane)
                            .add(EntryTrack.forSlot(slot).spawn())
                            .subtract(new Vector(0, 1, 0)));
        }
        points.add(
                VerificationCourse.GRID
                        .origin(lane)
                        .add(new Vector(9, 0, VerificationCourse.FINISH)));
        return points;
    }

    private static boolean empty(World world, Vector point) {
        return world.getBlockAt(point.getBlockX(), point.getBlockY(), point.getBlockZ()).isEmpty();
    }

    private static void requireFloors(World world, int lane) throws IOException {
        for (Vector point : floors(lane)) {
            if (!world.getBlockAt(point.getBlockX(), point.getBlockY(), point.getBlockZ())
                    .isSolid())
                throw new IOException(
                        MessageConfig.codeText(
                                "robot.venue-floor",
                                point.getBlockX(),
                                point.getBlockY(),
                                point.getBlockZ()));
        }
    }

    private static File roomTemplate(RuntimePlugin plugin) {
        File custom = new File(plugin.getDataFolder(), "iamnotarobot/verification.schem");
        return custom.isFile()
                ? custom
                : new File(plugin.getDataFolder(), VerificationCourse.STRUCTURE);
    }

    public static File venueSchematic(RuntimePlugin plugin, String mapName) {
        return new File(
                plugin.getDataFolder(), "iamnotarobot/schematics/" + mapName + "/venue.schem");
    }

    /** Seeds only Copy 0 (the master venue) from the bundled templates and closes its gates. */
    private static void buildMasterVenue(RuntimePlugin plugin, World world) throws IOException {
        ArenaPreparer.stampCopies(plugin, world, roomTemplate(plugin), VerificationCourse.GRID, 1);
        ArenaPreparer.stampCopies(
                plugin,
                world,
                new File(plugin.getDataFolder(), EntryTrack.STRUCTURE),
                EntryTrack.GRID,
                1);
        Vector origin = VerificationCourse.GRID.origin(0);
        ArenaPreparer.stampCopies(
                plugin,
                world,
                new File(plugin.getDataFolder(), WarehouseRoom.STRUCTURE),
                WarehouseRoom.GRID,
                1);
        WarehouseRoom.setGates(world, origin.clone(), true, false);
        ArenaPreparer.stampCopies(
                plugin,
                world,
                new File(plugin.getDataFolder(), SliderHall.STRUCTURE),
                SliderHall.GRID,
                1);
        VerificationCourse.closeSliderEntrance(world, origin.clone());
        VerificationCourse.setGate(world, origin.clone(), VerificationCourse.Room.SLIDER, false);
        ArenaPreparer.stampCopies(
                plugin,
                world,
                new File(plugin.getDataFolder(), JointPlaza.STRUCTURE),
                JointPlaza.GRID,
                1);
        buildSprint(world, roomTemplate(plugin), origin);
        VerificationCourse.setGate(world, origin, VerificationCourse.Room.JOINT, false);
        EntryTrack.setStartGate(world, EntryTrack.origin(0), false);
    }

    private static void buildSprint(World world, File template, Vector origin) throws IOException {
        var palette = Bukkit.getStructureManager().loadStructure(template).getPalettes().getFirst();
        int sprintStart = VerificationCourse.Room.SPRINT.start();
        for (var cell : palette.getBlocks()) {
            if (cell.getZ() < sprintStart) continue;
            var target =
                    world.getBlockAt(
                            origin.getBlockX() + cell.getX(),
                            origin.getBlockY() + cell.getY(),
                            origin.getBlockZ() + cell.getZ());
            var data = cell.getBlockData();
            if (cell instanceof TileState) cell.copy(target.getLocation()).update(true, false);
            else if (!target.getBlockData().equals(data)) target.setBlockData(data, false);
        }
    }

    /**
     * Snapshots the live master before replacing generated copies. Only lanes 1 and above are
     * edited.
     */
    private static void replicateMasterVenue(
            RuntimePlugin plugin, World world, RobotConfig config, int previousLanes, int lanes)
            throws IOException {
        File schematic =
                config.assetRoot()
                        .toPath()
                        .resolve("iamnotarobot/schematics")
                        .resolve(config.getConfigName())
                        .resolve("venue.schem")
                        .toFile();
        if (lanes > 1) {
            plugin.getWorldEditManager()
                    .saveCuboidAsSchematic(
                            world,
                            VerificationCourse.VENUE_GRID.origin(0),
                            VerificationCourse.VENUE_SIZE,
                            schematic);
            // Only claim new slots once a snapshot exists. A failed snapshot never touched them.
            if (lanes > previousLanes && !config.beginLaneReplication(lanes))
                throw new IOException(MessageConfig.codeText("robot.venue-state"));
        }
        if (previousLanes > 1) {
            ArenaPreparer.clearAdditionalCopies(
                    plugin,
                    world,
                    VerificationCourse.VENUE_GRID,
                    previousLanes,
                    VerificationCourse.VENUE_SIZE);
        }
        if (lanes > 1)
            ArenaPreparer.stampAdditionalCopies(
                    plugin, world, schematic, VerificationCourse.VENUE_GRID, lanes);
    }

    @Override
    public List<String> validateForDisplay(PrepareSession session) {
        var errors = super.validate(session);
        if (!((RobotConfig) session.getTarget().config()).validSettings())
            errors.add(MessageConfig.codeText("robot.settings"));
        return errors;
    }

    @Override
    public List<String> validate(PrepareSession session) {
        var errors = validateForDisplay(session);
        if (!errors.isEmpty()) return errors;
        var config = (RobotConfig) session.getTarget().config();
        World world = Bukkit.getWorld(config.getConfiguredWorld());
        if (world == null) {
            errors.add(MessageConfig.codeText("robot.venue-state"));
            return errors;
        }
        try {
            for (int lane = 0; lane < config.getLanes(); lane++) requireFloors(world, lane);
        } catch (IOException failure) {
            errors.add(failure.getMessage());
        }
        return errors;
    }
}
