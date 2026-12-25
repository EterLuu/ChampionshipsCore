package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.prepare.step.ListStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.games.prepare.step.WeSelectionStep;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Guided setup for one directly edited Dodgebolt final arena. */
public final class DodgeboltPrepareFlow extends SnapshotMapPrepareFlow {
    public DodgeboltPrepareFlow() {
        super(World.Environment.NORMAL);
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        List<PrepareStep> steps = new ArrayList<>();
        steps.add(
                selection(
                        "area",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.area.title"),
                        Material.BEDROCK,
                        t -> cfg(t).getAreaPos1() != null && cfg(t).getAreaPos2() != null,
                        (t, v) -> {
                            cfg(t).setAreaPos1(v[0]);
                            cfg(t).setAreaPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "spectator_area",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.spectator-area.title"),
                        Material.SPYGLASS,
                        t ->
                                cfg(t).getSpectatorAreaPos1() != null
                                        && cfg(t).getSpectatorAreaPos2() != null,
                        (t, v) -> {
                            cfg(t).setSpectatorAreaPos1(v[0]);
                            cfg(t).setSpectatorAreaPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "platform",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.platform.title"),
                        Material.SMOOTH_STONE,
                        t -> cfg(t).getPlatformPos1() != null && cfg(t).getPlatformPos2() != null,
                        (t, v) -> {
                            cfg(t).setPlatformPos1(v[0]);
                            cfg(t).setPlatformPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "right_area",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.right-area.title"),
                        Material.RED_STAINED_GLASS,
                        t -> cfg(t).getRightAreaPos1() != null && cfg(t).getRightAreaPos2() != null,
                        (t, v) -> {
                            cfg(t).setRightAreaPos1(v[0]);
                            cfg(t).setRightAreaPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "left_area",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.left-area.title"),
                        Material.BLUE_STAINED_GLASS,
                        t -> cfg(t).getLeftAreaPos1() != null && cfg(t).getLeftAreaPos2() != null,
                        (t, v) -> {
                            cfg(t).setLeftAreaPos1(v[0]);
                            cfg(t).setLeftAreaPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "right_shoot",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.right-shoot.title"),
                        Material.RED_CONCRETE,
                        t ->
                                cfg(t).getRightShootPos1() != null
                                        && cfg(t).getRightShootPos2() != null,
                        (t, v) -> {
                            cfg(t).setRightShootPos1(v[0]);
                            cfg(t).setRightShootPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "left_shoot",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.left-shoot.title"),
                        Material.BLUE_CONCRETE,
                        t -> cfg(t).getLeftShootPos1() != null && cfg(t).getLeftShootPos2() != null,
                        (t, v) -> {
                            cfg(t).setLeftShootPos1(v[0]);
                            cfg(t).setLeftShootPos2(v[1]);
                        }));
        steps.add(
                location(
                        "spectator_spawn",
                        GuiConfig.text("map-editor.menus.step-list.items.spectator-spawn.title"),
                        Material.ENDER_EYE,
                        t -> cfg(t).getSpectatorSpawnPoint() != null,
                        (t, l) -> cfg(t).setSpectatorSpawnPoint(l)));
        steps.add(
                list(
                        "right_spawns",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.right-spawn.title"),
                        Material.RED_WOOL,
                        t -> cfg(t).getRightSpawnPoints(),
                        (t, l) -> cfg(t).setRightSpawnPoints(l)));
        steps.add(
                list(
                        "left_spawns",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.left-spawn.title"),
                        Material.BLUE_WOOL,
                        t -> cfg(t).getLeftSpawnPoints(),
                        (t, l) -> cfg(t).setLeftSpawnPoints(l)));
        steps.add(
                location(
                        "right_arrow",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.right-arrow.title"),
                        Material.ARROW,
                        t -> hasPoint(cfg(t).getRightArrowSpawnPoint()),
                        (t, l) -> cfg(t).setRightArrowSpawnPoint(cfg(t).capturePoint(l))));
        steps.add(
                location(
                        "left_arrow",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.Dodgebolt.items.left-arrow.title"),
                        Material.SPECTRAL_ARROW,
                        t -> hasPoint(cfg(t).getLeftArrowSpawnPoint()),
                        (t, l) -> cfg(t).setLeftArrowSpawnPoint(cfg(t).capturePoint(l))));
        return steps;
    }

    @Override
    public @NotNull List<String> validate(@NotNull PrepareSession session) {
        List<String> errors = new ArrayList<>(super.validate(session));
        DodgeboltConfig config = cfg(session.getTarget());
        requireCount(
                errors,
                GuiConfig.text(
                        "map-editor.menus.step-list.games.Dodgebolt.items.right-spawn.title"),
                config.uniqueSpawns(true),
                4);
        requireCount(
                errors,
                GuiConfig.text("map-editor.menus.step-list.games.Dodgebolt.items.left-spawn.title"),
                config.uniqueSpawns(false),
                4);
        requirePoint(
                errors,
                GuiConfig.text(
                        "map-editor.menus.step-list.games.Dodgebolt.items.right-arrow.title"),
                config.getRightArrowSpawnPoint(),
                config,
                config.getRightAreaPos1(),
                config.getRightAreaPos2());
        requirePoint(
                errors,
                GuiConfig.text("map-editor.menus.step-list.games.Dodgebolt.items.left-arrow.title"),
                config.getLeftArrowSpawnPoint(),
                config,
                config.getLeftAreaPos1(),
                config.getLeftAreaPos2());
        if (!isInSpectatorArea(config, config.getSpectatorSpawnPoint()))
            errors.add(MapEditorMessages.MAP_EDITOR_DODGEBOLT_SPECTATOR_INSIDE);
        if (isInArea(config, config.getSpectatorSpawnPoint()))
            errors.add(MapEditorMessages.MAP_EDITOR_DODGEBOLT_SPECTATOR_OUTSIDE);
        return errors;
    }

    private static Component description(String step) {
        String id =
                switch (step) {
                    case "left_spawns" -> "left-spawn";
                    case "right_spawns" -> "right-spawn";
                    default -> step.replace('_', '-');
                };
        String root =
                step.equals("spectator_spawn")
                        ? "map-editor.menus.step-list.items."
                        : "map-editor.menus.step-list.games.Dodgebolt.items.";
        return LegacyText.component(GuiConfig.line(root + id + ".lore", 0));
    }

    private static WeSelectionStep selection(
            String key,
            String name,
            Material icon,
            java.util.function.Predicate<SetupTarget> set,
            java.util.function.BiConsumer<SetupTarget, Vector[]> setter) {
        return new WeSelectionStep(
                key,
                LegacyText.component(name),
                description(key),
                icon,
                set,
                setter,
                CoreMessages.formatAdminSuccess(
                        MapEditorMessages.MAP_EDITOR_DODGEBOLT_STEP_SET.replace("%name%", name)));
    }

    private static StandAndRunStep location(
            String key,
            String name,
            Material icon,
            java.util.function.Predicate<SetupTarget> set,
            java.util.function.BiConsumer<SetupTarget, Location> setter) {
        return new StandAndRunStep(
                key,
                LegacyText.component(name),
                description(key),
                icon,
                set,
                setter,
                CoreMessages.formatAdminSuccess(
                        MapEditorMessages.MAP_EDITOR_DODGEBOLT_STEP_SET.replace("%name%", name)));
    }

    private static ListStep list(
            String key,
            String name,
            Material icon,
            java.util.function.Function<SetupTarget, List<ConfiguredLocation>> getter,
            java.util.function.BiConsumer<SetupTarget, List<ConfiguredLocation>> setter) {
        return new ListStep(
                key,
                LegacyText.component(name),
                description(key),
                icon,
                t -> values(getter.apply(t)),
                setter,
                t -> values(getter.apply(t)).isEmpty(),
                (t, value) -> {
                    List<ConfiguredLocation> list = values(getter.apply(t));
                    list.add(value);
                    setter.accept(t, list);
                },
                t -> setter.accept(t, new ArrayList<>()),
                t -> values(getter.apply(t)).size());
    }

    private static void requireCount(
            List<String> errors, String name, List<ConfiguredLocation> values, int minimum) {
        int count = values == null ? 0 : values.size();
        if (count < minimum)
            errors.add(
                    MapEditorMessages.MAP_EDITOR_DODGEBOLT_COUNT_REQUIRED
                            .replace("%name%", name)
                            .replace("%minimum%", String.valueOf(minimum))
                            .replace("%count%", String.valueOf(count)));
    }

    private static void requirePoint(
            List<String> errors,
            String name,
            ConfiguredLocation value,
            DodgeboltConfig config,
            Vector a,
            Vector b) {
        if (!hasPoint(value)
                || !insideCourt(value, config.getAreaPos1(), config.getAreaPos2())
                || !insideCourt(value, a, b))
            errors.add(MapEditorMessages.MAP_EDITOR_DODGEBOLT_POINT_UNSET.replace("%name%", name));
    }

    private static boolean insideCourt(ConfiguredLocation value, Vector a, Vector b) {
        return a != null
                && b != null
                && org.bukkit.util.BoundingBox.of(
                                Vector.getMinimum(a, b),
                                Vector.getMaximum(a, b).add(new Vector(1, 1, 1)))
                        .contains(value.toVector());
    }

    private static boolean isInSpectatorArea(DodgeboltConfig config, Location location) {
        return isInBox(location, config.getSpectatorAreaPos1(), config.getSpectatorAreaPos2());
    }

    private static boolean isInArea(DodgeboltConfig config, Location location) {
        return isInBox(location, config.getAreaPos1(), config.getAreaPos2());
    }

    private static boolean isInBox(Location location, Vector pos1, Vector pos2) {
        return location != null
                && pos1 != null
                && pos2 != null
                && location.toVector().isInAABB(pos1, pos2);
    }

    private static boolean hasPoint(ConfiguredLocation value) {
        return value != null;
    }

    private static List<ConfiguredLocation> values(List<ConfiguredLocation> values) {
        return values == null ? new ArrayList<>() : new ArrayList<>(values);
    }

    private static DodgeboltConfig cfg(SetupTarget target) {
        return (DodgeboltConfig) target.config();
    }
}
