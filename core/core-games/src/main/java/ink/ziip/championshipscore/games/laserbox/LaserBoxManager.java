package ink.ziip.championshipscore.games.laserbox;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxIntroductionSession;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Loads configured LaserBox maps and exposes their arena copies as paired-game instances. */
public final class LaserBoxManager
        extends ArenaSlotManager<LaserBoxConfig, ArenaSlot<LaserBoxConfig>> {
    private final java.util.Map<String, LaserBoxIntroductionSession> lessons =
            new java.util.HashMap<>();
    private LaserBoxIntroductionSession definitions;

    public LaserBoxManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        definitions = new LaserBoxIntroductionSession(plugin);
        definitions.readDefinitions();
        loadTemplateDefinitions(
                GameTypeEnum.LaserBox,
                name -> {
                    var config = new LaserBoxConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.LaserBox);
                    createInstances(name, config);
                });
    }

    public LaserBoxIntroductionSession demandIntroduction(org.bukkit.World world) {
        if (definitions == null || world == null) return null;
        var arena = lessons.computeIfAbsent(world.getName(), name -> definitions.forWorld());
        arena.bind(world);
        return arena;
    }

    public void releaseIntroduction(LaserBoxIntroductionSession arena) {
        if (arena == null
                || getRuntimeInstances().stream()
                        .anyMatch(
                                slot ->
                                        slot.activeSession() instanceof LaserBoxSession session
                                                && session.usesLesson(arena))) return;
        if (lessons.values().remove(arena)) arena.close();
    }

    @Override
    public boolean protectsWorld(String name) {
        var arena = lessons.get(name);
        return arena != null && arena.busy();
    }

    @Override
    public void unload() {
        super.unload();
        lessons.values().forEach(LaserBoxIntroductionSession::close);
        lessons.clear();
        definitions = null;
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        LaserBoxConfig config = new LaserBoxConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.LaserBox, config, worldName == null ? "" : worldName))
            return false;
        createInstances(name, config);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName) {
        if (areas.containsKey(name)) return false;
        LaserBoxConfig config = new LaserBoxConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.LaserBox);
        createInstances(name, config);
        return true;
    }

    @Override
    public void refreshMapInstances(@NotNull String name) {
        getMapInstances(name);
    }

    @Override
    public synchronized List<ArenaSlot<LaserBoxConfig>> getMapInstances(@NotNull String mapName) {
        ArenaSlot<LaserBoxConfig> first = getArea(mapName);
        if (first == null) return List.of();
        LaserBoxConfig config = first.mapDefinition();
        return resizeMapInstances(
                mapName, config.getCopyCount(), index -> createSlot(config, index));
    }

    private void createInstances(String mapName, LaserBoxConfig config) {
        createMapInstances(mapName, config.getCopyCount(), index -> createSlot(config, index));
    }

    private ArenaSlot<LaserBoxConfig> createSlot(LaserBoxConfig config, int index) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.LaserBox,
                config,
                index,
                c -> LaserBoxSession.venue(c, index),
                LaserBoxSession::new) {
            @Override
            protected boolean restoreIntroductionParticipant(Player player) {
                if (!(activeSession() instanceof LaserBoxSession session)
                        || !session.isIntroductionCombat()) return false;
                session.handlePlayerJoin(player);
                replayIntroductionTo(player);
                return true;
            }

            @Override
            protected Location resolveParticipantIntroductionSpawn(Player player) {
                if (activeSession() instanceof LaserBoxSession session
                        && session.isIntroductionCombat())
                    return session.introductionRespawn(player);
                return super.resolveParticipantIntroductionSpawn(player);
            }

            @Override
            protected void teleportIntroductionParticipants(Location spawn) {
                if (activeSession() instanceof LaserBoxSession session
                        && session.isIntroductionCombat()) session.teleportLessonParticipants();
                else super.teleportIntroductionParticipants(spawn);
            }

            @Override
            public void validateStartTarget() {
                getGameConfig().validate();
            }
        };
    }
}
