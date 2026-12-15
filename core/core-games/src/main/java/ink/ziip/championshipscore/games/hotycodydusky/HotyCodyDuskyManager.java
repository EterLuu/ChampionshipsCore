package ink.ziip.championshipscore.games.hotycodydusky;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.hotycodydusky.runtime.HotyCodyDuskySession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;
import java.util.stream.IntStream;

/** A map registers one round owner, independently of its physical copy count. */
public class HotyCodyDuskyManager
        extends ArenaSlotManager<HotyCodyDuskyConfig, ArenaSlot<HotyCodyDuskyConfig>> {
    public HotyCodyDuskyManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {

        loadTemplateDefinitions(
                GameTypeEnum.HotyCodyDusky,
                name -> {
                    var config = new HotyCodyDuskyConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.HotyCodyDusky);
                    if (!loadConfiguredWorld(GameTypeEnum.HotyCodyDusky, config)) return;
                    config.loadFileOptions();
                    areas.put(name, createSlot(config));
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String world) {
        if (areas.containsKey(name)) return false;
        var config = new HotyCodyDuskyConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.HotyCodyDusky, config, "")) return false;
        areas.put(name, createSlot(config));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String world) {
        if (areas.containsKey(name)) return false;
        var config = new HotyCodyDuskyConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.HotyCodyDusky);
        areas.put(name, createSlot(config));
        return true;
    }

    public static PartitionedGridVenue layout(HotyCodyDuskyConfig config) {
        var indices = IntStream.range(0, config.getCopies()).boxed().toList();
        var boxes = config.getCopyBoxes();
        return new PartitionedGridVenue(
                indices.stream()
                        .map(
                                i ->
                                        new SingleArenaVenue(
                                                List.of(),
                                                null,
                                                at ->
                                                        at.getWorld() != null
                                                                && at.getWorld()
                                                                        .getName()
                                                                        .equals(
                                                                                config
                                                                                        .runtimeWorldName())
                                                                && i < boxes.size()
                                                                && boxes.get(i)
                                                                        .contains(at.toVector())))
                        .toList(),
                indices);
    }

    public ArenaSlot<HotyCodyDuskyConfig> createSlot(HotyCodyDuskyConfig config) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.HotyCodyDusky,
                config,
                0,
                HotyCodyDuskyManager::layout,
                HotyCodyDuskySession::new) {
            @Override
            protected int telemetryRound() {
                return Math.max(
                        super.telemetryRound(),
                        activeSession() instanceof HotyCodyDuskySession session
                                ? session.getWaveNumber()
                                : 0);
            }
        };
    }
}
