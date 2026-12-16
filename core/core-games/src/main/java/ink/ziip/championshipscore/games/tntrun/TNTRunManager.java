package ink.ziip.championshipscore.games.tntrun;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.games.tntrun.runtime.TNTRunSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

public class TNTRunManager extends ArenaSlotManager<TNTRunConfig, ArenaSlot<TNTRunConfig>> {

    public TNTRunManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(
                GameTypeEnum.TNTRun,
                name -> {
                    var config = new TNTRunConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.TNTRun);
                    ArenaSlot<TNTRunConfig> area = createSlot(config);
                    areas.put(name, area);
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        TNTRunConfig tntRunConfig = new TNTRunConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.TNTRun, tntRunConfig, "")) return false;

        ArenaSlot<TNTRunConfig> tntRunArea = createSlot(tntRunConfig);
        areas.put(name, tntRunArea);

        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        TNTRunConfig config = new TNTRunConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.TNTRun);
        ArenaSlot<TNTRunConfig> area = createSlot(config);
        areas.put(name, area);
        return true;
    }

    public CompletableFuture<Boolean> saveArea(String name) {
        ArenaSlot<TNTRunConfig> tntRunArea = areas.get(name);
        if (tntRunArea == null) return CompletableFuture.completedFuture(false);

        if (tntRunArea.getGameStageEnum() != GameStageEnum.WAITING) {
            return CompletableFuture.completedFuture(false);
        }

        World world = plugin.getServer().getWorld(tntRunArea.getWorldName());
        if (world == null) return CompletableFuture.completedFuture(false);
        world.save();
        return CompletableFuture.completedFuture(true);
    }

    public static PartitionedGridVenue layout(TNTRunConfig config) {
        int count =
                config.getCopies() > 0
                        ? config.getCopies()
                        : Optional.ofNullable(config.getPlayerSpawnPoints())
                                .map(List::size)
                                .orElse(0);
        var indices = IntStream.range(0, count).boxed().toList();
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

    public ArenaSlot<TNTRunConfig> createSlot(TNTRunConfig config) {
        return new ArenaSlot<>(
                plugin, GameTypeEnum.TNTRun, config, 0, TNTRunManager::layout, TNTRunSession::new) {
            @Override
            public Location getAdminTeleportLocation() {
                List<ConfiguredLocation> configured = getGameConfig().getPlayerSpawnPoints();
                if (configured != null && !configured.isEmpty()) {
                    Location copyZero = LocationConfig.readLocation(configured.getFirst());
                    if (copyZero != null && copyZero.getWorld() != null) return copyZero;
                }
                return getSpectatorSpawnLocation();
            }
        };
    }
}
