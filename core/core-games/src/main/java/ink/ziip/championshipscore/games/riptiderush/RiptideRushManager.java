package ink.ziip.championshipscore.games.riptiderush;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGenerator;
import ink.ziip.championshipscore.games.riptiderush.editor.RiptideCourseTrial;
import ink.ziip.championshipscore.games.riptiderush.editor.RiptideWorkshop;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideIntroductionArena;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideRushArea;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import lombok.Getter;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.io.File;

public final class RiptideRushManager extends BaseGameInstanceManager<RiptideRushArea> {
    private static final MapTemplateId INTRODUCTION =
            MapTemplateId.system(GameTypeEnum.RiptideRush, "_introduction");
    @Getter private RiptideIntroductionArena introductionArena;
    private World lessonWorld;
    private int lessonUsers;

    public String lessonName() {
        return lessonWorld == null ? "riptide_introduction" : lessonWorld.getName();
    }

    public boolean publishedLesson() {
        return lessonEnabled() && plugin.getWorldManager().published(INTRODUCTION);
    }

    public ArenaLease acquireLesson(java.util.function.Consumer<String> bind) {
        if (!lessonEnabled()) return ArenaLease.empty();
        if (!publishedLesson())
            return plugin.getWorldManager()
                    .virtualization()
                    .acquire(java.util.List.of("riptide_introduction"));
        try {
            var lease =
                    plugin.getWorldManager().templateRuntime().acquireNonConsumable(INTRODUCTION);
            bind.accept(lease.worldName());
            lessonUsers++;
            var ready =
                    lease.readyWorldName()
                            .thenCompose(
                                    name -> {
                                        if (lessonUsers == 0)
                                            return java.util.concurrent.CompletableFuture
                                                    .failedFuture(
                                                            new IllegalStateException(
                                                                    "Lesson retired"));
                                        var mounted =
                                                java.util.Objects.requireNonNull(
                                                        plugin.getServer().getWorld(name));
                                        if (lessonWorld == mounted)
                                            return introductionArena.readiness();
                                        lessonWorld = mounted;
                                        introductionArena =
                                                new RiptideIntroductionArena(plugin, lesson);
                                        introductionArena.bind(mounted);
                                        return introductionArena.readiness();
                                    });
            return new ArenaLease(
                    ready,
                    () -> {
                        try {
                            if (--lessonUsers == 0 && lessonWorld != null) {
                                introductionArena.close();
                                introductionArena = null;
                                lessonWorld = null;
                            }
                        } finally {
                            lease.close();
                        }
                    });
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    private ink.ziip.championshipscore.games.riptiderush.config.RiptideIntroductionConfig lesson;

    public boolean lessonEnabled() {
        return lesson != null && lesson.isEnabled();
    }

    public RiptideRushManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        lesson =
                new ink.ziip.championshipscore.games.riptiderush.config.RiptideIntroductionConfig(
                        plugin);
        lesson.initializeConfiguration(plugin.getFolder());
        if (lessonEnabled() && !publishedLesson()) {
            if (CCConfig.lazyArenaLoading(plugin)) {
                plugin.getWorldManager()
                        .virtualization()
                        .register(
                                "riptide_introduction",
                                () ->
                                        plugin.getWorldManager()
                                                .staging("riptide_introduction", null),
                                this::mountIntroduction);
            } else mountIntroduction();
        }
        loadMapDefinitions(
                new File(plugin.getDataFolder(), "riptiderush"),
                (name, file) -> {
                    RiptideRushConfig config = new RiptideRushConfig(plugin, name);
                    config.initializeConfiguration(plugin.getFolder());
                    RiptideRushArea area = new RiptideRushArea(plugin, config, false, name);
                    areas.put(name, area);
                    area.preloadMap();
                });
    }

    private boolean mountIntroduction() {
        if (introductionArena != null) introductionArena.close();
        introductionArena = new RiptideIntroductionArena(plugin, lesson);
        introductionArena.load();
        return plugin.getServer().getWorld("riptide_introduction") != null;
    }

    @Override
    public boolean protectsWorld(String name) {
        return name.equals(lessonName()) && introductionArena != null && introductionArena.busy();
    }

    @Override
    public void unload() {
        super.unload();
        if (introductionArena != null) introductionArena.close();
        lessonWorld = null;
        if (CCConfig.lazyArenaLoading(plugin))
            plugin.getWorldManager().virtualization().forget("riptide_introduction");
        introductionArena = null;
        RiptideWorkshop.cancelAll();
        RiptideCourseTrial.stopAll();
        RiptideCourseGenerator.cancelAll();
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
        return introductionArena == null ? null : introductionArena.editorSpawn();
    }
}
