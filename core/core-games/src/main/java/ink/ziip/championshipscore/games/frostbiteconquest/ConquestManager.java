package ink.ziip.championshipscore.games.frostbiteconquest;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.runtime.ConquestSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class ConquestManager
        extends ArenaSlotManager<ConquestConfig, ArenaSlot<ConquestConfig>> {
    public ConquestManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.FrostbiteConquest, this::registerExisting);
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new ConquestConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.FrostbiteConquest);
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
        var config = new ConquestConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.FrostbiteConquest, config, worldName)) return false;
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

    private ArenaSlot<ConquestConfig> createSlot(ConquestConfig config) {
        return new ArenaSlot<>(
                plugin, GameTypeEnum.FrostbiteConquest, config, ConquestSession::new) {
            @Override
            public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> players) {
                return teams != null
                        && teams.size() >= 2
                        && teams.size() <= 16
                        && teams.stream().allMatch(t -> t != null && t.getMembers().size() <= 4)
                        && super.tryStartGame(teams, players);
            }

            @Override
            public void endGame() {
                if (getGameStageEnum() == GameStageEnum.PROGRESS) super.endGame();
                else if (isSettlementAllowed() && activeSession() != null && !isPostGamePending())
                    abortAndReset();
            }
        };
    }
}
