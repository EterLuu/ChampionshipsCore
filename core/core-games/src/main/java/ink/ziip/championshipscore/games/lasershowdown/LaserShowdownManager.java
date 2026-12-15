package ink.ziip.championshipscore.games.lasershowdown;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.lasershowdown.runtime.LaserShowdownSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class LaserShowdownManager
        extends ArenaSlotManager<LaserShowdownConfig, ArenaSlot<LaserShowdownConfig>> {
    public LaserShowdownManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.LaserShowdown, this::registerExisting);
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new LaserShowdownConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.LaserShowdown, config, "")) return false;
        areas.put(name, createSlot(config));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        return registerExisting(name);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new LaserShowdownConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.LaserShowdown);
        if (!loadConfiguredWorld(GameTypeEnum.LaserShowdown, config)) return false;
        areas.put(name, createSlot(config));
        return true;
    }

    public static PartitionedGridVenue layout(LaserShowdownConfig config) {
        var spawns = config.arenaSpawns();
        List<SingleArenaVenue> cells = new ArrayList<>();
        List<Integer> playable = new ArrayList<>();
        for (int i = 0; i < spawns.size(); i++) {
            int index = i;
            var points = spawns.get(i);
            if (!points.isEmpty()) playable.add(i);
            cells.add(
                    new SingleArenaVenue(
                            points,
                            points.isEmpty() ? null : points.getFirst(),
                            at ->
                                    config.hasCopyLayout()
                                            ? config.contains(at, index)
                                            : at.getWorld() != null
                                                    && at.getWorld()
                                                            .getName()
                                                            .equals(config.runtimeWorldName())
                                                    && config.getAreaPos1() != null
                                                    && config.getAreaPos2() != null
                                                    && at.toVector()
                                                            .isInAABB(
                                                                    config.getAreaPos1(),
                                                                    config.getAreaPos2())));
        }
        return new PartitionedGridVenue(cells, playable);
    }

    public ArenaSlot<LaserShowdownConfig> createSlot(LaserShowdownConfig config) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.LaserShowdown,
                config,
                0,
                LaserShowdownManager::layout,
                LaserShowdownSession::new) {
            @Override
            public void prepareRunMode(GameRunMode mode) {
                GameRunMode previous = getRunMode();
                List<Integer> playable =
                        mode == GameRunMode.DAILY ? playableSubArenaIndices() : List.of();
                if (mode == GameRunMode.DAILY && playable.isEmpty())
                    throw new IllegalStateException("Laser Showdown has no playable sub-arena");
                super.prepareRunMode(mode);
                if (mode == GameRunMode.DAILY) {
                    int arena = playable.get(ThreadLocalRandom.current().nextInt(playable.size()));
                    prepareArenaSelection(new ArenaSelection(List.of(arena)));
                } else if (mode == GameRunMode.GAME && previous == GameRunMode.DAILY) {
                    prepareArenaSelection(ArenaSelection.auto());
                }
            }

            @Override
            public boolean hasDailyCapacity() {
                return !playableSubArenaIndices().isEmpty();
            }

            @Override
            public void validateSubArenas(List<Integer> selected, int teams) {
                var playable = playableSubArenaIndices();
                for (int index : selected)
                    if (!playable.contains(index))
                        throw new IllegalArgumentException(
                                MessageConfig.codeText(
                                        "laser-showdown-config.empty-arena", index + 1));
                super.validateSubArenas(selected, teams);
            }
        };
    }
}
