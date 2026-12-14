package ink.ziip.championshipscore.api.game.area.prepare.buildmart;

import ink.ziip.championshipscore.api.game.area.prepare.PrepareFlowDefinition;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSession;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareStep;
import ink.ziip.championshipscore.api.game.area.prepare.step.ConfirmWorldStep;
import ink.ziip.championshipscore.api.game.area.prepare.step.SelectedBlockStep;
import ink.ziip.championshipscore.api.game.area.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.api.game.area.prepare.step.WeSelectionStep;
import ink.ziip.championshipscore.api.game.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.api.game.setup.SetupTarget;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.GuiConfig;
import ink.ziip.championshipscore.configuration.config.message.MapEditorMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Build Mart flow: a hand-built resource hub plus a replicated, editable base template. */
public class BuildMartPrepareFlow extends PrepareFlowDefinition {
    @Override
    public void onSessionExit(
            @NotNull ink.ziip.championshipscore.api.game.area.prepare.PrepareSession session) {
        if (session.getBlueprintWorkshop() != null) session.getBlueprintWorkshop().close();
    }

    @Override
    public @NotNull String worldName(@NotNull SetupTarget target) {
        return target.worldName();
    }

    @Override
    public @NotNull Location copyZeroLocation(@NotNull SetupTarget target) {
        World world = Bukkit.getWorld(target.worldName());
        Location spectator = cfg(target).getSpectatorSpawnPoint();
        if (spectator != null) {
            spectator = spectator.clone();
            if (spectator.getWorld() == null) spectator.setWorld(world);
            if (spectator.getWorld() != null) return spectator;
        }
        return world == null
                ? CCConfig.LOBBY_LOCATION
                : cfg(target).getBaseGrid().origin(0).toLocation(world);
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        File dir =
                new File(
                        new File(
                                new File(target.plugin().getDataFolder(), "buildmart"),
                                "schematics"),
                        target.name());
        File base = new File(dir, "base.schem");
        List<PrepareStep> steps = new ArrayList<>();
        steps.add(
                new ConfirmWorldStep(
                        player -> isInCorrectWorld(player, target), target.worldName()));

        steps.add(
                selection(
                        "hub",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.build-mart.items.hub.title"),
                        Material.CHEST,
                        t -> cfg(t).getHubPos1() != null && cfg(t).getHubPos2() != null,
                        (t, v) -> {
                            cfg(t).setHubPos1(v[0]);
                            cfg(t).setHubPos2(v[1]);
                        }));
        steps.add(new BuildMartBaseSchematicStep(base));
        steps.add(new BuildMartStampStep(base));

        steps.add(new BuildMartJumpPadListStep());
        steps.add(new BuildMartMaterialZoneStep());
        steps.add(new BuildMartBlueprintStep());
        steps.add(
                point(
                        "spectator_spawn",
                        GuiConfig.text("map-editor.menus.step-list.items.spectator-spawn.title"),
                        Material.ENDER_EYE,
                        t -> cfg(t).getSpectatorSpawnPoint() != null,
                        (t, l) -> cfg(t).setSpectatorSpawnPoint(l)));
        steps.add(
                new StandAndRunStep(
                        "hub_portal",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.build-mart.items.hub-portal.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.build-mart.items.hub-portal.lore",
                                        0)),
                        Material.OBSIDIAN,
                        t -> cfg(t).getHubPortalPoint() != null,
                        (t, l) -> cfg(t).setHubPortalPoint(l),
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_BUILD_PORTAL_SET)));
        steps.add(
                new BuildMartFloorSelectionStep(
                        "golden_display",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.build-mart.items.golden-display.title")),
                        Material.GOLD_BLOCK,
                        t -> cfg(t).getGoldenDisplayPoint() != null,
                        (t, l) -> cfg(t).setGoldenDisplayPoint(l)));

        String[] points = {
            "portal",
            "normal-plot-1",
            "normal-plot-2",
            "normal-plot-3",
            "normal-ref-1",
            "normal-ref-2",
            "normal-ref-3",
            "golden-plot"
        };
        for (String key : points) steps.add(basePoint(key, false));
        String[] submits = {
            "normal-submit-1", "normal-submit-2", "normal-submit-3", "golden-submit"
        };
        for (String key : submits) steps.add(basePoint(key, true));
        return steps;
    }

    private static PrepareStep selection(
            String key,
            String name,
            Material icon,
            java.util.function.Predicate<SetupTarget> predicate,
            java.util.function.BiConsumer<SetupTarget, org.bukkit.util.Vector[]> setter) {
        return new WeSelectionStep(
                key,
                LegacyText.component(name),
                LegacyText.component(
                        GuiConfig.line(
                                "map-editor.menus.step-list.games.build-mart.items.hub.lore", 0)),
                icon,
                predicate,
                setter,
                CoreMessages.formatAdminSuccess(
                        MapEditorMessages.MAP_EDITOR_STEP_SET.replace("%name%", name)));
    }

    private static PrepareStep point(
            String key,
            String name,
            Material icon,
            java.util.function.Predicate<SetupTarget> predicate,
            java.util.function.BiConsumer<SetupTarget, Location> setter) {
        return new StandAndRunStep(
                key,
                LegacyText.component(name),
                LegacyText.component(
                        GuiConfig.line("map-editor.menus.step-list.items.stand-run.lore", 0)),
                icon,
                predicate,
                setter,
                CoreMessages.formatAdminSuccess(
                        MapEditorMessages.MAP_EDITOR_STEP_SET.replace("%name%", name)));
    }

    private static PrepareStep basePoint(String key, boolean selectedBlock) {
        String display =
                GuiConfig.text(
                        "map-editor.menus.step-list.games.build-mart.items.base-floor.title",
                        Map.of("key", key));
        if (selectedBlock) {
            return new SelectedBlockStep(
                    "base_" + key,
                    LegacyText.component(display),
                    LegacyText.component(
                            GuiConfig.line(
                                    "map-editor.menus.step-list.games.build-mart.items.base-submit.lore",
                                    0)),
                    Material.STONE_BUTTON,
                    t -> cfg(t).hasBaseLocation(key),
                    (t, l) -> cfg(t).setBaseLocation(key, l));
        }
        if (!key.equals("portal")) {
            return new BuildMartFloorSelectionStep(
                    "base_" + key,
                    LegacyText.component(display),
                    Material.BRICKS,
                    t -> cfg(t).hasBaseLocation(key),
                    (t, l) -> cfg(t).setBaseLocation(key, l));
        }
        Component description =
                LegacyText.component(
                        GuiConfig.line(
                                "map-editor.menus.step-list.games.build-mart.items.base-portal.lore",
                                0));
        return new StandAndRunStep(
                "base_" + key,
                LegacyText.component(display),
                description,
                Material.BRICKS,
                t -> cfg(t).hasBaseLocation(key),
                (t, l) -> cfg(t).setBaseLocation(key, l),
                CoreMessages.formatAdminSuccess(
                        MapEditorMessages.MAP_EDITOR_STEP_SET.replace("%name%", display)));
    }

    private static BuildMartConfig cfg(SetupTarget target) {
        return (BuildMartConfig) target.config();
    }

    @Override
    public boolean blocksFluid(PrepareSession session, Location from, Location to) {
        var workshop = session.getBlueprintWorkshop();
        if (workshop == null) return false;
        boolean inside = workshop.contains(from);
        return inside != workshop.contains(to) || inside && workshop.isBusy();
    }

    @Override
    public boolean interceptAction(
            PrepareSessionManager manager, Player player, PrepareSession session, String action) {
        var workshop = session.getBlueprintWorkshop();
        if (workshop == null) return false;
        workshop.handleAction(player, action);
        return true;
    }
}
