package ink.ziip.championshipscore.games.craftingfeast;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes;
import ink.ziip.championshipscore.games.craftingfeast.runtime.CraftingFeastSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

public final class CraftingFeastManager
        extends ArenaSlotManager<CraftingFeastConfig, ArenaSlot<CraftingFeastConfig>> {
    public CraftingFeastManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.CraftingFeast, this::loadDefinition);
    }

    private void loadDefinition(String name) {
        CraftingFeastConfig config = new CraftingFeastConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.CraftingFeast);
        if (config.isPreparePublished()) {
            try {
                // isPrepareReady() hides the reason; name any configuration or recipe gap once.
                config.validate();
                FeastVanillaRecipes.validate(config);
            } catch (RuntimeException failure) {
                plugin.getLogger()
                        .warning(
                                LogText.formatModuleLog(
                                        "CraftingFeast",
                                        MessageConfig.logText(
                                                "logs.games.CraftingFeast.map.validation-tag"),
                                        MessageConfig.logText(
                                                "logs.games.CraftingFeast.map.start-blocked",
                                                name,
                                                failure.getMessage())));
            }
        }
        ArenaSlot<CraftingFeastConfig> area = createSlot(config);
        registerMapInstances(name, List.of(area));
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        String targetWorld = worldName == null ? "" : worldName.trim();
        CraftingFeastConfig config = new CraftingFeastConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.CraftingFeast, config, targetWorld)) return false;
        ArenaSlot<CraftingFeastConfig> area = createSlot(config);
        registerMapInstances(name, List.of(area));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        loadDefinition(name);
        return areas.containsKey(name);
    }

    private static TeamLaneVenue layout(CraftingFeastConfig config) {
        var grid = config.grid();
        var size = config.getCopySize();
        var origin = grid.origin(0);
        var source =
                new SingleArenaVenue(
                        List.of(),
                        null,
                        at ->
                                size != null
                                        && at.getWorld() != null
                                        && at.getWorld().getName().equals(config.runtimeWorldName())
                                        && at.toVector()
                                                .isInAABB(origin, origin.clone().add(size)));
        return new TeamLaneVenue(grid, config.getRestaurants(), source);
    }

    public ArenaSlot<CraftingFeastConfig> createSlot(CraftingFeastConfig config) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.CraftingFeast,
                config,
                0,
                CraftingFeastManager::layout,
                CraftingFeastSession::new) {
            @Override
            public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> players) {
                if (!CraftingFeastSession.validRoster(
                                teams,
                                hasCapacityOverride()
                                        ? Integer.MAX_VALUE
                                        : getGameConfig().getRestaurants())
                        || !getGameConfig().isPrepareReady()
                        || players == null
                        || players.size()
                                != teams.stream().mapToInt(t -> t.getMembers().size()).sum()
                        || !new HashSet<>(players)
                                .equals(
                                        teams.stream()
                                                .flatMap(t -> t.getMembers().stream())
                                                .collect(Collectors.toSet()))) return false;
                return super.tryStartGame(teams, players);
            }

            @Override
            protected int getIntroductionDurationSeconds() {
                return getGameConfig().isTutorialEnabled()
                        ? getGameConfig().games().craftingFeast().rules().tutorialSeconds()
                        : super.getIntroductionDurationSeconds();
            }

            @Override
            protected GameMode participantIntroductionMode() {
                return activeSession() instanceof CraftingFeastSession session
                                && session.lessonRunning()
                        ? GameMode.SURVIVAL
                        : getGameConfig().getIntroductionGameMode();
            }

            @Override
            protected boolean restoreIntroductionParticipant(Player p) {
                return activeSession() instanceof CraftingFeastSession session
                        && session.restoreIntroductionParticipant(p);
            }

            @Override
            protected void afterPreGameRestore(Player p) {
                if (activeSession() instanceof CraftingFeastSession session)
                    session.afterPreGameRestore(p);
            }

            @Override
            protected void teleportIntroductionParticipants(Location spawn) {
                if (activeSession() instanceof CraftingFeastSession session
                        && session.lessonRunning()) session.admitLesson();
                else super.teleportIntroductionParticipants(spawn);
            }
        };
    }
}
