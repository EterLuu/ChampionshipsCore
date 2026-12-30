package ink.ziip.championshipscore.core.game.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.world.template.TemplateConfigNormalizer;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@Getter
public abstract class BaseGameConfig extends BaseConfigurationFile implements Cloneable {
    // Each slot gets a read-only projection of the definition. No option, YAML section or
    // coordinate is edited, even when previewing a second cell of the same map.
    private String activeRuntimeWorldName;
    private int gridDeltaX;
    private int gridDeltaZ;

    public final BaseGameConfig runtimeView(String world, int dx, int dz) {
        try {
            var view = (BaseGameConfig) super.clone();
            view.matchSettings = games();
            view.activeRuntimeWorldName = java.util.Objects.requireNonNull(world);
            view.gridDeltaX = dx;
            view.gridDeltaZ = dz;
            return view;
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public final void bindActiveRuntimeWorld(@Nullable String worldName) {
        activeRuntimeWorldName = worldName == null || worldName.isBlank() ? null : worldName;
    }

    @Override
    protected boolean storesWorldInCoordinates() {
        return !isTemplateBacked();
    }

    private List<String> rejectedSettings = List.of();

    protected void readSettings(MapSettings settings) {}

    @Override
    public void loadFromConfiguration(@NotNull YamlConfiguration document) {
        super.loadFromConfiguration(document);
        if (loadingDefaults) return;
        checkSettings(document);
        if (!validatingCandidate
                && (isPreparePublished() || isPrepareWorldBuilt())
                && !rejectedSettings.isEmpty()) plugin.getLogger().severe(settingsError());
    }

    private void checkSettings(YamlConfiguration document) {
        var settings = new MapSettings(document);
        readSettings(settings);
        rejectedSettings = settings.rejectedKeys();
    }

    public final @Nullable String settingsError() {
        if (rejectedSettings.isEmpty()) return null;
        return MessageConfig.logText(
                "logs.games.common.registration.invalid-settings",
                gameType(),
                configName,
                String.join(", ", rejectedSettings));
    }

    @Override
    protected void beforeSaveDocument(YamlConfiguration document) {
        TemplateConfigNormalizer.normalizeMapYaml(gameType(), document, null);
        checkSettings(document);
    }

    @Override
    protected void beforeValidateVersion(YamlConfiguration document) {
        TemplateConfigNormalizer.normalizeMapYaml(gameType(), document, null);
    }

    public abstract GameTypeEnum gameType();

    // A map without a timer inherits the duration from games.yml.
    @Override
    protected boolean useBundledDefault(String path) {
        return !path.equals("timer");
    }

    private GamesConfigSnapshot matchSettings;

    public GamesConfigSnapshot games() {
        return matchSettings == null ? GamesConfig.settings(plugin) : matchSettings;
    }

    @Setter
    @ConfigOption(path = "timer", nullable = true)
    private Integer timer;

    public Integer timerOverride() {
        return timer;
    }

    public int getTimer() {
        if (timer != null) return timer;
        var games = games();
        return switch (gameType()) {
            case MineHunt -> 0;
            case Bingo -> games.bingo().rules().defaultTimer();
            case ParkourTag -> games.parkourTag().rules().defaultTimer();
            case BattleBox -> games.battleBox().rules().defaultTimer();
            case TNTRun -> games.tntRun().rules().defaultTimer();
            case LaserShowdown -> games.laserShowdown().rules().defaultTimer();
            case SkyWars -> games.skyWars().rules().defaultTimer();
            case FrostHunter -> games.frostHunter().rules().defaultTimer();
            case SkyBlockle -> games.skyBlockle().rules().defaultTimer();
            case TGTTOS -> games.tgttos().rules().defaultTimer();
            case ParkourWarrior -> games.parkourWarrior().rules().defaultTimer();
            case HotyCodyDusky -> games.hotyCodyDusky().rules().defaultTimer();
            case BuildMart -> games.buildMart().rules().defaultTimer();
            case AceRace -> games.aceRace().rules().defaultTimer();
            case RiptideRush -> games.riptideRush().rules().defaultTimer();
            case FrostbiteShowdown -> games.frostbiteShowdown().rules().defaultTimer();
            case FrostbiteConquest -> games.frostbiteConquest().rules().roundLimitSeconds();
            case LaserBox -> games.laserBox().rules().defaultTimer();
            case CraftingFeast -> games.craftingFeast().rules().defaultServiceSeconds();
            case IAmNotARobot -> games.iAmNotARobot().rules().defaultTimer();
            case Dodgebolt -> games.dodgebolt().rules().defaultTimer();
            case DragonEggCarnival -> games.dragonEggCarnival().rules().defaultRoundTimer();
            case SulfurSoccer -> games.sulfurSoccer().rules().regulationSeconds();
        };
    }

    public final ConfiguredLocation capturePoint(Location location) {
        return captureLocation(location);
    }

    public final void writeCoordinate(
            ConfigurationSection section, String path, Location location) {
        if (isTemplateBacked()) LocationConfig.writeLocal(section, path, location);
        else LocationConfig.write(section, path, location);
    }

    public final String runtimeWorldName() {
        return activeRuntimeWorldName == null ? "" : activeRuntimeWorldName;
    }

    @Override
    protected final Location resolveLocation(ConfiguredLocation point) {
        return resolveRuntimeLocation(point);
    }

    public final Location resolveRuntimeLocation(ConfiguredLocation point) {
        if (activeRuntimeWorldName == null || point == null) return super.resolveLocation(point);
        var server = plugin == null ? null : plugin.getServer();
        return runtimeCoordinates(point)
                .resolve(server == null ? org.bukkit.Bukkit::getWorld : server::getWorld);
    }

    protected final ConfiguredLocation runtimeCoordinates(ConfiguredLocation point) {
        if (activeRuntimeWorldName == null) return point;
        return new ConfiguredLocation(
                activeRuntimeWorldName,
                point.x() + gridDeltaX,
                point.y(),
                point.z() + gridDeltaZ,
                point.yaw(),
                point.pitch());
    }

    public final Location runtimePoint(Object raw) {
        return activeRuntimeWorldName == null
                ? LocationConfig.readLocation(raw)
                : resolveRuntimeLocation(
                        raw instanceof ConfiguredLocation point
                                ? point
                                : ConfiguredLocation.read(raw));
    }

    protected final List<ConfiguredLocation> runtimePoints(List<ConfiguredLocation> points) {
        if (points == null || activeRuntimeWorldName == null) return points;
        return points.stream().map(this::runtimeCoordinates).toList();
    }

    public final Vector resolveRuntimeVector(Vector point) {
        return point == null ? null : point.clone().add(new Vector(gridDeltaX, 0, gridDeltaZ));
    }

    public final BlockBox resolveRuntimeBox(BlockBox box) {
        return box.translated(new Vector(gridDeltaX, 0, gridDeltaZ));
    }

    public Vector getCountdownBlockDisappearancePos1() {
        return resolveRuntimeVector(countdownBlockDisappearancePos1);
    }

    public Vector getCountdownBlockDisappearancePos2() {
        return resolveRuntimeVector(countdownBlockDisappearancePos2);
    }

    public List<Location> roundPreloadLocations() {
        return java.util.Arrays.asList(getGameSpawnPoint(), getSpectatorSpawnPoint());
    }

    @Getter(lombok.AccessLevel.NONE)
    private Path mapAssetsDir;

    public final boolean isTemplateBacked() {
        return mapAssetsDir != null;
    }

    public final void initializeActiveTemplate(GameTypeEnum game) {
        var id = new MapTemplateId(game, configName);
        try {
            var store = plugin.getWorldManager().templates();
            var active = store.activeDefinition(id);
            if (!initializeTemplateConfiguration(active.configFile(), active.assetsDir()))
                throw new IOException("Invalid template " + active.configFile());
            // A rename changes registration, never the contents of historical revisions.
            if (store.wasRenamed(id)) setRegistrationName(configName);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public final void setRegistrationName(String name) {
        areaName = name;
        configuration.set("name", name);
    }

    public final void bindRuntimeAssets(Path assets) {
        if (activeRuntimeWorldName == null) throw new IllegalStateException("Not a runtime view");
        mapAssetsDir = assets;
    }

    public final File mapAssetsDir() {
        if (mapAssetsDir != null) return mapAssetsDir.toFile();
        Path base = configurationPath == null ? plugin.getFolder() : configurationPath.getParent();
        return base.resolve(configName).resolve("assets").toFile();
    }

    public final File mapSchematicsDir() {
        return new File(mapAssetsDir(), "schematics");
    }

    public final Path configFile() {
        return configurationPath;
    }

    /** Read a fresh editor or rollback candidate without publishing a second diagnostic. */
    public final void loadTemplateCandidate(Path file, Path assetsDir) throws IOException {
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing template document " + file);
        mapAssetsDir = assetsDir;
        validatingCandidate = true;
        try {
            loadDocument(file, false, null);
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("Invalid template document " + file, invalid);
        } finally {
            validatingCandidate = false;
        }
    }

    public final boolean initializeTemplateConfiguration(Path file, Path assetsDir) {
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
        var previous = configurationPath;
        var assets = mapAssetsDir;
        String snapshot = captureRuntimeConfiguration();
        mapAssetsDir = assetsDir;
        if (initializeDocument(file, false, null)) return true;
        configurationPath = previous;
        mapAssetsDir = assets;
        configuration = null;
        restoreRuntimeConfiguration(snapshot);
        return false;
    }

    public final void restoreTemplateConfiguration(Path file, Path assets, String snapshot) {
        configurationPath = file;
        mapAssetsDir = assets;
        restoreRuntimeConfiguration(snapshot);
    }

    protected final String configName;

    @Setter
    @ConfigOption(path = "name")
    protected String areaName;

    /**
     * In-memory edit sequence. Reloading a world can re-read the same persisted publication number.
     */
    private long prepareEditVersion;

    /** Prepare publication metadata stored explicitly in every current map configuration. */
    @ConfigOption(path = "prepare.published")
    protected Boolean preparePublished;

    @ConfigOption(path = "prepare.dirty")
    protected Boolean prepareDirty;

    @ConfigOption(path = "prepare.revision")
    protected Integer prepareRevision;

    @ConfigOption(path = "prepare.published-at", nullable = true)
    protected Long preparePublishedAt;

    @ConfigOption(path = "prepare.world-built")
    protected Boolean prepareWorldBuilt;

    public BaseGameConfig(@NotNull RuntimePlugin plugin, String configName) {
        super(plugin);
        this.configName = configName;
    }

    /** Prepare fills in blank coordinates and game-specific settings before publication. */
    @Override
    protected final boolean allowsMissingOption(YamlConfiguration document, Field field) {
        return Boolean.FALSE.equals(document.get("prepare.published"))
                && (field.getType() == Vector.class
                        || field.getType() == ConfiguredLocation.class
                        || (field.getGenericType()
                                        instanceof java.lang.reflect.ParameterizedType list
                                && list.getRawType() == List.class
                                && (list.getActualTypeArguments()[0] == ConfiguredLocation.class
                                        || list.getActualTypeArguments()[0] == Vector.class))
                        || draftOption(field.getAnnotation(ConfigOption.class).path()));
    }

    protected boolean draftOption(String path) {
        return false;
    }

    /** Reloads this live map config atomically while leaving its world and listeners untouched. */
    public boolean reloadConfigurationChecked(Path pluginFolder) {
        if (isTemplateBacked()) {
            String name = areaName;
            if (!initializeTemplateConfiguration(configurationPath, mapAssetsDir)) return false;
            setRegistrationName(name);
            return true;
        }
        String previous = captureRuntimeConfiguration();
        if (super.initializeConfigurationChecked(pluginFolder)) return true;
        if (previous != null) restoreRuntimeConfiguration(previous);
        return false;
    }

    @Override
    public String getFileName() {
        return getFolderName() + getConfigName() + ".yml";
    }

    /** Game-specific participant spawn, before spectator fallback and world binding. */
    protected @Nullable Location configuredPlayerSpawn() {
        return null;
    }

    public @Nullable Location getGameSpawnPoint() {
        return GameSpawnResolver.resolve(this);
    }

    /**
     * Spawn point of the optional rule-introduction phase: players gather here for the configured
     * rules broadcast, then move to the normal preparation spawn. When empty, the spectator spawn
     * is used.
     */
    @ConfigOption(path = "spawns.introduction", nullable = true)
    protected ConfiguredLocation introductionSpawnPoint;

    public Location getIntroductionSpawnPoint() {
        return resolveLocation(introductionSpawnPoint);
    }

    /** Per-map movement mode used only during the optional rule-introduction phase. */
    @ConfigOption(path = "spawns.introduction-game-mode", nullable = true)
    protected String introductionGameModeName = "ADVENTURE";

    /**
     * Optional cuboid removed during the opening countdown. The coordinates are block-inclusive
     * WorldEdit endpoints in this map's world; replica-based games translate them per copy at
     * runtime.
     */
    private Vector countdownBlockDisappearancePos1;

    private Vector countdownBlockDisappearancePos2;

    /** RANDOM, DOOR_EAST_WEST, DOOR_NORTH_SOUTH, DOOR_VERTICAL or DIRECT. */
    private String countdownBlockDisappearanceMode = "RANDOM";

    public void setIntroductionSpawnPoint(Location introductionSpawnPoint) {
        this.introductionSpawnPoint = captureLocation(introductionSpawnPoint);
    }

    public GameMode getIntroductionGameMode() {
        return SpectatorStateService.introductionMode(
                "SPECTATOR".equalsIgnoreCase(introductionGameModeName));
    }

    public void setIntroductionGameMode(GameMode gameMode) {
        introductionGameModeName =
                SpectatorStateService.isSpectatorMode(gameMode) ? "SPECTATOR" : "ADVENTURE";
    }

    public void setCountdownBlockDisappearanceBounds(Vector pos1, Vector pos2) {
        countdownBlockDisappearancePos1 = pos1 == null ? null : pos1.clone();
        countdownBlockDisappearancePos2 = pos2 == null ? null : pos2.clone();
    }

    public void clearCountdownBlockDisappearanceBounds() {
        setCountdownBlockDisappearanceBounds(null, null);
    }

    public boolean hasCountdownBlockDisappearance() {
        return getCountdownBlockDisappearancePos1() != null
                && getCountdownBlockDisappearancePos2() != null;
    }

    public void setCountdownBlockDisappearanceMode(String mode) {
        countdownBlockDisappearanceMode = mode == null ? "RANDOM" : mode;
    }

    public abstract String getFolderName();

    public abstract Vector getAreaPos1();

    public abstract Vector getAreaPos2();

    public abstract Location getSpectatorSpawnPoint();

    public abstract void setSpectatorSpawnPoint(Location location);

    public boolean isPreparePublished() {
        return Boolean.TRUE.equals(preparePublished);
    }

    public boolean isPrepareDirty() {
        return Boolean.TRUE.equals(prepareDirty);
    }

    public boolean isPrepareReady() {
        return isPreparePublished() && !isPrepareDirty() && rejectedSettings.isEmpty();
    }

    /** Create the complete draft once, before the manager registers any runtime instances. */
    public final boolean createTemplateDraft(Path file, Path assetsDir) {
        if (this instanceof WorldGameConfig) return false;
        mapAssetsDir = assetsDir;
        if (!initializeDocument(file, true, null)) return false;
        areaName = configName;
        preparePublished = false;
        prepareWorldBuilt = false;
        prepareRevision = 0;
        preparePublishedAt = null;
        recordPrepareEdit();
        configureDraft();
        return saveOptions(false);
    }

    protected void configureDraft() {}

    /**
     * Any guided edit invalidates the last published revision until the admin validates and
     * publishes.
     */
    public boolean markPrepareDirty() {
        recordPrepareEdit();
        return saveOptions();
    }

    /** Also used by editors which persist a larger transaction themselves. */
    protected final void recordPrepareEdit() {
        prepareEditVersion++;
        prepareDirty = true;
    }

    /** Reflect an exact revision assigned by the store without writing into a published file. */
    public final void acceptPublication(int revision, long timestamp) {
        preparePublished = true;
        prepareDirty = false;
        prepareRevision = revision;
        preparePublishedAt = timestamp;
        configuration.set("prepare.published", true);
        configuration.set("prepare.dirty", false);
        configuration.set("prepare.revision", revision);
        configuration.set("prepare.published-at", timestamp);
    }

    public boolean markPreparePublished() {
        var published = preparePublished;
        var revision = prepareRevision;
        var timestamp = preparePublishedAt;
        preparePublished = true;
        prepareDirty = false;
        prepareRevision = (revision == null ? 0 : revision) + 1;
        preparePublishedAt = System.currentTimeMillis();
        if (saveOptions()) return true;

        // The physical snapshot may have changed. Do not expose it to admission on a failed commit.
        preparePublished = published;
        prepareDirty = true;
        prepareRevision = revision;
        preparePublishedAt = timestamp;
        if (configuration != null) {
            configuration.set("prepare.published", published);
            configuration.set("prepare.dirty", true);
            configuration.set("prepare.revision", revision);
            configuration.set("prepare.published-at", timestamp);
        }
        return false;
    }

    public boolean isPrepareWorldBuilt() {
        return Boolean.TRUE.equals(prepareWorldBuilt);
    }

    public boolean markPrepareWorldBuilt() {
        prepareWorldBuilt = true;
        return markPrepareDirty();
    }

    public FormalCapacity formalCapacity(int selectedArenas) {
        return FormalCapacity.UNLIMITED;
    }

    /** Sparse selections may have a different capacity than the first N arenas. */
    public FormalCapacity formalCapacity(List<Integer> selected) {
        return formalCapacity(selected.size());
    }
}
