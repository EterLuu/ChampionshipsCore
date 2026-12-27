package ink.ziip.championshipscore.games.frostbite;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbite.runtime.FrostbiteSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public final class FrostbiteManager
        extends ArenaSlotManager<FrostbiteConfig, ArenaSlot<FrostbiteConfig>> {
    public FrostbiteManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.FrostbiteShowdown, this::registerExisting);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new FrostbiteConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.FrostbiteShowdown);
        config.setAreaName(name);
        var area = createSlot(config);
        areas.put(name, area);
        area.loadPublishedMapOrDraft(World.Environment.NORMAL);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        return registerExisting(name);
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        var config = new FrostbiteConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.FrostbiteShowdown, config, worldName)) return false;
        config.setAreaName(name);
        areas.put(name, createSlot(config));
        return true;
    }

    public CompletableFuture<Boolean> saveArea(String name) {
        var area = getArea(name);
        if (area == null || area.getGameStageEnum() != GameStageEnum.WAITING)
            return CompletableFuture.completedFuture(false);
        return area.saveMap(World.Environment.NORMAL);
    }

    public static PartitionedGridVenue layout(FrostbiteConfig config) {
        var indices = IntStream.range(0, FrostbiteConfig.ARENA_COUNT).boxed().toList();
        return new PartitionedGridVenue(
                indices.stream()
                        .map(
                                i ->
                                        new SingleArenaVenue(
                                                List.of(), null, at -> config.contains(at, i)))
                        .toList(),
                indices);
    }

    public ArenaSlot<FrostbiteConfig> createSlot(FrostbiteConfig config) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.FrostbiteShowdown,
                config,
                0,
                FrostbiteManager::layout,
                FrostbiteSession::new) {
            @Override
            public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> players) {
                if (!validRoster(teams)
                        || players == null
                        || !new HashSet<>(players)
                                .equals(
                                        teams.stream()
                                                .flatMap(t -> t.getMembers().stream())
                                                .collect(Collectors.toSet()))) return false;
                return super.tryStartGame(teams, players);
            }

            private boolean validRoster(List<ChampionshipTeam> teams) {
                if (teams == null
                        || teams.size() < 2
                        || teams.size() > 16
                        || teams.stream()
                                .anyMatch(
                                        t ->
                                                t == null
                                                        || t.getMembers().isEmpty()
                                                        || t.getMembers().size() > 4)) {
                    log(
                            Level.WARNING,
                            MessageConfig.logText(
                                    "logs.games.FrostbiteShowdown.session.roster-tag"),
                            MessageConfig.logText(
                                    "logs.games.FrostbiteShowdown.session.invalid-roster"));
                    return false;
                }
                return true;
            }
        };
    }
}
