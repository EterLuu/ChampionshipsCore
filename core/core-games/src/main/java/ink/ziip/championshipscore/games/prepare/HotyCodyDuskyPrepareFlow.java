package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Guided setup for a Hoty Cody Dusky region in its shared permanent world. */
public final class HotyCodyDuskyPrepareFlow extends PrepareFlowDefinition {
    @Override
    public @NotNull String worldName(@NotNull SetupTarget target) {
        return target.worldName();
    }

    @Override
    public @NotNull Location copyZeroLocation(@NotNull SetupTarget target) {
        HotyCodyDuskyConfig config = cfg(target);
        if (config.getSpectatorSpawnPoint() != null) return config.getSpectatorSpawnPoint();
        World world = Bukkit.getWorld(target.worldName());
        return world == null ? CCConfig.lobbyLocation() : world.getSpawnLocation();
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        java.io.File schematic =
                new java.io.File(target.config().mapSchematicsDir(), "arena.schem");
        return List.of(
                new ink.ziip.championshipscore.games.prepare.step.SchematicStep(
                        plugin -> schematic,
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.HotyCodyDusky.items.save-template.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.HotyCodyDusky.items.save-template.lore",
                                        0))) {
                    @Override
                    protected void onSchematicSaved(
                            PrepareSession session, Player player, java.io.File file) {
                        Vector[] selected =
                                session.getPlugin()
                                        .getWorldEditManager()
                                        .getPlayerSelection(player, true);
                        cfg(session.getTarget()).setAreaPos1(selected[0]);
                        cfg(session.getTarget()).setAreaPos2(selected[1]);
                    }
                },
                ink.ziip.championshipscore.games.prepare.step.StampStep.adaptiveKeepingSource(
                        plugin -> schematic,
                        (t, size) -> cfg(t).prepareCopyGrid(size),
                        (t, count) -> cfg(t).setCopies(count),
                        (session, world) -> {
                            var previous = cfg(session.getTarget());
                            var size = previous.getCopySize();
                            if (size == null) return;
                            var grid = previous.getCopyGrid();
                            for (int i = 1; i < session.replication().previousCount(); i++) {
                                var origin = grid.origin(i);
                                BasinMechanisms.clear(
                                        world,
                                        org.bukkit.util.BoundingBox.of(
                                                origin, origin.clone().add(size)));
                                try {
                                    session.getPlugin()
                                            .getWorldEditManager()
                                            .clearCuboid(world, origin, size);
                                } catch (Exception failure) {
                                    throw new IllegalStateException(
                                            "Cannot clear basin " + i, failure);
                                }
                            }
                        }),
                new StandAndRunStep(
                        "spectator_spawn",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.items.spectator-spawn.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.items.spectator-spawn.lore",
                                        0)),
                        Material.ENDER_EYE,
                        t -> cfg(t).getSpectatorSpawnPoint() != null,
                        (t, l) -> cfg(t).setSpectatorSpawnPoint(l),
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_STEP_SPECTATOR_SPAWN_POINT_SET)),
                new StandAndRunStep(
                        "player_spawn",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.HotyCodyDusky.items.player-spawn.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.HotyCodyDusky.items.player-spawn.lore",
                                        0)),
                        Material.PLAYER_HEAD,
                        t -> cfg(t).getCopySpawn() != null || !cfg(t).getSpawnPoints().isEmpty(),
                        (t, l) -> {
                            var config = cfg(t);
                            config.setCopySpawn(l);
                            if (!config.getSpawnPoints().isEmpty()) {
                                var points = new java.util.ArrayList<>(config.getSpawnPoints());
                                points.set(0, config.capturePoint(l));
                                config.setSpawnPoints(points);
                            }
                        },
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_STEP_PLAYER_SPAWN_POINT_SET)));
    }

    @Override
    public void afterStamp(PrepareSession session, World world) {
        BasinMechanisms.replicate(world, cfg(session.getTarget()));
    }

    @Override
    public List<String> validateForDisplay(PrepareSession session) {
        return super.validate(session);
    }

    @Override
    public List<String> validate(PrepareSession session) {
        var errors = super.validate(session);
        try {
            var config = cfg(session.getTarget());
            config.validateLayout();
            var world = Bukkit.getWorld(session.getTarget().worldName());
            if (world == null) {
                errors.add(MessageConfig.codeText("studio.template.failure"));
                return errors;
            }
            if (!config.isPrebuilt()) BasinMechanisms.verify(world, config);
            var boxes = config.getCopyBoxes();
            int limit =
                    config.getFormalMaxPlayersPerArena() == null
                            ? 16
                            : config.getFormalMaxPlayersPerArena();
            var roster =
                    java.util.stream.IntStream.range(0, Math.clamp(limit, 1, 64))
                            .mapToObj(i -> new java.util.UUID(0, i))
                            .toList();
            for (int i = 0; i < boxes.size(); i++) {
                var spawn = config.spawn(i);
                var box = boxes.get(i);
                var baseY = config.getCopyGrid().origin(i).getY();
                for (int x = (spawn.getBlockX() - 8) >> 4; x <= (spawn.getBlockX() + 8) >> 4; x++)
                    for (int z = (spawn.getBlockZ() - 8) >> 4;
                            z <= (spawn.getBlockZ() + 8) >> 4;
                            z++) world.getChunkAt(x, z);
                try {
                    SpawnScatterUtil.compact(
                            spawn,
                            roster,
                            0,
                            at ->
                                    box.contains(at.toVector())
                                            && config.belowCeiling(baseY, at.getY())
                                            && (config.getSafeFloorOffset() == null
                                                    || at.getY()
                                                            > baseY + config.getSafeFloorOffset()));
                } catch (IllegalStateException failure) {
                    errors.add(
                            MessageConfig.codeText(
                                    "studio.games.HotyCodyDusky.validation.spawn-surface",
                                    i + 1,
                                    failure.getMessage()));
                }
            }
        } catch (IllegalArgumentException invalid) {
            errors.add(invalid.getMessage());
        }
        return errors;
    }

    private static HotyCodyDuskyConfig cfg(SetupTarget target) {
        return (HotyCodyDuskyConfig) target.config();
    }
}
