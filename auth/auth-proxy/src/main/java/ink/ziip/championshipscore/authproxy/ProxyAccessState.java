package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.auth.AuthIdentity;
import ink.ziip.championshipscore.auth.BotLoginPolicy;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Durable admission snapshot used when cc-web is temporarily unreachable. */
final class ProxyAccessState implements AutoCloseable {
    private static final String CURSOR_KEY = "ban-event-cursor";
    private static final String MAINTENANCE_KEY = "maintenance";
    private static final String SNAPSHOT_INITIALIZED_KEY = "access-snapshot-initialized";
    private static final String PROFILE_PREFIX = "profile.";
    private static final String BAN_PREFIX = "ban.";
    private static final Set<String> CACHEABLE_PROFILE_STATUSES =
            Set.of("ALLOWED", "UNBOUND", "REVOKED");

    // One map entry publishes a profile and its ban together. Only live logins update
    // individual entries. Snapshot and outbox transitions swap the entire state.
    private record Entry(CachedProfile profile, CachedBan ban) {
        static final Entry EMPTY = new Entry(null, null);
    }

    private record State(
            String cursor, boolean initialized, boolean maintenance, Map<String, Entry> entries) {}

    private final File file;
    private final Object mutations = new Object();
    private final Object disk = new Object();
    private final ScheduledExecutorService writer =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name("cc-auth-proxy-state-writer").factory());
    private final long delayMillis;
    private volatile State state;
    private final Map<String, Long> generations = new HashMap<>();
    private long revision;
    private long snapshotGeneration;
    private long maintenanceGeneration;
    private ScheduledFuture<?> pending;
    private boolean dirty;
    private boolean closed;

    ProxyAccessState(File file) {
        this(file, 250);
    }

    ProxyAccessState(File file, long delayMillis) {
        this.file = file;
        this.delayMillis = delayMillis;
        state = load();
    }

    boolean initialized() {
        State current = state;
        return current.initialized && current.cursor != null;
    }

    String cursor() {
        String cursor = state.cursor;
        if (cursor == null)
            throw new IllegalStateException("Proxy access state has not been initialized");
        return cursor;
    }

    ProxyIdentityClient.LoginProfile cachedProfile(
            String username, Duration maxStale, Instant now) {
        String key = AuthIdentity.normalizeUsername(username);
        State current = state;
        if (current.maintenance) return profile("MAINTENANCE", null, null, null);
        Entry entry = current.entries.getOrDefault(key, Entry.EMPTY);
        CachedBan ban = entry.ban;
        if (ban != null && isActive(ban.expiresAt(), now)) {
            return profile("BANNED", null, ban.reason(), ban.expiresAt());
        }
        CachedProfile cached = entry.profile;
        if (cached == null || isStale(cached.updatedAt(), maxStale, now)) return null;
        return profile(
                cached.status(), cached.uuid(), null, null, cached.bot(), cached.allowedCidrs());
    }

    ProxyIdentityClient.LoginProfile offlineProfile(
            String username, Duration maxStale, BotLoginPolicy policy) {
        synchronized (mutations) {
            ensureOpen();
            var cached = cachedProfile(username, maxStale, Instant.now());
            if (cached == null || Boolean.TRUE.equals(cached.bot) || policy.isBot(username))
                return null;
            return cached;
        }
    }

    record Generation(long account, long maintenance) {}

    Generation generation(String username) {
        synchronized (mutations) {
            String key = AuthIdentity.normalizeUsername(username);
            return new Generation(
                    generations.getOrDefault(key, snapshotGeneration), maintenanceGeneration);
        }
    }

    boolean acceptLookup(
            String username,
            Generation started,
            ProxyIdentityClient.LoginProfile live,
            boolean cacheEnabled) {
        synchronized (mutations) {
            ensureOpen();
            if (!started.equals(generation(username))) return false;
            if (cacheEnabled) recordLiveProfile(username, live, Instant.now());
            return true;
        }
    }

    void recordLiveProfile(String username, ProxyIdentityClient.LoginProfile live, Instant now) {
        String key = AuthIdentity.normalizeUsername(username);
        String status = requireStatus(live.status);
        synchronized (mutations) {
            ensureOpen();
            boolean maintenance = "MAINTENANCE".equals(status);
            if (!maintenance) {
                applyProfile(
                        state.entries,
                        key,
                        status,
                        live.uuid,
                        live.bot,
                        live.allowedCidrs,
                        live.reason,
                        live.expiresAt,
                        now.toEpochMilli());
            }
            if (maintenance != state.maintenance) {
                maintenanceGeneration = ++revision;
                state = new State(state.cursor, state.initialized, maintenance, state.entries);
            }
            generations.put(key, ++revision);
            dirty = true;
            scheduleWrite();
        }
    }

    private void scheduleWrite() {
        if (pending == null)
            pending = writer.schedule(this::writePending, delayMillis, TimeUnit.MILLISECONDS);
    }

    private void writePending() {
        synchronized (disk) {
            State snapshot;
            synchronized (mutations) {
                pending = null;
                if (closed || !dirty) return;
                snapshot =
                        new State(
                                state.cursor,
                                state.initialized,
                                state.maintenance,
                                Map.copyOf(state.entries));
                dirty = false;
            }
            try {
                save(snapshot);
            } catch (IOException failure) {
                synchronized (mutations) {
                    dirty = true;
                }
                Logger.getLogger(ProxyAccessState.class.getName())
                        .log(Level.WARNING, "Could not flush proxy login cache", failure);
            }
        }
    }

    void replaceSnapshot(ProxyIdentityClient.ProxyBanSnapshot snapshot, Instant now)
            throws IOException {
        if (snapshot == null || snapshot.maintenance == null || snapshot.bans == null)
            throw new IllegalStateException("Bridge proxy access snapshot is incomplete");
        String nextCursor = requireCursor(snapshot.nextCursor);
        update(
                null,
                current -> {
                    Map<String, Entry> entries = new ConcurrentHashMap<>();
                    if (snapshot.profiles == null) {
                        current.entries.forEach(
                                (key, entry) -> {
                                    if (entry.profile != null)
                                        entries.put(key, new Entry(entry.profile, null));
                                });
                    } else {
                        parseProfiles(snapshot.profiles, now.toEpochMilli())
                                .forEach(
                                        (key, profile) ->
                                                entries.put(key, new Entry(profile, null)));
                    }
                    parseBans(snapshot.bans).forEach((key, ban) -> setBan(entries, key, ban));
                    return new State(nextCursor, true, snapshot.maintenance, entries);
                });
    }

    /** Keep the offline fallback while fetching a replacement snapshot. */
    void requireSnapshot() throws IOException {
        update(null, current -> new State(null, false, current.maintenance, current.entries));
    }

    void applyChanges(ProxyIdentityClient.ProxyChangeBatch batch, Instant now) throws IOException {
        if (batch == null || batch.maintenance == null || batch.changes == null)
            throw new IllegalStateException("Bridge proxy change batch is incomplete");
        String nextCursor = requireCursor(batch.nextCursor);
        Set<String> changed = new java.util.HashSet<>();
        update(
                changed,
                current -> {
                    if (batch.changes.isEmpty()
                            && nextCursor.equals(current.cursor)
                            && current.maintenance == batch.maintenance) return current;
                    Map<String, Entry> entries = new ConcurrentHashMap<>(current.entries);
                    for (ProxyIdentityClient.ProxyChange change : batch.changes) {
                        if (change == null)
                            throw new IllegalArgumentException("Null change in bridge batch");
                        String key = AuthIdentity.normalizeUsername(change.authmeUsername);
                        changed.add(key);
                        if (change.previousUsername != null && !change.previousUsername.isBlank()) {
                            String previous =
                                    AuthIdentity.normalizeUsername(change.previousUsername);
                            changed.add(previous);
                            entries.remove(previous);
                        }
                        String status = change.effectiveStatus();
                        if (change.status != null
                                || "REVOKED".equals(status)
                                || "UNBOUND".equals(status)
                                || "BANNED".equals(status)) {
                            applyProfile(
                                    entries,
                                    key,
                                    requireStatus(status),
                                    change.uuid,
                                    change.bot,
                                    change.allowedCidrs,
                                    change.reason,
                                    change.expiresAt,
                                    now.toEpochMilli());
                        } else if ("UNBANNED".equals(change.operation)) {
                            setBan(entries, key, null);
                        }
                    }
                    return new State(nextCursor, current.initialized, batch.maintenance, entries);
                });
    }

    private void update(Set<String> changed, java.util.function.UnaryOperator<State> transition)
            throws IOException {
        synchronized (disk) {
            synchronized (mutations) {
                ensureOpen();
                State next = transition.apply(state);
                if (next == state && !dirty) return;
                save(next);
                // Publish the fence and the durable transition under the same lock.
                if (next.maintenance != state.maintenance) maintenanceGeneration = ++revision;
                if (changed == null) {
                    snapshotGeneration = ++revision;
                    generations.clear();
                } else {
                    changed.forEach(key -> generations.put(key, ++revision));
                }
                state = next;
                dirty = false;
            }
        }
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Proxy access state is closed");
    }

    @Override
    public void close() throws IOException {
        synchronized (disk) {
            synchronized (mutations) {
                closed = true;
                if (pending != null) pending.cancel(false);
                writer.shutdown();
                if (dirty) {
                    save(state);
                    dirty = false;
                }
            }
        }
    }

    private static Map<String, CachedProfile> parseProfiles(
            List<ProxyIdentityClient.LoginProfile> source, long updatedAt) {
        Map<String, CachedProfile> parsed = new HashMap<>();
        for (ProxyIdentityClient.LoginProfile profile : source) {
            if (profile == null)
                throw new IllegalArgumentException("Null profile in bridge snapshot");
            String key = AuthIdentity.normalizeUsername(profile.username);
            String status = requireStatus(profile.status);
            if (!CACHEABLE_PROFILE_STATUSES.contains(status)) {
                throw new IllegalArgumentException("Unsupported profile status in bridge snapshot");
            }
            String uuid = validateUuid(status, profile.uuid);
            if (parsed.put(
                            key,
                            new CachedProfile(
                                    status,
                                    uuid,
                                    profile.bot,
                                    copyCidrs(profile.allowedCidrs),
                                    updatedAt))
                    != null) {
                throw new IllegalArgumentException("Duplicate profile in bridge snapshot");
            }
        }
        return parsed;
    }

    private static Map<String, CachedBan> parseBans(List<ProxyIdentityClient.ProxyBan> source) {
        Map<String, CachedBan> parsed = new HashMap<>();
        for (ProxyIdentityClient.ProxyBan ban : source) {
            if (ban == null) throw new IllegalArgumentException("Null ban in bridge snapshot");
            String key = AuthIdentity.normalizeUsername(ban.username);
            validateExpiry(ban.expiresAt);
            if (parsed.put(key, new CachedBan(valueOrEmpty(ban.reason), blankToNull(ban.expiresAt)))
                    != null) {
                throw new IllegalArgumentException("Duplicate ban in bridge snapshot");
            }
        }
        return parsed;
    }

    private static void applyProfile(
            Map<String, Entry> entries,
            String key,
            String status,
            String uuid,
            Boolean bot,
            List<String> allowedCidrs,
            String reason,
            String expiresAt,
            long updatedAt) {
        switch (status) {
            case "ALLOWED", "UNBOUND", "REVOKED" -> {
                entries.put(
                        key,
                        new Entry(
                                new CachedProfile(
                                        status,
                                        validateUuid(status, uuid),
                                        bot,
                                        copyCidrs(allowedCidrs),
                                        updatedAt),
                                null));
            }
            case "BANNED" -> {
                validateExpiry(expiresAt);
                setBan(entries, key, new CachedBan(valueOrEmpty(reason), blankToNull(expiresAt)));
            }
            case "MAINTENANCE" ->
                    throw new IllegalArgumentException("Maintenance is a global proxy state");
            default -> throw new IllegalArgumentException("Unsupported cached login status");
        }
    }

    private static void setBan(Map<String, Entry> entries, String key, CachedBan ban) {
        CachedProfile profile = entries.getOrDefault(key, Entry.EMPTY).profile;
        if (ban == null && profile == null) entries.remove(key);
        else entries.put(key, new Entry(profile, ban));
    }

    private State load() {
        State empty = new State(null, false, false, new ConcurrentHashMap<>());
        if (!file.isFile()) return empty;
        Map<String, Entry> entries = new ConcurrentHashMap<>();
        String cursor = null;
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(file.toPath())) {
            properties.load(input);
            String storedCursor = properties.getProperty(CURSOR_KEY);
            if (storedCursor != null && storedCursor.matches("^\\d{1,19}$")) cursor = storedCursor;
            boolean maintenance =
                    Boolean.parseBoolean(properties.getProperty(MAINTENANCE_KEY, "false"));
            boolean snapshotInitialized =
                    Boolean.parseBoolean(properties.getProperty(SNAPSHOT_INITIALIZED_KEY, "false"));
            for (String key : properties.stringPropertyNames()) {
                if (key.startsWith(PROFILE_PREFIX) && key.endsWith(".status"))
                    loadProfile(properties, key, entries);
                if (key.startsWith(BAN_PREFIX) && key.endsWith(".reason"))
                    loadBan(properties, key, entries);
            }
            return new State(cursor, snapshotInitialized, maintenance, entries);
        } catch (Exception ignored) {
            return empty;
        }
    }

    private void loadProfile(Properties properties, String statusKey, Map<String, Entry> entries) {
        String username =
                statusKey.substring(
                        PROFILE_PREFIX.length(), statusKey.length() - ".status".length());
        String normalized = AuthIdentity.normalizeUsername(username);
        String status = properties.getProperty(statusKey);
        if (!CACHEABLE_PROFILE_STATUSES.contains(status)) return;
        String uuid =
                validateUuid(status, properties.getProperty(PROFILE_PREFIX + normalized + ".uuid"));
        long updatedAt =
                Long.parseLong(
                        properties.getProperty(PROFILE_PREFIX + normalized + ".updated-at", "0"));
        Boolean bot =
                properties.containsKey(PROFILE_PREFIX + normalized + ".bot")
                        ? Boolean.parseBoolean(
                                properties.getProperty(PROFILE_PREFIX + normalized + ".bot"))
                        : null;
        List<String> allowedCidrs =
                parseStoredCidrs(
                        properties.getProperty(PROFILE_PREFIX + normalized + ".allowed-cidrs"));
        entries.put(
                normalized,
                new Entry(
                        new CachedProfile(status, uuid, bot, allowedCidrs, updatedAt),
                        entries.getOrDefault(normalized, Entry.EMPTY).ban));
    }

    private void loadBan(Properties properties, String reasonKey, Map<String, Entry> entries) {
        String username =
                reasonKey.substring(BAN_PREFIX.length(), reasonKey.length() - ".reason".length());
        String normalized = AuthIdentity.normalizeUsername(username);
        String expiresAt =
                blankToNull(properties.getProperty(BAN_PREFIX + normalized + ".expires-at"));
        validateExpiry(expiresAt);
        setBan(
                entries,
                normalized,
                new CachedBan(properties.getProperty(reasonKey, ""), expiresAt));
    }

    private void save(State snapshot) throws IOException {
        Properties properties = new Properties();
        if (snapshot.cursor != null) properties.setProperty(CURSOR_KEY, snapshot.cursor);
        properties.setProperty(MAINTENANCE_KEY, Boolean.toString(snapshot.maintenance));
        properties.setProperty(SNAPSHOT_INITIALIZED_KEY, Boolean.toString(snapshot.initialized));
        snapshot.entries.forEach(
                (username, entry) -> {
                    CachedProfile profile = entry.profile;
                    if (profile != null) {
                        String prefix = PROFILE_PREFIX + username + ".";
                        properties.setProperty(prefix + "status", profile.status());
                        if (profile.uuid() != null)
                            properties.setProperty(prefix + "uuid", profile.uuid());
                        if (profile.bot() != null) {
                            properties.setProperty(prefix + "bot", Boolean.toString(profile.bot()));
                            properties.setProperty(
                                    prefix + "allowed-cidrs",
                                    String.join(",", profile.allowedCidrs()));
                        }
                        properties.setProperty(
                                prefix + "updated-at", Long.toString(profile.updatedAt()));
                    }
                    CachedBan ban = entry.ban;
                    if (ban != null) {
                        String prefix = BAN_PREFIX + username + ".";
                        properties.setProperty(prefix + "reason", ban.reason());
                        if (ban.expiresAt() != null)
                            properties.setProperty(prefix + "expires-at", ban.expiresAt());
                    }
                });

        File parent = file.getParentFile();
        if (parent != null) Files.createDirectories(parent.toPath());
        var target = file.toPath();
        var temporary = target.resolveSibling(target.getFileName() + ".tmp");
        try (OutputStream output = Files.newOutputStream(temporary)) {
            properties.store(output, "ChampionshipsAuthProxy durable access cache");
        }
        try {
            Files.move(
                    temporary,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static ProxyIdentityClient.LoginProfile profile(
            String status, String uuid, String reason, String expiresAt) {
        return profile(status, uuid, reason, expiresAt, null, List.of());
    }

    private static ProxyIdentityClient.LoginProfile profile(
            String status,
            String uuid,
            String reason,
            String expiresAt,
            Boolean bot,
            List<String> allowedCidrs) {
        ProxyIdentityClient.LoginProfile profile = new ProxyIdentityClient.LoginProfile();
        profile.status = status;
        profile.uuid = uuid;
        profile.bot = bot;
        profile.allowedCidrs = allowedCidrs;
        profile.reason = reason;
        profile.expiresAt = expiresAt;
        return profile;
    }

    private static String requireStatus(String status) {
        if (status == null
                || !Set.of("ALLOWED", "UNBOUND", "BANNED", "REVOKED", "MAINTENANCE")
                        .contains(status)) {
            throw new IllegalArgumentException("Invalid bridge login status");
        }
        return status;
    }

    private static String validateUuid(String status, String uuid) {
        if (!"ALLOWED".equals(status)) return null;
        if (uuid == null) throw new IllegalArgumentException("Allowed cached profile omitted UUID");
        return AuthIdentity.parseUuid(uuid, "cached profile UUID").toString();
    }

    private static boolean isStale(long updatedAt, Duration maxStale, Instant now) {
        return maxStale != null
                && !maxStale.isZero()
                && updatedAt < now.minus(maxStale).toEpochMilli();
    }

    private static boolean isActive(String expiresAt, Instant now) {
        if (expiresAt == null || expiresAt.isBlank()) return true;
        try {
            return Instant.parse(expiresAt).isAfter(now);
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    private static void validateExpiry(String expiresAt) {
        if (expiresAt == null || expiresAt.isBlank()) return;
        Instant.parse(expiresAt);
    }

    private static String requireCursor(String cursor) {
        if (cursor == null || !cursor.matches("^\\d{1,19}$")) {
            throw new IllegalArgumentException("Invalid bridge cursor");
        }
        return cursor;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }

    private static List<String> copyCidrs(List<String> cidrs) {
        return cidrs == null ? List.of() : BotLoginPolicy.compiledCidrs(cidrs);
    }

    private static List<String> parseStoredCidrs(String value) {
        if (value == null || value.isBlank()) return List.of();
        return copyCidrs(List.of(value.split(",", -1)));
    }

    private record CachedProfile(
            String status, String uuid, Boolean bot, List<String> allowedCidrs, long updatedAt) {}

    private record CachedBan(String reason, String expiresAt) {}
}
