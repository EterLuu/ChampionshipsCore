package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.prepare.step.FourArenaSchematicStep;
import ink.ziip.championshipscore.games.prepare.step.FourArenaStampStep;
import ink.ziip.championshipscore.games.prepare.step.ListStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Guided setup for one Laser Showdown region in the shared permanent world. */
public final class LaserShowdownPrepareFlow extends PrepareFlowDefinition {

    @Override
    public @NotNull String worldName(@NotNull SetupTarget target) {
        return target.worldName();
    }

    @Override
    public @NotNull Location copyZeroLocation(@NotNull SetupTarget target) {
        Location spectator = cfg(target).getSpectatorSpawnPoint();
        if (spectator != null) return spectator;
        World world = Bukkit.getWorld(target.worldName());
        return world == null ? CCConfig.lobbyLocation() : world.getSpawnLocation();
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        List<PrepareStep> steps = new ArrayList<>();
        steps.add(new FourArenaSchematicStep(target));
        steps.add(new FourArenaStampStep());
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
        for (int i = 1; i <= 4; i++) {
            String lane = "area" + i;
            steps.add(
                    new ListStep(
                            i == 1 ? "spawns" : "spawns_" + lane,
                            LegacyText.component(
                                    GuiConfig.text("map-editor.menus.step-list.labels.arena-spawns")
                                            + " · "
                                            + lane),
                            LegacyText.component(
                                    GuiConfig.text(
                                            "map-editor.menus.step-list.labels.arena-spawns-hint")),
                            Material.PLAYER_HEAD,
                            t -> laneValues(t, lane),
                            (t, values) -> LocationConfig.writeList(section(t), lane, values),
                            t -> laneValues(t, lane).isEmpty(),
                            (t, value) -> {
                                List<ConfiguredLocation> values = laneValues(t, lane);
                                values.add(value);
                                LocationConfig.writeList(section(t), lane, values);
                            },
                            t -> section(t).set(lane, new ArrayList<>()),
                            t -> laneValues(t, lane).size()));
        }
        return steps;
    }

    @Override
    public @NotNull List<String> validate(@NotNull PrepareSession session) {
        List<String> errors = new ArrayList<>(super.validate(session));
        try {
            cfg(session.getTarget()).validate();
        } catch (RuntimeException failure) {
            errors.add(failure.getMessage());
        }
        return errors;
    }

    private static LaserShowdownConfig cfg(SetupTarget target) {
        return (LaserShowdownConfig) target.config();
    }

    private static ConfigurationSection section(SetupTarget target) {
        return cfg(target).ensurePlayerSpawnPoints();
    }

    private static List<ConfiguredLocation> laneValues(SetupTarget target, String lane) {
        return LocationConfig.readList(section(target).get(lane));
    }
}
