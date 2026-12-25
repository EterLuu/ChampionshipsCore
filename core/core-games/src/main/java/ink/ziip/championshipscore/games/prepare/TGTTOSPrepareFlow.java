package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.prepare.step.ListStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.games.prepare.step.WeSelectionStep;
import ink.ziip.championshipscore.games.prepare.tgttos.TGTTOSAreaTypeStep;
import ink.ziip.championshipscore.games.prepare.tgttos.TGTTOSSpawnAreaStep;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tgttos.geometry.StartCells;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Guided setup for a region in TGTTOS's shared permanent world. */
public final class TGTTOSPrepareFlow extends PrepareFlowDefinition {
    @Override
    public @NotNull String worldName(@NotNull SetupTarget target) {
        return target.worldName();
    }

    @Override
    public @NotNull Location copyZeroLocation(@NotNull SetupTarget target) {
        Location spawn = GameSpawnResolver.resolve(target.config());
        if (spawn != null) return spawn;
        World world = Bukkit.getWorld(target.worldName());
        return world == null ? CCConfig.lobbyLocation() : world.getSpawnLocation();
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        List<PrepareStep> steps = new ArrayList<>();
        steps.add(new TGTTOSAreaTypeStep());
        steps.add(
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
                        (t, v) -> {
                            cfg(t).setAreaPos1(v[0]);
                            cfg(t).setAreaPos2(v[1]);
                        },
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_STEP_TRACK_BOUNDARY_SET)));
        steps.add(
                location(
                        "spectator_spawn",
                        GuiConfig.text("map-editor.menus.step-list.items.spectator-spawn.title"),
                        Material.ENDER_EYE,
                        t -> cfg(t).getSpectatorSpawnPoint() != null,
                        (t, l) -> cfg(t).setSpectatorSpawnPoint(l),
                        MapEditorMessages.MAP_EDITOR_STEP_SPECTATOR_SPAWN_POINT_SET));
        steps.add(
                optionalList(
                        "monster_spawn_points",
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.TGTTOS.items.monster-spawn.title"),
                        GuiConfig.line(
                                "map-editor.menus.step-list.games.TGTTOS.items.monster-spawn.lore",
                                0),
                        Material.ZOMBIE_HEAD,
                        t -> cfg(t).templateMonsterSpawnPoints(),
                        (t, l) -> cfg(t).setMonsterSpawnPoints(l)));
        steps.add(
                new TGTTOSSpawnAreaStep(
                        "chicken_spawn_area",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.TGTTOS.items.chicken-spawn-area.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.TGTTOS.items.chicken-spawn-area.lore",
                                        0)),
                        Material.EGG,
                        TGTTOSSpawnAreaStep.SpawnType.CHICKEN));
        steps.add(
                new TGTTOSSpawnAreaStep(
                        "player_spawn_area",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.games.TGTTOS.items.player-spawn-area.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.games.TGTTOS.items.player-spawn-area.lore",
                                        0)),
                        Material.PLAYER_HEAD,
                        TGTTOSSpawnAreaStep.SpawnType.PLAYER));
        return steps;
    }

    @Override
    public List<String> validateForDisplay(PrepareSession session) {
        return super.validate(session);
    }

    @Override
    public List<String> validate(PrepareSession session) {
        var errors = super.validate(session);
        var config = cfg(session.getTarget());
        try {
            var cells =
                    StartCells.scan(
                            Bukkit.getWorld(session.getTarget().worldName()),
                            config.getPlayerSpawnAreaPos1(),
                            config.getPlayerSpawnAreaPos2());
            if (cells.safe().isEmpty() || cells.safe().size() != cells.total())
                errors.add(
                        MessageConfig.codeText(
                                "studio.games.TGTTOS.unsafe-start",
                                cells.safe().size(),
                                cells.total(),
                                cells.firstUnsafe() == null
                                        ? "player-spawn-area-pos1/2"
                                        : cells.firstUnsafe()));
        } catch (IllegalArgumentException invalid) {
            errors.add(invalid.getMessage());
        }
        return errors;
    }

    private static TGTTOSConfig cfg(SetupTarget target) {
        return (TGTTOSConfig) target.config();
    }

    private static PrepareStep location(
            String key,
            String name,
            Material icon,
            java.util.function.Predicate<SetupTarget> set,
            java.util.function.BiConsumer<SetupTarget, Location> setter,
            String done) {
        return new StandAndRunStep(
                key,
                LegacyText.component(name),
                LegacyText.component(
                        GuiConfig.line("map-editor.menus.step-list.items.stand-run.lore", 0)),
                icon,
                set,
                setter,
                CoreMessages.formatAdminSuccess(done));
    }

    private static PrepareStep optionalList(
            String key,
            String name,
            String desc,
            Material icon,
            java.util.function.Function<SetupTarget, List<ConfiguredLocation>> getter,
            java.util.function.BiConsumer<SetupTarget, List<ConfiguredLocation>> setter) {
        return new ListStep(
                key,
                LegacyText.component(name),
                LegacyText.component(desc),
                icon,
                t -> values(getter.apply(t)),
                setter,
                t -> values(getter.apply(t)).isEmpty(),
                (t, value) -> {
                    List<ConfiguredLocation> l = values(getter.apply(t));
                    l.add(value);
                    setter.accept(t, l);
                },
                t -> setter.accept(t, new ArrayList<>()),
                t -> values(getter.apply(t)).size()) {
            @Override
            public boolean isSet(PrepareSession session) {
                return session != null;
            }

            @Override
            public String stateText(PrepareSession session) {
                return GuiConfig.text(
                        "map-editor.menus.step-list.games.TGTTOS.items.monster-spawn.states.count.title",
                        java.util.Map.of("count", listCount(session)));
            }
        };
    }

    private static List<ConfiguredLocation> values(List<ConfiguredLocation> values) {
        return values == null ? new ArrayList<>() : new ArrayList<>(values);
    }
}
