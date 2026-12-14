package ink.ziip.championshipscore.core.chat;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.database.chat.PublicChatMuteDao;
import ink.ziip.championshipscore.core.database.chat.PublicChatMuteDaoImpl;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Chat reads an immutable snapshot; mutations become visible only after an atomic durable write.
 */
public final class PublicChatMuteStore {
    private final Path file;
    private final RuntimePlugin plugin;
    private PublicChatMuteDao dao;
    private final Clock clock;
    private volatile Map<UUID, PublicChatMute> entries = Map.of();

    public PublicChatMuteStore(Path file, Clock clock) {
        this(null, file, clock);
    }

    public PublicChatMuteStore(RuntimePlugin plugin, Clock clock) {
        this(plugin, plugin.getDataFolder().toPath().resolve("mutes.yml"), clock);
    }

    private PublicChatMuteStore(RuntimePlugin plugin, Path file, Clock clock) {
        this.plugin = plugin;
        this.file = file.toAbsolutePath();
        this.clock = clock;
    }

    public synchronized void load() throws IOException {
        if (dao != null) {
            entries = dao.load();
            return;
        }
        var database = plugin == null ? null : plugin.getDatabaseManager();
        if (database == null || !database.isInitialized()) {
            entries = readLegacy();
            return;
        }
        var storage = new PublicChatMuteDaoImpl(database::getConnection);
        var snapshot = storage.load();
        if (snapshot.isEmpty() && Files.isRegularFile(file)) {
            if (storage.importIfEmpty(readLegacy().values())) {
                Files.move(file, file.resolveSibling(file.getFileName() + ".migrated"));
                publishChange();
            }
            snapshot = storage.load();
        }
        dao = storage;
        entries = snapshot;
    }

    private void publishChange() {
        var redis = plugin.getRedisManager();
        if (redis != null)
            redis.publishDatabaseChange("public-chat-mutes-changed", DatabaseSyncDomain.CHAT_MUTE);
    }

    private Map<UUID, PublicChatMute> readLegacy() throws IOException {
        if (!Files.exists(file)) return Map.of();
        var yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (InvalidConfigurationException error) {
            throw new IOException("Invalid mute file", error);
        }
        var loaded = new LinkedHashMap<UUID, PublicChatMute>();
        ConfigurationSection root = yaml.getConfigurationSection("mutes");
        if (yaml.contains("mutes") && root == null) throw new IOException("Invalid mutes section");
        if (root != null)
            for (String key : root.getKeys(false)) {
                try {
                    ConfigurationSection row = root.getConfigurationSection(key);
                    if (row == null) throw new IllegalArgumentException("invalid mute entry");
                    var mute =
                            new PublicChatMute(
                                    UUID.fromString(key),
                                    row.getString("name"),
                                    row.getString("reason"),
                                    row.getString("actor"),
                                    number(row, "created-at"),
                                    number(row, "expires-at"));
                    if (mute.activeAt(clock.millis())) loaded.put(mute.playerId(), mute);
                } catch (RuntimeException error) {
                    throw new IOException("Invalid mute entry: " + key, error);
                }
            }
        return Map.copyOf(loaded);
    }

    public PublicChatMute activeMute(UUID playerId) {
        PublicChatMute mute = entries.get(playerId);
        return mute != null && mute.activeAt(clock.millis()) ? mute : null;
    }

    public List<PublicChatMute> activeMutes() {
        long now = clock.millis();
        return entries.values().stream().filter(mute -> mute.activeAt(now)).toList();
    }

    public synchronized PublicChatMute mute(
            UUID playerId, String playerName, long durationMillis, String reason, String actor)
            throws IOException {
        if (durationMillis < 0) throw new IllegalArgumentException("negative duration");
        if (plugin != null && dao == null) load();
        long now = clock.millis();
        long expiry = durationMillis == 0 ? 0 : Math.addExact(now, durationMillis);
        var mute = new PublicChatMute(playerId, playerName, reason, actor, now, expiry);
        var changed = activeEntries();
        changed.put(playerId, mute);
        if (dao == null) persist(changed);
        else {
            dao.save(mute);
            entries = Map.copyOf(changed);
            publishChange();
        }
        return mute;
    }

    public synchronized boolean unmute(UUID playerId) throws IOException {
        if (plugin != null && dao == null) load();
        if (activeMute(playerId) == null) return false;
        var changed = activeEntries();
        changed.remove(playerId);
        if (dao == null) persist(changed);
        else {
            boolean deleted = dao.delete(playerId);
            entries = Map.copyOf(changed);
            if (deleted) publishChange();
            return deleted;
        }
        return true;
    }

    private LinkedHashMap<UUID, PublicChatMute> activeEntries() {
        var active = new LinkedHashMap<UUID, PublicChatMute>();
        activeMutes().forEach(mute -> active.put(mute.playerId(), mute));
        return active;
    }

    private void persist(Map<UUID, PublicChatMute> changed) throws IOException {
        var yaml = new YamlConfiguration();
        yaml.createSection("mutes");
        changed.forEach(
                (id, mute) -> {
                    String path = "mutes." + id + ".";
                    yaml.set(path + "name", mute.playerName());
                    yaml.set(path + "reason", mute.reason());
                    yaml.set(path + "actor", mute.actor());
                    yaml.set(path + "created-at", mute.createdAt());
                    yaml.set(path + "expires-at", mute.expiresAt());
                });
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path temporary =
                parent == null
                        ? Files.createTempFile(".mutes-", ".yml")
                        : Files.createTempFile(parent, ".mutes-", ".yml");
        try {
            Files.writeString(temporary, yaml.saveToString(), StandardCharsets.UTF_8);
            try {
                Files.move(
                        temporary,
                        file,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
            entries = Map.copyOf(changed);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static long number(ConfigurationSection row, String key) {
        Object value = row.get(key);
        if (!(value instanceof Long) && !(value instanceof Integer))
            throw new IllegalArgumentException("invalid or missing " + key);
        return ((Number) value).longValue();
    }
}
