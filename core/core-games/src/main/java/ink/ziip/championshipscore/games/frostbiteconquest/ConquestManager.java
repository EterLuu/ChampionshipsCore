package ink.ziip.championshipscore.games.frostbiteconquest;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.template.TemplateGeometry;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.geometry.SamplePort;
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

    public ConquestManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.FrostbiteConquest, this::registerExisting);
        var existing = getArea(SamplePort.PRESET);
        boolean outdated = existing != null && needsPresetUpgrade(existing.getGameConfig());
        boolean missing =
                existing == null
                        && !Files.exists(
                                plugin.paths()
                                        .templatesDir()
                                        .resolve(
                                                MapTemplateId.gameDirectory(
                                                        GameTypeEnum.FrostbiteConquest))
                                        .resolve(SamplePort.PRESET));
        boolean install =
                plugin.getWorldManager().hasLoadedLobby()
                        && (missing || outdated)
                        && Bukkit.getWorld(SamplePort.PRESET_WORLD) == null
                        && !plugin.getWorldManager()
                                .getWorldFolder(SamplePort.PRESET_WORLD)
                                .exists();
        if (install
                && plugin.getWorldManager()
                        .loadWorld(
                                SamplePort.PRESET_WORLD, World.Environment.NORMAL, false)) {
            installPreset();
        }
    }

    private boolean needsPresetUpgrade(ConquestConfig config) {
        return SamplePort.PRESET.equals(config.getConfigName())
                && !config.isPrepareDirty()
                && !config.flagshipHarbor();
    }

    private boolean installPreset() {
        var world = Bukkit.getWorld(SamplePort.PRESET_WORLD);
        if (world == null) return false;
        var source = world.getWorldFolder().toPath();
        var environment = world.getEnvironment();
        java.nio.file.Path upgradeDir = null;
        java.nio.file.Path upgradeDraft = null;
        try {
            boolean upgrading = areas.containsKey(SamplePort.PRESET);
            if (!upgrading
                    && !addArea(SamplePort.PRESET, SamplePort.PRESET_WORLD)) {
                return false;
            }
            var slot = getArea(SamplePort.PRESET);
            if (slot == null) return false;
            var liveConfig = slot.getGameConfig();
            ConquestConfig buildConfig = liveConfig;
            if (upgrading) {
                upgradeDir = Files.createTempDirectory(plugin.paths().stateDir(), "harbor-draft-");
                upgradeDraft = upgradeDir.resolve("map.yml");
                buildConfig = new ConquestConfig(plugin, SamplePort.PRESET);
                if (!buildConfig.createTemplateDraft(
                        upgradeDraft,
                        upgradeDir.resolve("assets"),
                        SamplePort.PRESET_WORLD)) {
                    throw new IOException("Cannot initialize harbor upgrade staging config");
                }
            }
            SamplePort.build(world, buildConfig);
            if (!buildConfig.markPrepareWorldBuilt())
                throw new IOException("Cannot save harbor draft");
            world.save(true);
            plugin.getWorldManager().unloadForRestore(SamplePort.PRESET_WORLD, true);
            var id = new MapTemplateId(GameTypeEnum.FrostbiteConquest, SamplePort.PRESET);
            var store = plugin.getWorldManager().templates();
            var regions = TemplateGeometry.regions(source);
            var assets = buildConfig.mapAssetsDir().toPath();
            var file = Files.createTempFile(plugin.paths().stateDir(), "harbor-", ".yml");
            var before = liveConfig.captureRuntimeConfiguration();
            var draft = liveConfig.configFile();
            var liveAssets = liveConfig.mapAssetsDir().toPath();
            try {
                var yaml = new org.bukkit.configuration.file.YamlConfiguration();
                yaml.loadFromString(buildConfig.captureRuntimeConfiguration());
                yaml.set("prepare.published", true);
                yaml.set("prepare.dirty", false);
                yaml.set("prepare.revision", store.nextRevision(id));
                yaml.set("prepare.published-at", System.currentTimeMillis());
                yaml.save(file.toFile());
                store.publishRevision(
                        id,
                        source,
                        file,
                        Files.isDirectory(assets) ? assets : null,
                        TemplateConsumptionMode.defaultFor(id.game()),
                        environment,
                        regions.baseX(),
                        regions.baseZ(),
                        TemplateGeometry.bounds(id.game(), buildConfig.getConfiguration()),
                        revision -> {
                            if (!liveConfig.initializeTemplateConfiguration(
                                    store.revisionConfigFile(id, revision.currentRevision()),
                                    store.revisionAssetsDir(id, revision.currentRevision()))) {
                                throw new IOException("Cannot activate sample_port");
                            }
                        });
            } catch (org.bukkit.configuration.InvalidConfigurationException
                    | IOException
                    | RuntimeException e) {
                liveConfig.restoreTemplateConfiguration(draft, liveAssets, before);
                throw new IOException("Harbor staging failed", e);
            } finally {
                Files.deleteIfExists(file);
            }
            slot.loadPublishedMapOrDraft(World.Environment.NORMAL);
            plugin.getLogger()
                    .info(
                            LogText.formatModuleLog(
                                    "FrostbiteConquest",
                                    MessageConfig.logText(
                                            "logs.games.FrostbiteConquest.preset.tag"),
                                    MessageConfig.logText(
                                            "logs.games.FrostbiteConquest.preset.published",
                                            SamplePort.PRESET,
                                            ConquestConfig.OBJECTIVE_COUNT)));
            return true;
        } catch (IOException failure) {
            throw new IllegalStateException(
                    "Could not install sample_port; map remains a draft", failure);
        } finally {
            if (upgradeDraft != null) {
                try {
                    Files.deleteIfExists(upgradeDraft);
                } catch (IOException ignored) {
                }
            }
            if (upgradeDir != null) {
                try {
                    Files.deleteIfExists(upgradeDir.resolve("assets"));
                    Files.deleteIfExists(upgradeDir);
                } catch (IOException ignored) {
                }
            }
            if (Bukkit.getWorld(SamplePort.PRESET_WORLD) != null) {
                plugin.getWorldManager().unloadForRestore(SamplePort.PRESET_WORLD, false);
            }
            plugin.getWorldManager().deleteWorldFiles(source.toFile());
        }
    }

    private synchronized boolean registerExisting(String name) {
        if (areas.containsKey(name)) return false;
        var config = new ConquestConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.FrostbiteConquest);
        config.setAreaName(name);
        var area = createSlot(config);
        areas.put(name, area);
        if (!(plugin.getWorldManager().hasLoadedLobby() && needsPresetUpgrade(config))) {
            area.loadPublishedMapOrDraft(World.Environment.NORMAL);
        }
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
