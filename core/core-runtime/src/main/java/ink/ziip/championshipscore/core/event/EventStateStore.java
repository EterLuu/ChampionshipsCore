package ink.ziip.championshipscore.core.event;

import com.google.gson.Gson;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.MainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.database.event.ActiveEventDao;
import ink.ziip.championshipscore.core.database.event.ActiveEventDaoImpl;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.finale.FinaleOutcome;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

public final class EventStateStore {
    public record ActiveEvent(
            @NotNull String id,
            @NotNull String slug,
            @NotNull String title,
            boolean archived,
            @NotNull List<EventGame> games,
            @NotNull List<Double> roundMultipliers,
            @Nullable FinaleOutcome finale) {
        public ActiveEvent(
                String id,
                String slug,
                String title,
                boolean archived,
                List<EventGame> games,
                List<Double> roundMultipliers) {
            this(id, slug, title, archived, games, roundMultipliers, null);
        }

        public ActiveEvent withFinale(@Nullable FinaleOutcome outcome) {
            return new ActiveEvent(id, slug, title, archived, games, roundMultipliers, outcome);
        }

        public boolean allows(@NotNull GameTypeEnum game) {
            return games.stream().anyMatch(configured -> configured.type() == game);
        }
    }

    public record EventGame(
            @NotNull GameTypeEnum type, @NotNull String variantKey, @NotNull String label) {}

    private final RuntimePlugin plugin;
    private final File file;
    private final DatabaseManager database;
    private final ActiveEventDao dao;
    private volatile boolean loaded;
    private volatile ActiveEvent cached;
    private long finaleVersion;
    private boolean finalePending;

    public static EventStateStore forPlugin(RuntimePlugin plugin) {
        var shared = plugin.getEventStateStore();
        return shared == null ? new EventStateStore(plugin) : shared;
    }

    public EventStateStore(@NotNull RuntimePlugin plugin) {
        this.plugin = plugin;
        this.database = plugin.getDatabaseManager();
        this.dao = database == null ? null : new ActiveEventDaoImpl(database::getConnection);
        this.file = plugin.paths().activeEventFile().toFile();
    }

    public synchronized void save(@NotNull EventTeamImport.Event event) throws IOException {
        if (database != null && (loaded || database.isInitialized())) {
            if (!loaded) reloadFromDatabase();
            var games =
                    event.games().stream()
                            .map(
                                    game ->
                                            new EventGame(
                                                    java.util.Objects.requireNonNull(
                                                            GameTypeEnum.fromCommand(game.key())),
                                                    game.variantKey() == null
                                                            ? ""
                                                            : game.variantKey(),
                                                    game.label()))
                            .toList();
            var current =
                    new ActiveEvent(
                            event.id(),
                            event.slug(),
                            event.title(),
                            false,
                            games,
                            List.copyOf(event.roundMultipliers()),
                            previousFinale(cached, event.id()));
            dao.save(current);
            finaleVersion++;
            finalePending = false;
            cached = current;
            loaded = true;
            publishChange();
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        var outcome = previousFinale(readLegacy(), event.id());
        if (outcome != null) yaml.set("event.finale", new Gson().toJson(outcome));
        yaml.set("event.id", event.id());
        yaml.set("event.slug", event.slug());
        yaml.set("event.title", event.title());
        yaml.set("event.archived", false);
        List<Map<String, Object>> games = new ArrayList<>();
        for (EventTeamImport.Game game : event.games()) {
            Map<String, Object> stored = new LinkedHashMap<>();
            stored.put("key", game.key());
            if (game.variantKey() != null && !game.variantKey().isBlank())
                stored.put("variant-key", game.variantKey());
            stored.put("label", game.label());
            games.add(stored);
        }
        yaml.set("event.games", games);
        yaml.set("event.round-multipliers", event.roundMultipliers());
        yaml.save(file);
    }

    /** The shared store is primed at the database barrier, before command admission. */
    public @Nullable ActiveEvent load() {
        if (loaded) return cached;
        if (database == null || !database.isInitialized()) return readLegacy();
        reloadFromDatabase();
        return cached;
    }

    public synchronized void reloadFromDatabase() {
        var event = dao.load();
        if (!loaded && event == null && file.isFile()) {
            var legacy = readLegacy();
            if (legacy == null) throw new IllegalStateException("Invalid legacy active event");
            if (dao.insertIfAbsent(legacy)) {
                try {
                    Files.move(
                            file.toPath(),
                            file.toPath().resolveSibling(file.getName() + ".migrated"));
                } catch (IOException failure) {
                    throw new UncheckedIOException("Unable to retire legacy active event", failure);
                }
                publishChange();
            }
            event = dao.load();
        }
        if (finalePending && event != null && event.id().equals(cached.id()))
            event = event.withFinale(cached.finale());
        else if (finalePending) {
            finaleVersion++;
            finalePending = false;
        }
        cached = event;
        loaded = true;
    }

    private void publishChange() {
        var redis = plugin.getRedisManager();
        if (redis != null)
            redis.publishDatabaseChange("active-event-changed", DatabaseSyncDomain.EVENT);
    }

    private @Nullable ActiveEvent readLegacy() {
        if (!file.isFile()) return null;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String id = yaml.getString("event.id");
        String slug = yaml.getString("event.slug");
        String title = yaml.getString("event.title");
        if (id == null || slug == null || title == null || slug.isBlank()) return null;
        List<EventGame> games = new ArrayList<>();
        for (Map<?, ?> stored : yaml.getMapList("event.games")) {
            Object rawKey = stored.get("key");
            Object rawLabel = stored.get("label");
            Object rawVariant = stored.get("variant-key");
            if (!(rawKey instanceof String key)
                    || !(rawLabel instanceof String label)
                    || rawVariant != null && !(rawVariant instanceof String)) return null;
            String variantKey = rawVariant instanceof String value ? value : "";
            GameTypeEnum type = GameTypeEnum.fromCommand(key);
            if (type == null) return null;
            games.add(new EventGame(type, variantKey, label));
        }
        List<Double> roundMultipliers = yaml.getDoubleList("event.round-multipliers");
        long finaleGames =
                games.stream().filter(game -> FinaleGameRegistry.isRegistered(game.type())).count();
        if (games.isEmpty()
                || finaleGames > 1
                || !validRoundCount(roundMultipliers, games.size() - finaleGames)
                || roundMultipliers.stream()
                        .anyMatch(value -> !Double.isFinite(value) || value < 0D || value > 100D))
            return null;
        return new ActiveEvent(
                id,
                slug,
                title,
                yaml.getBoolean("event.archived", false),
                List.copyOf(games),
                List.copyOf(roundMultipliers),
                new Gson().fromJson(yaml.getString("event.finale"), FinaleOutcome.class));
    }

    /**
     * The imported games are an unordered pool and multipliers belong to scoring rounds, so an
     * event may play fewer rounds than its pool contains but never more.
     */
    public static boolean validRoundCount(@Nullable List<Double> multipliers, long scoringGames) {
        return multipliers != null && !multipliers.isEmpty() && multipliers.size() <= scoringGames;
    }

    public synchronized boolean markArchived() {
        ActiveEvent active = load();
        return active != null && markArchived(active.id());
    }

    /** A delayed response must never archive a newer tournament. */
    public synchronized boolean markArchived(String expectedId) {
        ActiveEvent active = load();
        if (active == null || !active.id().equals(expectedId)) return false;
        try {
            if (loaded) {
                if (!dao.markArchived(expectedId)) return false;
                cached =
                        new ActiveEvent(
                                active.id(),
                                active.slug(),
                                active.title(),
                                true,
                                active.games(),
                                active.roundMultipliers(),
                                active.finale());
                publishChange();
                return true;
            }
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            yaml.set("event.archived", true);
            yaml.save(file);
            return true;
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger()
                    .log(Level.WARNING, "Unable to persist archived event state", failure);
            return false;
        }
    }

    private static FinaleOutcome previousFinale(ActiveEvent previous, String id) {
        return previous != null && previous.id().equals(id) ? previous.finale() : null;
    }

    public synchronized void clearFinale(GameTypeEnum game) {
        var active = load();
        if (active != null && active.finale() != null && active.finale().game() == game)
            recordFinale(active.id(), null);
    }

    /** Publish immediately. A later replay, undo or import supersedes queued writes. */
    public synchronized void recordFinale(String eventId, @Nullable FinaleOutcome outcome) {
        var active = load();
        if (active == null || !active.id().equals(eventId)) return;
        try {
            if (!loaded) {
                var yaml = YamlConfiguration.loadConfiguration(file);
                yaml.set("event.finale", outcome == null ? null : new Gson().toJson(outcome));
                yaml.save(file);
                return;
            }
            cached = active.withFinale(outcome);
            long version = ++finaleVersion;
            finalePending = true;
            database.execute(() -> persistFinale(version))
                    .whenComplete(
                            (ignored, failure) -> {
                                if (failure != null) finaleFailure(failure);
                            });
        } catch (IOException | RuntimeException error) {
            finaleFailure(error);
        }
    }

    private synchronized void persistFinale(long version) {
        if (version != finaleVersion) return;
        try {
            if (!dao.updateFinale(cached.id(), cached.finale()))
                throw new IllegalStateException("Active event changed before finale write");
            finalePending = false;
            publishChange();
        } catch (RuntimeException failure) {
            finaleFailure(failure);
        }
    }

    private void finaleFailure(Throwable failure) {
        plugin.getLogger().log(Level.SEVERE, "Unable to save finale outcome", failure);
        if (plugin.isEnabled())
            plugin.getServer()
                    .getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                for (var player : plugin.getServer().getOnlinePlayers())
                                    if (player.hasPermission(MainCommand.ADMIN_PERMISSION))
                                        CoreMessages.sendAdminError(
                                                player,
                                                MessageConfig.codeText(
                                                        "event.command.export.finale-save-failed"));
                            });
    }
}
