package ink.ziip.championshipscore.core.vote;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.database.event.VotePoolDao;
import ink.ziip.championshipscore.core.database.event.VotePoolDaoImpl;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;

/** Database-backed singleton primed before command admission. A missing row inherits the event. */
public final class VotePoolStore {
    private final RuntimePlugin plugin;
    private final DatabaseManager database;
    private final VotePoolDao dao;
    private volatile boolean loaded;
    private volatile VotePoolOverride cached;

    public VotePoolStore(RuntimePlugin plugin) {
        this.plugin = plugin;
        database = plugin.getDatabaseManager();
        dao = database == null ? null : new VotePoolDaoImpl(database::getConnection);
    }

    public static VotePoolStore forPlugin(RuntimePlugin plugin) {
        var shared = plugin.getVotePoolStore();
        return shared == null ? new VotePoolStore(plugin) : shared;
    }

    public static VotePoolOverride configured(RuntimePlugin plugin) {
        var store = plugin.getVotePoolStore();
        var override = store == null ? null : store.load();
        if (override != null) return override;
        var events = plugin.getEventStateStore();
        return VotePoolOverride.fromEvent(events == null ? null : events.load());
    }

    public @Nullable VotePoolOverride load() {
        if (loaded) return cached;
        if (database != null && database.isInitialized()) {
            reloadFromDatabase();
            return cached;
        }
        var file = plugin.paths().votePoolFile().toFile();
        if (!file.isFile()) return null;
        var yaml = YamlConfiguration.loadConfiguration(file);
        return new VotePoolOverride(
                yaml.getBoolean("restricted"),
                yaml.getStringList("games").stream().map(GameTypeEnum::fromCommand).toList());
    }

    public synchronized void reloadFromDatabase() {
        cached = dao.load();
        loaded = true;
    }

    public void saveRestricted(List<GameTypeEnum> games) {
        save(new VotePoolOverride(true, games));
    }

    public void saveAll() {
        save(VotePoolOverride.ALL);
    }

    /** Remove the override, unlike saveAll which explicitly ignores the current event. */
    public void clear() {
        save(null);
    }

    private synchronized void save(@Nullable VotePoolOverride pool) {
        if (database != null && (loaded || database.isInitialized())) {
            if (pool == null) dao.clear();
            else dao.save(pool);
            cached = pool;
            loaded = true;
        } else {
            var file = plugin.paths().votePoolFile();
            try {
                if (pool == null) Files.deleteIfExists(file);
                else {
                    var yaml = new YamlConfiguration();
                    yaml.set("restricted", pool.restricted());
                    yaml.set(
                            "games", pool.games().stream().map(GameTypeEnum::commandName).toList());
                    yaml.save(file.toFile());
                }
            } catch (IOException failure) {
                throw new UncheckedIOException("Unable to store vote pool", failure);
            }
        }
        var redis = plugin.getRedisManager();
        if (redis != null)
            redis.publishDatabaseChange("vote-pool-changed", DatabaseSyncDomain.EVENT);
    }
}
