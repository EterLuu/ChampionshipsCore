package ink.ziip.championshipscore.core.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import org.bukkit.Location;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

@RequiredArgsConstructor
public abstract class BaseConfigurationFile {
    @NotNull protected final RuntimePlugin plugin;
    @Getter protected YamlConfiguration configuration;
    protected Path configurationPath;
    // True while loading the bundled resource template (see loadDefaultOptions); null placeholders
    // in
    // the template are expected, so "missing field" warnings are suppressed until the real file
    // loads.
    protected boolean loadingDefaults = false;

    private YamlConfiguration bundledDefaults;

    protected final YamlConfiguration bundledDefaults() {
        return bundledDefaults;
    }

    private final Map<Field, Object> initialFieldValues = new LinkedHashMap<>();

    /** Annotated fields of this configuration, including inherited map options. */
    protected final List<Field> getConfigFields() {
        return ink.ziip.championshipscore.core.config.ConfigurationFields.of(getClass());
    }

    /** Loads the bundled template and the configuration stored below the plugin folder. */
    public void initializeConfiguration(Path pluginFolder) {
        if (!initializeConfigurationChecked(pluginFolder))
            throw new IllegalStateException(
                    "Configuration initialization failed: " + getFileName());
    }

    /** Same initialization contract with an explicit success result for atomic runtime reloads. */
    public boolean initializeConfigurationChecked(Path pluginFolder) {
        return initializeDocument(pluginFolder.resolve(getFileName()), false, pluginFolder);
    }

    /** Parse the bundled document without exposing a half-created map on disk. */
    protected final boolean initializeNewConfiguration(Path pluginFolder) {
        return initializeDocument(pluginFolder.resolve(getFileName()), true, null);
    }

    protected final boolean initializeDocument(Path file, boolean create, Path defaultsRoot) {
        try {
            configurationPath = file;
            if (create && !Files.notExists(configurationPath)) return false;
            loadDefaultOptions();
            configuration = new YamlConfiguration();
            configuration.options().indent(2);
            if (create) configuration.loadFromString(bundledDefaults.saveToString());
            else
                configuration.load(
                        (defaultsRoot == null ? file : saveDefaultConfigurationFile(defaultsRoot))
                                .toFile());
            checkDocumentVersion(configuration);
            beforeLoadFileOptions();
            loadFileOptions();
            return true;
        } catch (Exception exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "Config",
                                    MessageConfig.logText(
                                            "logs.server.configuration.initialize-configuration-checked-1"),
                                    MessageConfig.logText(
                                            "logs.server.configuration.initialize-configuration-checked-2",
                                            getFileName())),
                            exception);
            return false;
        }
    }

    /** Captures the effective runtime document so a multi-file reload can roll back atomically. */
    public String captureRuntimeConfiguration() {
        return configuration == null ? null : configuration.saveToString();
    }

    /** Persists the current parsed document, including custom sections not backed by fields. */
    public void saveRuntimeConfiguration() throws IOException {
        if (configuration == null || configurationPath == null) {
            throw new IOException("Configuration is not initialized: " + getFileName());
        }
        saveAtomically(configuration, true);
    }

    /** Restores both the parsed document and any static/custom runtime fields backed by it. */
    public void restoreRuntimeConfiguration(String snapshot) {
        if (snapshot == null) return;
        try {
            YamlConfiguration restored = new YamlConfiguration();
            restored.options().indent(2);
            restored.loadFromString(snapshot);
            checkDocumentVersion(restored);
            configuration = restored;
            beforeLoadFileOptions();
            loadFileOptions();
        } catch (InvalidConfigurationException exception) {
            throw new IllegalStateException(
                    "Unable to restore runtime configuration " + getFileName(), exception);
        }
    }

    /**
     * Check if configuration file exists
     *
     * @return true if exists
     */
    public boolean exists() {
        return configuration != null;
    }

    /**
     * Save default configuration file to path folder, if not exists, and return the path
     *
     * @param path the file path
     * @return the path of the current configuration file
     */
    public Path saveDefaultConfigurationFile(@NotNull Path path) {
        Path target = path.resolve(getFileName());
        seedResource(plugin, getResourceName(), target);
        return target;
    }

    public static void seedResource(RuntimePlugin plugin, String resource, Path target) {
        if (Files.exists(target)) return;
        try (InputStream stream = plugin.getResource(resource)) {
            if (stream == null) throw new IOException("Missing bundled resource: " + resource);
            Files.createDirectories(target.getParent());
            Files.copy(stream, target);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create " + target, e);
        }
    }

    /** True only after the complete document has replaced the previous file. */
    public boolean saveOptions() {
        return saveOptions(true);
    }

    @SuppressWarnings("unchecked")
    protected final boolean saveOptions(boolean replace) {
        try {
            saveCustomOptions();

            for (Field field : getConfigFields()) {
                ConfigOption option = field.getAnnotation(ConfigOption.class);
                if (field.getType() == ConfiguredLocation.class) {
                    LocationConfig.writeCoordinates(
                            configuration, option.path(), (ConfiguredLocation) field.get(this));
                } else if (field.getType() == Vector.class) {
                    VectorConfig.write(configuration, option.path(), (Vector) field.get(this));
                } else if (field.getGenericType() instanceof ParameterizedType list
                        && list.getRawType() == List.class
                        && list.getActualTypeArguments()[0] == ConfiguredLocation.class) {
                    LocationConfig.writeList(
                            configuration,
                            option.path(),
                            (List<ConfiguredLocation>) field.get(this));
                } else if (field.getGenericType() instanceof ParameterizedType type
                        && type.getRawType() == List.class
                        && type.getActualTypeArguments()[0] == Vector.class) {
                    VectorConfig.writeList(
                            configuration, option.path(), (List<Vector>) field.get(this));
                } else {
                    Object value = field.get(this);
                    if (value instanceof String text && translatesLegacyColors(option.path()))
                        value = configuredText(option.path(), text);
                    configuration.set(option.path(), value);
                }
            }

            saveAtomically(configuration, replace);
            return true;
        } catch (Exception exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "Config",
                                    MessageConfig.logText(
                                            "logs.server.configuration.save-options-1"),
                                    MessageConfig.logText(
                                            "logs.server.configuration.save-options-2",
                                            getFileName())),
                            exception);
            return false;
        }
    }

    private String configuredText(String path, String text) {
        // Preserve the operator's spelling (including hex case) when the display text is unchanged.
        if (configuration.get(path) instanceof String raw
                && !raw.contains("§")
                && LegacyText.translateColorCodes(raw).equals(text)) return raw;
        return LegacyText.untranslateColorCodes(text);
    }

    /** Save custom options for sub classes */
    protected void saveCustomOptions() {}

    /** Writes a complete configuration beside the target before replacing it. */
    final void saveAtomically(@NotNull YamlConfiguration document, boolean replace)
            throws IOException {
        Path target = configurationPath;
        Path parent = target.toAbsolutePath().getParent();
        if (parent == null) throw new IOException("Configuration has no parent: " + target);
        Files.createDirectories(parent);
        Path temporary =
                Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
        boolean moved = false;
        try {
            beforeSaveDocument(document);
            document.save(temporary.toFile());
            if (!replace) {
                Files.move(temporary, target);
                moved = true;
                return;
            }
            try {
                Files.move(
                        temporary,
                        target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) Files.deleteIfExists(temporary);
        }
    }

    /** Load default config options from the resource folder */
    public void loadDefaultOptions() {
        try (InputStream stream = plugin.getResource(getResourceName())) {
            if (stream == null)
                throw new IOException("Missing bundled resource: " + getResourceName());
            var defaults = new YamlConfiguration();
            defaults.loadFromString(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            bundledDefaults = defaults;
            loadingDefaults = true;
            try {
                loadFromConfiguration(defaults);
                loadCustomDefaultOptions();
            } finally {
                loadingDefaults = false;
            }
        } catch (InvalidConfigurationException | IOException exception) {
            throw new IllegalStateException(
                    "Cannot load bundled configuration: " + getResourceName(), exception);
        }
    }

    /** Load custom default options */
    protected void loadCustomDefaultOptions() {}

    /** Load config options from the already initialized configuration file */
    public void loadFileOptions() {
        loadFromConfiguration(configuration);

        loadCustomFileOptions();
    }

    /** Load custom config options */
    protected void loadCustomFileOptions() {}

    /**
     * Operational settings and map identifiers are literal unless explicitly marked for display.
     */
    protected boolean translatesLegacyColors(String path) {
        return false;
    }

    public void loadFromConfiguration(@NotNull YamlConfiguration document) {
        publishValues(readValues(document));
    }

    /** Some document states deliberately omit values that are mandatory in the finished file. */
    protected boolean allowsMissingOption(YamlConfiguration document, Field field) {
        return false;
    }

    protected boolean useBundledDefault(String path) {
        return true;
    }

    protected final Map<Field, Object> readValues(YamlConfiguration document) {
        return readValues(document, RichMessageFormat.active());
    }

    protected final Map<Field, Object> readValues(
            YamlConfiguration document, RichMessageFormat format) {
        var values = new LinkedHashMap<Field, Object>();
        for (Field field : getConfigFields()) {
            ConfigOption option = field.getAnnotation(ConfigOption.class);
            try {
                if (!initialFieldValues.containsKey(field))
                    initialFieldValues.put(field, field.get(this));
                YamlConfiguration source = document;
                if (!document.isSet(option.path())
                        && !loadingDefaults
                        && bundledDefaults != null
                        && useBundledDefault(option.path())) {
                    source = bundledDefaults;
                }
                boolean persisted = source.isSet(option.path());
                Object value =
                        persisted
                                ? ConfigurationValueReader.read(source, option.path(), field)
                                : initialFieldValues.get(field);
                if (value instanceof String text && translatesLegacyColors(option.path()))
                    value = LegacyText.translateColorCodes(text, format);
                if (value != null && !ConfigurationValueReader.accepts(field.getType(), value)) {
                    throw new IllegalArgumentException(
                            "Expected " + field.getType().getSimpleName());
                }
                if (value == null && field.getType().isPrimitive()) {
                    throw new IllegalArgumentException(
                            "Primitive configuration value cannot be null");
                }
                if (value == null
                        && !loadingDefaults
                        && !option.nullable()
                        && (persisted || !allowsMissingOption(document, field))) {
                    plugin.getLogger()
                            .log(
                                    Level.SEVERE,
                                    LogText.formatModuleLog(
                                            "Config",
                                            MessageConfig.logText(
                                                    "logs.server.configuration.initialize-configuration-checked-1"),
                                            MessageConfig.logText(
                                                    "logs.server.configuration.load-from-configuration-1",
                                                    getFileName(),
                                                    option.path())));
                }
                values.put(field, value);
            } catch (ReflectiveOperationException | IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                        "Cannot load " + getFileName() + " at " + option.path(), exception);
            }
        }
        return values;
    }

    protected final void publishValues(Map<Field, Object> values) {
        for (var entry : values.entrySet()) {
            try {
                entry.getKey().set(this, entry.getValue());
            } catch (IllegalAccessException exception) {
                throw new IllegalStateException(
                        "Cannot assign configuration: " + entry.getKey().getName(), exception);
            }
        }
    }

    protected void beforeSaveDocument(YamlConfiguration document) {}

    /** Apply supported version steps in memory before both initial load and snapshot restore. */
    protected void beforeValidateVersion(YamlConfiguration document) {}

    private void checkDocumentVersion(YamlConfiguration document) {
        beforeValidateVersion(document);
        validateVersion(
                document.get("dont-edit-this.version") instanceof Integer version ? version : -1,
                getLatestVersion(),
                getFileName());
    }

    protected void beforeLoadFileOptions() {}

    protected boolean storesWorldInCoordinates() {
        return true;
    }

    protected String defaultWorldName() {
        return null;
    }

    protected Location resolveLocation(ConfiguredLocation coordinates) {
        if (coordinates == null) return null;
        String name = coordinates.world() == null ? defaultWorldName() : coordinates.world();
        var world =
                name == null || name.isBlank()
                        ? null
                        : LocationConfig.resolveWorld(plugin.getServer(), name);
        return new Location(
                world,
                coordinates.x(),
                coordinates.y(),
                coordinates.z(),
                coordinates.yaw(),
                coordinates.pitch());
    }

    protected final ConfiguredLocation captureLocation(Location location) {
        return storesWorldInCoordinates()
                ? LocationConfig.capture(location, defaultWorldName())
                : LocationConfig.captureLocal(location);
    }

    public static void validateVersion(int actual, int expected, String fileName) {
        if (actual != expected)
            throw new IllegalArgumentException(
                    MessageConfig.logText(
                            "logs.server.configuration.validate-version-1",
                            fileName,
                            actual,
                            expected));
    }

    /**
     * Get the configuration file name
     *
     * @return the configuration file name
     */
    public abstract String getFileName();

    /**
     * Get the configuration file path
     *
     * @return the configuration resource name
     */
    public abstract String getResourceName();

    /**
     * Get latest version of the configuration
     *
     * @return the latest configuration version
     */
    public abstract int getLatestVersion();
}
