package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.prepare.step.AceRaceLineStep;
import ink.ziip.championshipscore.games.prepare.step.AceRaceMapPreviewStep;
import ink.ziip.championshipscore.games.prepare.step.AceRaceProgressPointListStep;
import ink.ziip.championshipscore.games.prepare.step.AceRaceRespawnPointListStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.games.prepare.step.WeSelectionStep;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Guided setup for one course region in Ace Race's shared permanent world. */
public final class AceRacePrepareFlow extends PrepareFlowDefinition {
    @Override
    public @NotNull String worldName(@NotNull SetupTarget target) {
        return target.worldName();
    }

    @Override
    public @NotNull Location copyZeroLocation(@NotNull SetupTarget target) {
        AceRaceConfig config = cfg(target);
        if (config.getStartSpawnPoint() != null) return config.getStartSpawnPoint();
        World world = Bukkit.getWorld(target.worldName());
        return world == null ? CCConfig.lobbyLocation() : world.getSpawnLocation();
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        return List.of(
                new WeSelectionStep(
                        "area_pos",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.items.track-boundary.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.items.track-boundary.lore", 0)),
                        Material.BEDROCK,
                        t -> cfg(t).getAreaPos1() != null && cfg(t).getAreaPos2() != null,
                        (t, value) -> {
                            cfg(t).setAreaPos1(value[0]);
                            cfg(t).setAreaPos2(value[1]);
                        },
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_STEP_TRACK_BOUNDARY_SET)),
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
                        (t, value) -> cfg(t).setSpectatorSpawnPoint(value),
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_STEP_SPECTATOR_SPAWN_POINT_SET)),
                new AceRaceLineStep(true),
                new StandAndRunStep(
                        "start_spawn",
                        LegacyText.component(
                                GuiConfig.text("map-editor.menus.step-list.labels.start-spawn")),
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.labels.start-spawn-hint")),
                        Material.LEATHER_BOOTS,
                        t -> cfg(t).getStartSpawnPoint() != null,
                        (t, l) -> cfg(t).setStartSpawnPoint(l),
                        GuiConfig.text("map-editor.menus.step-list.labels.start-spawn-set")),
                new AceRaceLineStep(false),
                new AceRaceProgressPointListStep(),
                new AceRaceRespawnPointListStep(),
                new AceRaceMapPreviewStep());
    }

    @Override
    public void onSessionExit(@NotNull PrepareSession session) {
        var manager = session.getPlugin().getGameManager().manager(GameModule.ACE_RACE);
        manager.getEditor().end(manager.getArea(session.getAreaName()), session);
    }

    private static AceRaceConfig cfg(SetupTarget target) {
        return (AceRaceConfig) target.config();
    }
}
