package ink.ziip.championshipscore.games.riptiderush;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGenerator;
import ink.ziip.championshipscore.games.riptiderush.editor.RiptideCourseTrial;
import ink.ziip.championshipscore.games.riptiderush.editor.RiptideWorkshop;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideIntroduction;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideRushSlot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;

import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

public final class RiptideRushManager
        extends ArenaSlotManager<RiptideRushConfig, ArenaSlot<RiptideRushConfig>> {
    @Getter private final RiptideIntroduction introduction;

    public RiptideRushManager(RuntimePlugin plugin) {
        super(plugin);
        introduction = new RiptideIntroduction(plugin);
    }

    @Override
    public void load() {
        introduction.loadPublished();
        loadTemplateDefinitions(GameTypeEnum.RiptideRush, this::register);
    }

    @Override
    public boolean protectsWorld(String name) {
        return introduction.protectsWorld(name);
    }

    @Override
    public void unload() {
        super.unload();
        introduction.close();
        RiptideWorkshop.cancelAll();
        RiptideCourseTrial.stopAll();
        RiptideCourseGenerator.cancelAll();
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        RiptideRushConfig config = new RiptideRushConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.RiptideRush, config, "")) return false;
        areas.put(name, createSlot(config, name));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        return register(name);
    }

    private boolean register(String name) {
        if (areas.containsKey(name)) return false;
        RiptideRushConfig config = new RiptideRushConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.RiptideRush);
        ArenaSlot<RiptideRushConfig> area = createSlot(config, name);
        areas.put(name, area);
        area.loadPublishedMapOrDraft(World.Environment.NORMAL);
        return true;
    }

    private ArenaSlot<RiptideRushConfig> createSlot(RiptideRushConfig config, String name) {
        config.setAreaName(name);
        return new RiptideRushSlot(plugin, config);
    }
}
