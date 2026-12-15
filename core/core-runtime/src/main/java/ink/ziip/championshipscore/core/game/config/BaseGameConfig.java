package ink.ziip.championshipscore.core.game.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.template.TemplateConfigNormalizer;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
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
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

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

    @Override
    protected void beforeSaveDocument(YamlConfiguration document) {
        if (isTemplateBacked() || gameType() == GameTypeEnum.Bingo)
            TemplateConfigNormalizer.normalizeMapYaml(gameType(), document, null);
    }

    @Override
    protected void beforeValidateVersion(YamlConfiguration document) {
        if (!(document.get("dont-edit-this.version") instanceof Integer version)
                || version < 1
                || version > TemplateConfigNormalizer.legacyMaxVersion(gameType())
                || !TemplateConfigNormalizer.hasLegacyMapSchema(gameType(), document)) return;
        // Standalone editor documents can still own a physical world during a bind / rollback.
        String binding = isTemplateBacked() ? null : document.getString("world-name");
        TemplateConfigNormalizer.normalizeMapYaml(gameType(), document, null);
        if (binding != null) document.set("world-name", binding);
    }

    /** Test-only generic definitions may omit a game identity. */
    public abstract GameTypeEnum gameType();

    // A bundled track can have its own authored duration. Other tracks inherit games.yml.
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

    public int getTimer() {
        if (timer != null) return timer;
        var games = games();
        return switch (gameType()) {
            case Bingo -> games.bingo().rules().defaultTimer();
            case ParkourTag -> games.parkourTag().rules().defaultTimer();
            case BattleBox -> games.battleBox().rules().defaultTimer();
            case TNTRun -> games.tntRun().rules().defaultTimer();
            case LaserShowdown -> games.laserShowdown().rules().defaultTimer();
            case SkyWars -> games.skyWars().rules().defaultTimer();
            case SkyBlockle -> games.skyBlockle().rules().defaultTimer();
            case TGTTOS -> games.tgttos().rules().defaultTimer();
            case ParkourWarrior -> games.parkourWarrior().rules().defaultTimer();
            case HotyCodyDusky -> games.hotyCodyDusky().rules().defaultTimer();
            case BuildMart -> games.buildMart().rules().defaultTimer();
            case AceRace -> games.aceRace().rules().defaultTimer();
            case RiptideRush -> games.riptideRush().rules().defaultTimer();
            case FrostbiteFrenzy -> games.frostbiteFrenzy().rules().defaultTimer();
            case FrostbiteConquest -> games.frostbiteConquest().rules().roundLimitSeconds();
            case LaserBox -> games.laserBox().rules().defaultTimer();
            case CraftingFeast -> games.craftingFeast().rules().defaultServiceSeconds();
            case IAmNotARobot -> games.iAmNotARobot().rules().defaultTimer();
            case Dodgebolt -> games.dodgebolt().rules().defaultTimer();
            case DragonEggCarnival -> games.dragonEggCarnival().rules().defaultRoundTimer();
            case SulfurSoccer -> games.sulfurSoccer().rules().regulationSeconds();
            case null -> 0;
        };
    }

    public final String serializeCoordinate(Location location) {
        return isTemplateBacked()
                ? LocationConfig.asLocalString(location)
                : LocationConfig.asString(location);
    }

    public final void writeCoordinate(
            ConfigurationSection section, String path, Location location) {
        if (isTemplateBacked()) LocationConfig.writeLocal(section, path, location);
        else LocationConfig.write(section, path, location);
    }

    public final String runtimeWorldName() {
        return activeRuntimeWorldName == null ? getConfiguredWorld() : activeRuntimeWorldName;
    }

    @Override
    protected final Location resolveLocation(ConfiguredLocation point) {
        return resolveRuntimeLocation(point);
    }

    public final Location resolveRuntimeLocation(ConfiguredLocation point) {
        if (activeRuntimeWorldName == null || point == null) return super.resolveLocation(point);
        return runtimeCoordinates(point).resolve(org.bukkit.Bukkit::getWorld);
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
                : resolveRuntimeLocation(ConfiguredLocation.read(raw));
    }

    protected final List<String> runtimePoints(List<String> points) {
        if (points == null || activeRuntimeWorldName == null) return points;
        return points.stream()
                .map(ConfiguredLocation::read)
                .map(this::runtimeCoordinates)
                .map(ConfiguredLocation::asString)
                .toList();
    }

    public final Vector resolveRuntimeVector(Vector point) {
        return point == null ? null : point.clone().add(new Vector(gridDeltaX, 0, gridDeltaZ));
    }

    public final org.bukkit.util.BoundingBox resolveRuntimeBoundingBox(Vector a, Vector b) {
        return org.bukkit.util.BoundingBox.of(resolveRuntimeVector(a), resolveRuntimeVector(b));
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

    public final boolean createTemplateDraft(
            Path file, Path assetsDir, @Nullable String worldName) {
        mapAssetsDir = assetsDir;
        return initializeDocument(file, true, null) && finishDraft(worldName);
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

    /**
     * Rebinds this map definition from one physical world to another. Map worlds contain a mixture
     * of raw Location sections and string-serialized locations, so both representations must move
     * together with the {@code world-name} field.
     *
     * @return whether this configuration owned {@code oldWorldName} and was saved successfully
     */
    public boolean renameWorldReferences(
            @NotNull String oldWorldName, @NotNull World oldWorld, @NotNull World newWorld) {
        if (isTemplateBacked()
                || configuration == null
                || configurationPath == null
                || !oldWorldName.equals(configuration.getString("world-name"))) {
            return false;
        }

        configuration.set("world-name", newWorld.getName());
        rewriteWorldReferences(
                configuration,
                oldWorldName,
                oldWorld.getKey().toString(),
                newWorld.getName(),
                newWorld.getKey().toString());
        try {
            configuration.save(configurationPath.toFile());
            loadFileOptions();
            return true;
        } catch (Exception exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "GameConfig",
                                    MessageConfig.codeText(
                                            "base-game-config.rename-world-references-1"),
                                    MessageConfig.codeText(
                                            "base-game-config.rename-world-references-2",
                                            getFileName(),
                                            oldWorldName,
                                            newWorld.getName())),
                            exception);
            return false;
        }
    }

    /**
     * True when this map's physical world name is configurable rather than derived by game code.
     */
    public boolean ownsNamedWorld(@NotNull String worldName) {
        return configuration != null && worldName.equals(configuration.getString("world-name"));
    }

    /** Stores/reads the physical world binding for map types with a configurable world. */
    public void bindConfiguredWorld(@NotNull String worldName) {
        if (isTemplateBacked()) {
            bindActiveRuntimeWorld(worldName);
            return;
        }
        configuration.set("world-name", worldName);
        for (Field field : getConfigFields()) {
            ConfigOption option = field.getDeclaredAnnotation(ConfigOption.class);
            if (option == null
                    || !"world-name".equals(option.path())
                    || field.getType() != String.class) continue;
            try {
                field.setAccessible(true);
                field.set(this, worldName);
            } catch (IllegalAccessException exception) {
                throw new IllegalStateException(
                        MessageConfig.codeText("base-game-config.bind-configured-world-1"),
                        exception);
            }
        }
    }

    public @NotNull String getConfiguredWorld() {
        return configuration == null ? "" : configuration.getString("world-name", "");
    }

    /** Game-specific participant spawn, before spectator fallback and world binding. */
    protected @Nullable Location configuredPlayerSpawn() {
        return null;
    }

    public @Nullable Location getGameSpawnPoint() {
        return GameSpawnResolver.resolve(this);
    }

    public boolean isWorldBindingPending() {
        return !isTemplateBacked()
                && configuration != null
                && configuration.contains("world-name")
                && configuration.getString("world-name", "").isBlank();
    }

    private static void rewriteWorldReferences(
            @NotNull ConfigurationSection section,
            @NotNull String oldWorldName,
            @NotNull String oldWorldKey,
            @NotNull String newWorldName,
            @NotNull String newWorldKey) {
        for (String key : section.getKeys(false)) {
            Object value = section.get(key);
            if (value instanceof ConfigurationSection child) {
                rewriteWorldReferences(child, oldWorldName, oldWorldKey, newWorldName, newWorldKey);
            } else if ("world".equals(key) && oldWorldName.equals(value)) {
                section.set(key, newWorldName);
            } else if ("world_key".equals(key) && oldWorldKey.equals(value)) {
                section.set(key, newWorldKey);
            } else if (value instanceof List<?> values) {
                List<Object> rewritten = new ArrayList<>(values.size());
                boolean changed = false;
                for (Object entry : values) {
                    Object replacement = entry;
                    if (entry instanceof String string && string.startsWith(oldWorldName + ":")) {
                        replacement = newWorldName + string.substring(oldWorldName.length());
                        changed = true;
                    }
                    rewritten.add(replacement);
                }
                if (changed) section.set(key, rewritten);
            }
        }
    }

    @Override
    protected String defaultWorldName() {
        return getConfiguredWorld();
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
        return "SPECTATOR".equalsIgnoreCase(introductionGameModeName)
                ? GameMode.SPECTATOR
                : GameMode.ADVENTURE;
    }

    public void setIntroductionGameMode(GameMode gameMode) {
        introductionGameModeName = gameMode == GameMode.SPECTATOR ? "SPECTATOR" : "ADVENTURE";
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

    public boolean isPreparePublished() {
        return Boolean.TRUE.equals(preparePublished);
    }

    public boolean isPrepareDirty() {
        return Boolean.TRUE.equals(prepareDirty);
    }

    public boolean isPrepareReady() {
        return isPreparePublished() && !isPrepareDirty();
    }

    /** Create the complete draft once, before the manager registers any runtime instances. */
    public final boolean createDraft(Path pluginFolder, @Nullable String worldName) {
        return initializeNewConfiguration(pluginFolder) && finishDraft(worldName);
    }

    private boolean finishDraft(@Nullable String worldName) {
        areaName = configName;
        if (isTemplateBacked()) configuration.set("world-name", null);
        else if (worldName != null) bindConfiguredWorld(worldName);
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
}
