package ink.ziip.championshipscore.games.prepare.tntrun;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.prepare.PrepareFlowDefinition;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.step.SchematicStep;
import ink.ziip.championshipscore.games.prepare.step.StampStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.List;

/** Unified prepare flow for TNT Run's one match with several load-balancing arena copies. */
public class TNTRunPrepareFlow extends PrepareFlowDefinition {
    @Override
    public @NotNull String worldName(@NotNull SetupTarget target) {
        return target.worldName();
    }

    @Override
    public @NotNull Location copyZeroLocation(@NotNull SetupTarget target) {
        Location spawn = GameSpawnResolver.resolve(target.config());
        if (spawn != null) return spawn;
        World world = Bukkit.getWorld(target.worldName());
        return world == null
                ? CCConfig.lobbyLocation()
                : cfg(target).getCopyGrid().origin(0).toLocation(world);
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        File schematic = new File(target.config().mapSchematicsDir(), "arena.schem");
        return List.of(
                new SchematicStep(
                        plugin -> schematic,
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.TNTRun.items.save-template.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.TNTRun.items.save-template.lore",
                                        0))) {
                    @Override
                    protected void onSchematicSaved(
                            @NotNull PrepareSession session,
                            @NotNull Player player,
                            @NotNull File file) {
                        Vector[] selection =
                                session.getPlugin()
                                        .getWorldEditManager()
                                        .getPlayerSelection(player, true);
                        cfg(session.getTarget()).setAreaPos1(selection[0]);
                        cfg(session.getTarget()).setAreaPos2(selection[1]);
                    }
                },
                new TNTRunEliminationHeightStep(),
                StampStep.adaptiveKeepingSource(
                        plugin -> schematic,
                        (t, size) -> cfg(t).prepareCopyGrid(size),
                        (t, count) -> cfg(t).setCopies(count),
                        (session, world) -> {
                            TNTRunConfig previous = cfg(session.getTarget());
                            ArenaPreparer.clearAdditionalCopies(
                                    session.getPlugin(),
                                    world,
                                    previous.getCopyGrid(),
                                    session.replication().previousCount(),
                                    previous.getCopySize());
                        }),
                new StandAndRunStep(
                        "copy_spawn",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.TNTRun.items.spawn.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.TNTRun.items.spawn.lore",
                                        0)),
                        Material.ELYTRA,
                        t -> cfg(t).getCopySpawn() != null,
                        (t, loc) -> cfg(t).setCopySpawn(loc),
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_TNT_SPAWN_SET)),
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
                        (t, loc) -> cfg(t).setSpectatorSpawnPoint(loc),
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_STEP_SPECTATOR_SPAWN_POINT_SET)));
    }

    private static TNTRunConfig cfg(SetupTarget target) {
        return (TNTRunConfig) target.config();
    }

    @Override
    public List<String> validate(PrepareSession session) {
        var errors = super.validate(session);
        if (!errors.isEmpty()) return errors;
        var c = cfg(session.getTarget());
        try {
            int seats = Math.min(64, c.formalCapacity(1).maxPlayers());
            if (seats < 1 || c.getCopies() < 1)
                throw new IllegalArgumentException("formal-max-players-per-arena");
            var ids =
                    java.util.stream.IntStream.range(0, seats)
                            .mapToObj(i -> new java.util.UUID(0, i))
                            .toList();
            var boxes = c.getCopyBoxes();
            for (int i = 0; i < c.getCopies(); i++) {
                var box = boxes.get(i);
                var points = c.spawnAnchors(i).stream().map(LocationConfig::readLocation).toList();
                for (var point : points)
                    for (int x = (point.getBlockX() - 9) >> 4;
                            x <= (point.getBlockX() + 9) >> 4;
                            x++)
                        for (int z = (point.getBlockZ() - 9) >> 4;
                                z <= (point.getBlockZ() + 9) >> 4;
                                z++) point.getWorld().getChunkAt(x, z);
                SpawnScatterUtil.allocate(
                        points,
                        ids,
                        0,
                        SpawnScatterUtil.Mode.DISTINCT_FLOOR,
                        at ->
                                box.contains(at.toVector())
                                        && (c.getEliminationY() == null
                                                || at.getY() >= c.getEliminationY()));
            }
        } catch (RuntimeException failure) {
            errors.add("replication.spawn");
        }
        return errors;
    }

    @Override
    public List<String> validateForDisplay(PrepareSession session) {
        return super.validate(session);
    }
}
