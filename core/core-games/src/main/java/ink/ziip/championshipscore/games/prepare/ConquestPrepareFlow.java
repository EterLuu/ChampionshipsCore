package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.prepare.step.ListStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class ConquestPrepareFlow extends SnapshotMapPrepareFlow {
    public ConquestPrepareFlow() {
        super(World.Environment.NORMAL);
    }

    @Override
    public List<PrepareStep> buildSteps(SetupTarget target) {
        ConquestConfig map = (ConquestConfig) target.config();
        int expectedSites =
                map.getObjectives() != null
                                && map.getObjectives().size()
                                        == ConquestConfig.LEGACY_OBJECTIVE_COUNT
                        ? ConquestConfig.LEGACY_OBJECTIVE_COUNT
                        : ConquestConfig.OBJECTIVE_COUNT;
        return List.of(
                new StandAndRunStep(
                        "spectator_spawn",
                        Component.text(
                                MessageConfig.codeText("studio.games.FrostbiteConquest.spectator")),
                        Component.empty(),
                        Material.ENDER_EYE,
                        t -> map.getSpectatorSpawnPoint() != null,
                        (t, l) -> map.setSpectatorSpawnPoint(l),
                        MapEditorMessages.MAP_EDITOR_STEP_SPECTATOR_SPAWN_POINT_SET),
                points(
                        "spawn-points",
                        MessageConfig.codeText("studio.games.FrostbiteConquest.starts"),
                        ConquestConfig.SPAWN_COUNT,
                        Material.BLUE_ICE,
                        map::getSpawnPoints,
                        map::setSpawnPoints),
                points(
                        "objectives",
                        MessageConfig.codeText("studio.games.FrostbiteConquest.sites"),
                        expectedSites,
                        Material.LODESTONE,
                        map::getObjectives,
                        map::setObjectives),
                points(
                        "supply-points",
                        MessageConfig.codeText("studio.games.FrostbiteConquest.supplies"),
                        map.getSupplyPoints() != null && !map.getSupplyPoints().isEmpty()
                                ? map.getSupplyPoints().size()
                                : 24,
                        Material.GOLD_BLOCK,
                        map::getSupplyPoints,
                        map::setSupplyPoints),
                points(
                        "item-points",
                        MessageConfig.codeText("studio.games.FrostbiteConquest.tactical-supplies"),
                        map.getTacticalSupplyPoints() != null
                                        && !map.getTacticalSupplyPoints().isEmpty()
                                ? map.getTacticalSupplyPoints().size()
                                : 8,
                        Material.BEACON,
                        () ->
                                map.getTacticalSupplyPoints() == null
                                        ? List.of()
                                        : map.getTacticalSupplyPoints(),
                        map::setTacticalSupplyPoints));
    }

    private ListStep points(
            String key,
            String name,
            int count,
            Material icon,
            Supplier<List<ConfiguredLocation>> get,
            Consumer<List<ConfiguredLocation>> set) {
        return new ListStep(
                key,
                Component.text(name),
                Component.text(
                        MessageConfig.codeText("studio.games.FrostbiteConquest.count", count)),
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
