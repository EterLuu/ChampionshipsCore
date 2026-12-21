package ink.ziip.championshipscore.games.frostbiteconquest;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.template.TemplateGeometry;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.geometry.PolarbreakerHarbor;
import ink.ziip.championshipscore.games.frostbiteconquest.runtime.ConquestSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.Bukkit;
import org.bukkit.World;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class ConquestManager
        extends ArenaSlotManager<ConquestConfig, ArenaSlot<ConquestConfig>> {
    private boolean pendingPreset;

    public ConquestManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    protected Set<String> registeredNames() {
        if (!pendingPreset) return super.registeredNames();
        var names = new LinkedHashSet<>(super.registeredNames());
        names.add(PolarbreakerHarbor.PRESET);
        return Collections.unmodifiableSet(names);
    }

    @Override
    public void demandMap(String name) {
        if (!pendingPreset || !PolarbreakerHarbor.PRESET.equals(name)) return;
        try (var preset =
                plugin.getWorldManager()
                        .virtualization()
                        .acquire(List.of(PolarbreakerHarbor.PRESET_WORLD))) {
            if (!preset.ready().isDone() || preset.ready().isCompletedExceptionally()) {
                plugin.getLogger()
                        .warning(
                                LogText.formatModuleLog(
                                        "FrostbiteConquest",
                                        MessageConfig.logText(
                                                "logs.games.FrostbiteConquest.preset.tag"),
                                        MessageConfig.logText(
                                                "logs.games.FrostbiteConquest.preset.unavailable")));
            }
        }
    }

    @Override
    public synchronized void clearAreas() {
        if (pendingPreset) {
            plugin.getWorldManager().virtualization().forget(PolarbreakerHarbor.PRESET_WORLD);
        }
        pendingPreset = false;
        super.clearAreas();
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.FrostbiteConquest, this::registerExisting);
        boolean install =
                plugin.getWorldManager().hasLoadedLobby()
                        && !areas.containsKey(PolarbreakerHarbor.PRESET)
                        && !Files.exists(
                                plugin.paths()
                                        .templatesDir()
                                        .resolve(
                                                MapTemplateId.gameDirectory(
                                                        GameTypeEnum.FrostbiteConquest))
                                        .resolve(PolarbreakerHarbor.PRESET))
                        && Bukkit.getWorld(PolarbreakerHarbor.PRESET_WORLD) == null
                        && !plugin.getWorldManager()
                                .getWorldFolder(PolarbreakerHarbor.PRESET_WORLD)
                                .exists();
        if (install && CCConfig.lazyArenaLoading(plugin)) {
            pendingPreset = true;
            plugin.getWorldManager()
                    .virtualization()
                    .register(
                            PolarbreakerHarbor.PRESET_WORLD,
                            () -> {
                                if (!plugin.getWorldManager()
                                        .loadWorld(
                                                PolarbreakerHarbor.PRESET_WORLD,
                                                World.Environment.NORMAL,
                                                false)) {
                                    return false;
                                }
                                pendingPreset = false;
                                if (installPreset()) return true;
                                pendingPreset = !areas.containsKey(PolarbreakerHarbor.PRESET);
                                return false;
                            });
        } else if (install) {
            if (plugin.getWorldManager()
                    .loadWorld(PolarbreakerHarbor.PRESET_WORLD, World.Environment.NORMAL, false)) {
                installPreset();
            }
        }
    }

    private boolean installPreset() {
        if (!areas.containsKey(PolarbreakerHarbor.PRESET)
                && !addArea(PolarbreakerHarbor.PRESET, PolarbreakerHarbor.PRESET_WORLD)) {
            return false;
        }
        var slot = getArea(PolarbreakerHarbor.PRESET);
        if (slot == null) return false;
        var config = slot.getGameConfig();
        var world = Bukkit.getWorld(PolarbreakerHarbor.PRESET_WORLD);
        if (world == null) return false;
        try {
            PolarbreakerHarbor.build(world, config);
            config.markPrepareWorldBuilt();
            world.save(true);
            if (!config.markPreparePublished()) {
                throw new IOException("Could not persist published polarbreaker_harbor map");
            }
            var id = new MapTemplateId(GameTypeEnum.FrostbiteConquest, PolarbreakerHarbor.PRESET);
            var store = plugin.getWorldManager().templates();
            var source = world.getWorldFolder().toPath();
            var regions = TemplateGeometry.regions(source);
            var assets = config.mapAssetsDir().toPath();
            store.publishRevision(
                    id,
                    source,
                    config.configFile(),
                    Files.isDirectory(assets) ? assets : null,
                    TemplateConsumptionMode.defaultFor(id.game()),
                    world.getEnvironment(),
                    regions.baseX(),
                    regions.baseZ(),
                    TemplateGeometry.bounds(id.game(), config.getConfiguration()),
                    revision -> {
                        if (!config.initializeTemplateConfiguration(
                                store.revisionConfigFile(id, revision.currentRevision()),
                                store.revisionAssetsDir(id, revision.currentRevision()))) {
                            throw new IOException("Cannot activate polarbreaker_harbor");
                        }
                    });
            slot.loadPublishedMapOrDraft(World.Environment.NORMAL);
            plugin.getLogger()
                    .info(
                            LogText.formatModuleLog(
                                    "FrostbiteConquest",
                                    MessageConfig.logText(
                                            "logs.games.FrostbiteConquest.preset.tag"),
                                    MessageConfig.logText(
                                            "logs.games.FrostbiteConquest.preset.published",
                                            PolarbreakerHarbor.PRESET,
                                            ConquestConfig.OBJECTIVE_COUNT)));
            return true;
        } catch (IOException failure) {
            throw new IllegalStateException(
                    "Could not install polarbreaker_harbor; map remains a draft", failure);
        }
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
