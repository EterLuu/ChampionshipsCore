package ink.ziip.championshipscore.api.game.area.prepare;

import ink.ziip.championshipscore.api.game.area.prepare.step.ConfirmWorldStep;
import ink.ziip.championshipscore.api.game.area.prepare.step.ListStep;
import ink.ziip.championshipscore.api.game.area.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.api.game.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.api.game.setup.SetupTarget;
import ink.ziip.championshipscore.configuration.config.message.MapEditorMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.bukkit.World;

import java.util.*;
import java.util.function.*;

public final class ConquestPrepareFlow extends SnapshotMapPrepareFlow {
    public ConquestPrepareFlow() {
        super(World.Environment.NORMAL);
    }

    @Override
    public List<PrepareStep> buildSteps(SetupTarget target) {
        ConquestConfig map = (ConquestConfig) target.config();
        return List.of(
                new ConfirmWorldStep(p -> isInCorrectWorld(p, target), target.worldName()),
                new StandAndRunStep(
                        "spectator_spawn",
                        Component.text(MessageConfig.codeText("conquest.editor-spectator")),
                        Component.empty(),
                        Material.ENDER_EYE,
                        t -> map.getSpectatorSpawnPoint() != null,
                        (t, l) -> map.setSpectatorSpawnPoint(l),
                        MapEditorMessages.MAP_EDITOR_STEP_SPECTATOR_SPAWN_POINT_SET),
                points(
                        "spawn-points",
                        MessageConfig.codeText("conquest.editor-starts"),
                        16,
                        Material.BLUE_ICE,
                        map::getSpawnPoints,
                        map::setSpawnPoints),
                points(
                        "objectives",
                        MessageConfig.codeText("conquest.editor-sites"),
                        13,
                        Material.LODESTONE,
                        map::getObjectives,
                        map::setObjectives),
                points(
                        "supply-points",
                        MessageConfig.codeText("conquest.editor-supplies"),
                        map.getSupplyPoints() != null && !map.getSupplyPoints().isEmpty()
                                ? map.getSupplyPoints().size()
                                : 32,
                        Material.GOLD_BLOCK,
                        map::getSupplyPoints,
                        map::setSupplyPoints));
    }

    private ListStep points(
            String key,
            String name,
            int count,
            Material icon,
            Supplier<List<String>> get,
            Consumer<List<String>> set) {
        return new ListStep(
                key,
                Component.text(name),
                Component.text(MessageConfig.codeText("conquest.editor-count", count)),
                icon,
                t -> get.get(),
                (t, v) -> set.accept(v),
                t -> get.get().size() != count,
                (t, s) -> {
                    var points = new ArrayList<>(get.get());
                    points.add(s);
                    set.accept(points);
                },
                t -> set.accept(List.of()),
                t -> get.get().size());
    }
}
