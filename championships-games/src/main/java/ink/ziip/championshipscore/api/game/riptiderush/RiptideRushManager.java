package ink.ziip.championshipscore.api.game.riptiderush;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.api.game.riptiderush.course.RiptideCourseGenerator;
import ink.ziip.championshipscore.api.game.riptiderush.editor.RiptideCourseTrial;
import ink.ziip.championshipscore.api.game.riptiderush.editor.RiptideWorkshop;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideIntroductionArena;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideRushArea;
import ink.ziip.championshipscore.configuration.config.CCConfig;

import lombok.Getter;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.io.File;

public final class RiptideRushManager extends BaseGameInstanceManager<RiptideRushArea> {
    @Getter private RiptideIntroductionArena introductionArena;

    public RiptideRushManager(CorePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        deferMapLoad(
                () -> {
                    if (CCConfig.LAZY_ARENA_LOADING) {
                        plugin.getWorldManager()
                                .virtualization()
                                .register("riptide_introduction", this::mountIntroduction);
                    } else mountIntroduction();
                    loadMapDefinitions(
                            new File(plugin.getDataFolder(), "riptiderush"),
                            (name, file) -> {
                                RiptideRushConfig config = new RiptideRushConfig(plugin, name);
                                config.initializeConfiguration(plugin.getFolder());
                                RiptideRushArea area =
                                        new RiptideRushArea(plugin, config, false, name);
                                areas.put(name, area);
                                area.preloadMap();
                            });
                });
    }

    private boolean mountIntroduction() {
        if (introductionArena != null) introductionArena.close();
        introductionArena = new RiptideIntroductionArena(plugin);
        introductionArena.load();
        return plugin.getServer().getWorld("riptide_introduction") != null;
    }

    public void demandIntroduction() {
        if (CCConfig.LAZY_ARENA_LOADING)
            plugin.getWorldManager().virtualization().ensureWorldLoaded("riptide_introduction");
    }

    @Override
    public boolean protectsWorld(String name) {
        return name.equals("riptide_introduction")
                && introductionArena != null
                && introductionArena.busy();
    }

    @Override
    public void unload() {
        if (introductionArena != null) introductionArena.close();
        if (CCConfig.LAZY_ARENA_LOADING)
            plugin.getWorldManager().virtualization().forget("riptide_introduction");
        introductionArena = null;
        RiptideWorkshop.cancelAll();
        RiptideCourseTrial.stopAll();
        RiptideCourseGenerator.cancelAll();
        super.unload();
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        RiptideRushConfig config = new RiptideRushConfig(plugin, name);
        if (!config.createDraft(plugin.getFolder(), "")) return false;
        areas.put(name, new RiptideRushArea(plugin, config, true, name));
        return true;
    }

    /** Flushes the shared rule-introduction world after it was edited from map preparation. */
    public void saveIntroductionArena() {
        if (introductionArena != null) introductionArena.saveWorld();
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        RiptideRushConfig config = new RiptideRushConfig(plugin, name);
        config.initializeConfiguration(plugin.getFolder());
        RiptideRushArea area = new RiptideRushArea(plugin, config, false, name);
        areas.put(name, area);
        area.preloadMap();
        return true;
    }

    public java.util.concurrent.CompletableFuture<Boolean> saveArea(String name) {
        RiptideRushArea area = areas.get(name);
        if (area == null || area.getGameStageEnum() != GameStageEnum.WAITING)
            return java.util.concurrent.CompletableFuture.completedFuture(false);
        return area.saveMap(World.Environment.NORMAL);
    }

    public org.bukkit.Location introductionEditorSpawn() {
        demandIntroduction();
        return introductionArena == null ? null : introductionArena.editorSpawn();
    }
}
