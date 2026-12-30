package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.CourseInspection;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

public final class RobotPrepareFlow extends PrepareFlowDefinition {
    public String worldName(SetupTarget target) {
        return target.worldName();
    }

    public Location copyZeroLocation(SetupTarget target) {
        return target.config().getSpectatorSpawnPoint();
    }

    public List<PrepareStep> buildSteps(SetupTarget target) {
        RobotConfig config = (RobotConfig) target.config();
        return List.of(
                new PrepareStep(
                        "stamp",
                        LegacyText.component(
                                GuiConfig.text("map-editor.menus.step-list.items.stamp.title")),
                        LegacyText.component(
                                GuiConfig.line("map-editor.menus.step-list.items.stamp.lore", 0)),
                        Material.DISPENSER,
                        StepCaptureType.STAMP) {
                    @Override
                    public boolean isSet(PrepareSession session) {
                        return session != null && session.isStamped() && config.isLaneLayoutReady();
                    }

                    @Override
                    public String stamp(PrepareSession session, Player player, int count) {
                        if (!target.canSaveMap() || !session.correctWorld(player))
                            return CoreMessages.formatAdminError(
                                    MessageConfig.codeText("studio.template.failure"));
                        session.setStamped(false);
                        try {
                            configureLanes(session.getPlugin(), player.getWorld(), config, count);
                            config.recordLaneLayout(count);
                            if (!config.markPrepareWorldBuilt())
                                return CoreMessages.formatAdminError(
                                        MapEditorMessages.MAP_EDITOR_SESSION_SAVE_FAILED);
                            session.setStamped(true);
                            return CoreMessages.formatAdminSuccess(
                                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_TOTAL_SET
                                            .replace("%count%", String.valueOf(count))
                                            .replace("%copies%", String.valueOf(count - 1)));
                        } catch (Exception e) {
                            return CoreMessages.formatAdminError(
                                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED.replace(
                                            "%detail%", e.getMessage()));
                        }
                    }
                });
    }

    static void requireSource(RobotConfig config) throws IOException {
        if (!config.isPrepareWorldBuilt())
            throw new IOException(MessageConfig.codeText("studio.games.IAmNotARobot.no-venue"));
        var error = config.settingsError();
        if (error != null) throw new IOException(error);
    }

    /** Snapshot the existing venue before touching any other lane. */
    static void configureLanes(RuntimePlugin plugin, World world, RobotConfig config, int lanes)
            throws IOException {
        requireSource(config);
        if (lanes < 1)
            throw new IOException(MapEditorMessages.MAP_EDITOR_STEP_ARENA_COUNT_POSITIVE);
        if (lanes > VerificationCourse.MAX_LANES)
            throw new IOException(
                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_MAX_COUNT.replace(
                            "%max%", String.valueOf(VerificationCourse.MAX_LANES)));
        if (world == null
                || (!config.runtimeWorldName().isBlank()
                        && !world.getName().equals(config.runtimeWorldName())))
            throw new IOException(MessageConfig.codeText("studio.games.IAmNotARobot.venue-state"));
        var faults = new CourseInspection(world, config.laneDelta(0)).check(config.getCourse());
        if (!faults.isEmpty())
            throw new IOException(
                    MessageConfig.codeText("studio.games.IAmNotARobot.no-venue")
                            + " "
                            + String.join(" ", faults));
        int previous = config.lanesToClear();
        var grid = config.grid();
        var size = config.getCourse().bounds().size();
        File schematic = new File(config.mapSchematicsDir(), "venue.schem");
        if (lanes > 1) {
            Files.createDirectories(schematic.toPath().getParent());
            var edits = plugin.getWorldEditManager();
            edits.saveCuboidAsSchematic(world, grid.origin(0), size, schematic);
            if (!size.equals(edits.getSchematicDimensions(schematic)))
                throw new IOException(
                        MessageConfig.codeText("studio.four-arenas.template-mismatch"));
        }
        if (!config.beginLaneReplication(Math.max(previous, lanes)))
            throw new IOException(MessageConfig.codeText("studio.games.IAmNotARobot.venue-state"));
        if (previous > 1) ArenaPreparer.clearAdditionalCopies(plugin, world, grid, previous, size);
        if (lanes > 1) ArenaPreparer.stampAdditionalCopies(plugin, world, schematic, grid, lanes);
        for (int lane = 1; lane < lanes; lane++) {
            faults = new CourseInspection(world, config.laneDelta(lane)).check(config.getCourse());
            if (!faults.isEmpty()) throw new IOException(String.join(" ", faults));
        }
    }

    @Override
    public List<String> validateForDisplay(PrepareSession session) {
        var errors = super.validate(session);
        var config = (RobotConfig) session.getTarget().config();
        if (!config.isPrepareWorldBuilt())
            errors.add(MessageConfig.codeText("studio.games.IAmNotARobot.no-venue"));
        return errors;
    }

    @Override
    public List<String> validate(PrepareSession session) {
        var errors = validateForDisplay(session);
        if (!errors.isEmpty()) return errors;
        var config = (RobotConfig) session.getTarget().config();
        World world = Bukkit.getWorld(session.getTarget().worldName());
        if (world == null) {
            errors.add(MessageConfig.codeText("studio.games.IAmNotARobot.venue-state"));
            return errors;
        }
        for (int lane = 0; lane < config.getLanes(); lane++) {
            var faults =
                    new CourseInspection(world, config.laneDelta(lane)).check(config.getCourse());
            for (String fault : faults)
                if (errors.size() < CourseInspection.MAX_FAULTS) errors.add(fault);
        }
        return errors;
    }
}
