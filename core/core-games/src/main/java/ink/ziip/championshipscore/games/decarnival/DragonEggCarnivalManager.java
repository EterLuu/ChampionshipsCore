package ink.ziip.championshipscore.games.decarnival;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.decarnival.runtime.DragonEggCarnivalSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

public class DragonEggCarnivalManager
        extends ArenaSlotManager<DragonEggCarnivalConfig, ArenaSlot<DragonEggCarnivalConfig>> {

    public DragonEggCarnivalManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        org.bukkit.event.HandlerList.unregisterAll(lobbyCleanup);
        plugin.getServer().getPluginManager().registerEvents(lobbyCleanup, plugin);
        loadTemplateDefinitions(
                GameTypeEnum.DragonEggCarnival,
                name -> {
                    var config = new DragonEggCarnivalConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.DragonEggCarnival);
                    ArenaSlot<DragonEggCarnivalConfig> area = createSlot(config, name);
                    areas.put(name, area);
                    area.loadPublishedMapOrDraft(org.bukkit.World.Environment.THE_END);
                });
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        DragonEggCarnivalConfig dragonEggCarnivalConfig = new DragonEggCarnivalConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.DragonEggCarnival, dragonEggCarnivalConfig, ""))
            return false;

        ArenaSlot<DragonEggCarnivalConfig> dragonEggCarnivalArea =
                createSlot(dragonEggCarnivalConfig, name);
        areas.put(name, dragonEggCarnivalArea);

        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        DragonEggCarnivalConfig config = new DragonEggCarnivalConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.DragonEggCarnival);
        ArenaSlot<DragonEggCarnivalConfig> area = createSlot(config, name);
        areas.put(name, area);
        area.loadPublishedMapOrDraft(org.bukkit.World.Environment.THE_END);
        return true;
    }

    public CompletableFuture<Boolean> saveArea(String name) {
        ArenaSlot<DragonEggCarnivalConfig> dragonEggCarnivalArea = areas.get(name);
        if (dragonEggCarnivalArea == null) return CompletableFuture.completedFuture(false);

        if (dragonEggCarnivalArea.getGameStageEnum() != GameStageEnum.WAITING) {
            return CompletableFuture.completedFuture(false);
        }

        return dragonEggCarnivalArea.saveMap(World.Environment.THE_END);
    }

    private ArenaSlot<DragonEggCarnivalConfig> createSlot(
            DragonEggCarnivalConfig config, String name) {
        config.setAreaName(name);
        return new DragonEggCarnivalSlot(plugin, config);
    }

    private final org.bukkit.event.Listener lobbyCleanup =
            new org.bukkit.event.Listener() {
                @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
                public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
                    if (!plugin.getGameManager().hasGameAssignment(event.getPlayer().getUniqueId()))
                        event.getPlayer().removeScoreboardTag("final");
                }
            };

    @Override
    public void unload() {
        org.bukkit.event.HandlerList.unregisterAll(lobbyCleanup);
        super.unload();
    }
}
