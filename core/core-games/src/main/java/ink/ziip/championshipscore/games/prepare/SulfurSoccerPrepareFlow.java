package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.prepare.step.ListStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.games.prepare.step.WeSelectionStep;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

public final class SulfurSoccerPrepareFlow extends SnapshotMapPrepareFlow {
    public SulfurSoccerPrepareFlow() {
        super(World.Environment.NORMAL);
    }

    private static SulfurSoccerConfig cfg(SetupTarget target) {
        return (SulfurSoccerConfig) target.config();
    }

    @Override
    public @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target) {
        List<PrepareStep> steps = new ArrayList<>();
        steps.add(
                selection(
                        "field",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-1"),
                        Material.BEDROCK,
                        SulfurSoccerConfig::getAreaPos1,
                        SulfurSoccerConfig::getAreaPos2,
                        (c, v) -> {
                            c.setAreaPos1(v[0]);
                            c.setAreaPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "right-half",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-2"),
                        Material.RED_WOOL,
                        SulfurSoccerConfig::getRightAreaPos1,
                        SulfurSoccerConfig::getRightAreaPos2,
                        (c, v) -> {
                            c.setRightAreaPos1(v[0]);
                            c.setRightAreaPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "left-half",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-3"),
                        Material.BLUE_WOOL,
                        SulfurSoccerConfig::getLeftAreaPos1,
                        SulfurSoccerConfig::getLeftAreaPos2,
                        (c, v) -> {
                            c.setLeftAreaPos1(v[0]);
                            c.setLeftAreaPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "right-goal",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-4"),
                        Material.RED_STAINED_GLASS,
                        SulfurSoccerConfig::getRightGoalPos1,
                        SulfurSoccerConfig::getRightGoalPos2,
                        (c, v) -> {
                            c.setRightGoalPos1(v[0]);
                            c.setRightGoalPos2(v[1]);
                        }));
        steps.add(
                selection(
                        "left-goal",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-5"),
                        Material.BLUE_STAINED_GLASS,
                        SulfurSoccerConfig::getLeftGoalPos1,
                        SulfurSoccerConfig::getLeftGoalPos2,
                        (c, v) -> {
                            c.setLeftGoalPos1(v[0]);
                            c.setLeftGoalPos2(v[1]);
                        }));
        steps.add(
                point(
                        "ball",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-6"),
                        Material.SLIME_BALL,
                        SulfurSoccerConfig::getBallSpawnPoint,
                        SulfurSoccerConfig::setBallSpawnPoint));
        steps.add(
                point(
                        "spectator",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-7"),
                        Material.ENDER_EYE,
                        SulfurSoccerConfig::getSpectatorSpawnPoint,
                        SulfurSoccerConfig::setSpectatorSpawnPoint));
        steps.add(
                spawns(
                        "right-spawns",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-8"),
                        Material.RED_CONCRETE,
                        SulfurSoccerConfig::getRightSpawnPoints,
                        SulfurSoccerConfig::setRightSpawnPoints));
        steps.add(
                spawns(
                        "left-spawns",
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.build-steps-9"),
                        Material.BLUE_CONCRETE,
                        SulfurSoccerConfig::getLeftSpawnPoints,
                        SulfurSoccerConfig::setLeftSpawnPoints));
        steps.add(
                colorBlocks(
                        "right-team-color-blocks",
                        "sulfur-soccer-prepare-flow.right-blocks",
                        Material.RED_CONCRETE,
                        SulfurSoccerConfig::getRightTeamColorBlocks,
                        SulfurSoccerConfig::setRightTeamColorBlocks));
        steps.add(
                colorBlocks(
                        "left-team-color-blocks",
                        "sulfur-soccer-prepare-flow.left-blocks",
                        Material.BLUE_CONCRETE,
                        SulfurSoccerConfig::getLeftTeamColorBlocks,
                        SulfurSoccerConfig::setLeftTeamColorBlocks));
        return steps;
    }

    private static ListStep colorBlocks(
            String key,
            String label,
            Material icon,
            Function<SulfurSoccerConfig, List<Vector>> getter,
            BiConsumer<SulfurSoccerConfig, List<Vector>> setter) {
        return new ListStep(
                key,
                LegacyText.component(MessageConfig.codeText(label)),
                Component.text(MessageConfig.codeText("sulfur-soccer-prepare-flow.color-blocks")),
                icon,
                t ->
                        getter.apply(cfg(t)).stream()
                                .map(
                                        v ->
                                                new ConfiguredLocation(
                                                        null, v.getX(), v.getY(), v.getZ(), 0, 0))
                                .toList(),
                (t, list) ->
                        setter.accept(
                                cfg(t), list.stream().map(ConfiguredLocation::toVector).toList()),
                t -> false,
                (t, value) -> {
                    var blocks = new ArrayList<>(getter.apply(cfg(t)));
                    blocks.add(value.toVector());
                    setter.accept(cfg(t), blocks);
                },
                t -> setter.accept(cfg(t), List.of()),
                t -> getter.apply(cfg(t)).size()) {
            @Override
            public Location point(PrepareSession session, int index) {
                var block = super.point(session, index);
                return block == null ? null : block.add(0.5, 1, 0.5);
            }

            @Override
            protected ConfiguredLocation capturePoint(PrepareSession session, Player player) {
                var feet = player.getLocation();
                return new ConfiguredLocation(
                        null, feet.getBlockX(), feet.getBlockY() - 1, feet.getBlockZ(), 0, 0);
            }
        };
    }

    private static WeSelectionStep selection(
            String key,
            String name,
            Material icon,
            Function<SulfurSoccerConfig, Vector> first,
            Function<SulfurSoccerConfig, Vector> second,
            BiConsumer<SulfurSoccerConfig, Vector[]> setter) {
        return new WeSelectionStep(
                key,
                LegacyText.component(name),
                Component.text(MessageConfig.codeText("sulfur-soccer-prepare-flow.selection-1")),
                icon,
                t -> first.apply(cfg(t)) != null && second.apply(cfg(t)) != null,
                (t, v) -> setter.accept(cfg(t), v),
                CoreMessages.formatAdminSuccess(
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.selection-2", name)));
    }

    private static StandAndRunStep point(
            String key,
            String name,
            Material icon,
            Function<SulfurSoccerConfig, Location> getter,
            BiConsumer<SulfurSoccerConfig, Location> setter) {
        return new StandAndRunStep(
                key,
                LegacyText.component(name),
                Component.text(MessageConfig.codeText("sulfur-soccer-prepare-flow.point-1")),
                icon,
                t -> getter.apply(cfg(t)) != null,
                (t, l) -> setter.accept(cfg(t), l),
                CoreMessages.formatAdminSuccess(
                        MessageConfig.codeText("sulfur-soccer-prepare-flow.selection-2", name)));
    }

    private static ListStep spawns(
            String key,
            String name,
            Material icon,
            Function<SulfurSoccerConfig, List<ConfiguredLocation>> getter,
            BiConsumer<SulfurSoccerConfig, List<ConfiguredLocation>> setter) {
        return new ListStep(
                key,
                LegacyText.component(name),
                Component.text(MessageConfig.codeText("sulfur-soccer-prepare-flow.spawns-1")),
                icon,
                t -> getter.apply(cfg(t)),
                (t, list) -> setter.accept(cfg(t), list),
                t -> getter.apply(cfg(t)) == null || getter.apply(cfg(t)).size() != 4,
                (t, value) -> {
                    List<ConfiguredLocation> list =
                            new ArrayList<>(
                                    getter.apply(cfg(t)) == null
                                            ? List.of()
                                            : getter.apply(cfg(t)));
                    list.add(value);
                    setter.accept(cfg(t), list);
                },
                t -> setter.accept(cfg(t), new ArrayList<>()),
                t -> getter.apply(cfg(t)) == null ? 0 : getter.apply(cfg(t)).size());
    }

    @Override
    public @NotNull List<String> validate(@NotNull PrepareSession session) {
        List<String> errors = new ArrayList<>(super.validate(session));
        try {
            cfg(session.getTarget()).validate();
        } catch (IllegalArgumentException failure) {
            errors.add(failure.getMessage());
        }
        return errors;
    }
}
