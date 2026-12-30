package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;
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
                        ConquestRound.SITE_COUNT,
                        Material.LODESTONE,
                        map::getObjectives,
                        map::setObjectives),
                points(
                        "supply-points",
                        MessageConfig.codeText("studio.games.FrostbiteConquest.supplies"),
                        0,
                        Material.GOLD_BLOCK,
                        map::getSupplyPoints,
                        map::setSupplyPoints),
                points(
                        "item-points",
                        MessageConfig.codeText("studio.games.FrostbiteConquest.tactical-supplies"),
                        0,
                        Material.BEACON,
                        map::getTacticalSupplyPoints,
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
                count == 0
                        ? Component.empty()
                        : Component.text(
                                MessageConfig.codeText(
                                        "studio.games.FrostbiteConquest.count", count)),
                icon,
                t -> get.get(),
                (t, v) -> set.accept(v),
                t -> count == 0 ? get.get().isEmpty() : get.get().size() != count,
                (t, s) -> {
                    var points = new ArrayList<>(get.get());
                    points.add(s);
                    set.accept(points);
                },
                t -> set.accept(List.of()),
                t -> get.get().size());
    }
}
