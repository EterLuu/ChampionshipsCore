package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.prepare.step.ListStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.games.prepare.step.WeSelectionStep;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Guided setup for one directly edited sky island map. */
public final class SkyIslandPrepareFlow extends SnapshotMapPrepareFlow {
    public SkyIslandPrepareFlow() {
        super(World.Environment.NORMAL);
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        List<PrepareStep> steps = new ArrayList<>();
        steps.add(
                new WeSelectionStep(
                        "area_pos",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.SkyWars.items.map-borders.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.SkyWars.items.map-borders.lore",
                                        0)),
                        Material.BEDROCK,
                        t -> cfg(t).getAreaPos1() != null && cfg(t).getAreaPos2() != null,
                        (t, v) -> {
                            cfg(t).setAreaPos1(v[0]);
                            cfg(t).setAreaPos2(v[1]);
                        },
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_SW_MAP_BOUNDARIES_SET)));
        steps.add(
                new StandAndRunStep(
                        "boundary_center",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.SkyWars.items.border-center.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.SkyWars.items.border-center.lore",
                                        0)),
                        Material.COMPASS,
                        t -> cfg(t).getBoundaryCenterPoint() != null,
                        (t, l) -> cfg(t).setBoundaryCenterPoint(l),
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_SW_BORDER_CENTER_SET)));
        steps.add(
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
                                MapEditorMessages.MAP_EDITOR_STEP_SPECTATOR_SPAWN_POINT_SET)));
        steps.add(
                new ListStep(
                        "team_spawn_points",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.SkyWars.items.team-spawn.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.SkyWars.items.team-spawn.lore",
                                        0)),
                        Material.LIME_WOOL,
                        t -> list(t),
                        (t, values) -> cfg(t).setTeamSpawnPoints(values),
                        t -> list(t).isEmpty(),
                        (t, s) -> {
                            List<ConfiguredLocation> l = list(t);
                            l.add(s);
                            cfg(t).setTeamSpawnPoints(l);
                        },
                        t -> cfg(t).setTeamSpawnPoints(new ArrayList<>()),
                        t -> list(t).size()));
        return steps;
    }

    @Override
    public List<String> validate(PrepareSession session) {
        var errors = super.validate(session);
        var c = cfg(session.getTarget());
        try {
            ink.ziip.championshipscore.games.skyisland.model.SkyIslandSettings.from(c);
            for (var point : list(session.getTarget())) {
                var at = c.runtimePoint(point);
                if (at == null || at.getWorld() == null)
                    throw new IllegalArgumentException("team-spawn-points");
                ink.ziip.championshipscore.games.skyisland.runtime.IslandSeats.seats(
                        at, c.isGlassCage());
            }
        } catch (IllegalArgumentException e) {
            errors.add(e.getMessage());
        }
        return errors;
    }

    private static SkyIslandConfig cfg(SetupTarget target) {
        return (SkyIslandConfig) target.config();
    }

    private static List<ConfiguredLocation> list(SetupTarget target) {
        List<ConfiguredLocation> list = cfg(target).templateTeamSpawnPoints();
        return list == null ? new ArrayList<>() : new ArrayList<>(list);
    }

    @Override
    public List<String> validateForDisplay(PrepareSession session) {
        return super.validate(session);
    }
}
