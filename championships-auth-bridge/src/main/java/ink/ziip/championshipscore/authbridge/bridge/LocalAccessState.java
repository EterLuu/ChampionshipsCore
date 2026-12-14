package ink.ziip.championshipscore.authbridge.bridge;

import ink.ziip.championshipscore.auth.AuthIdentity;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class LocalAccessState {
    private final File file;
    private final Map<String, Identity> identities = new ConcurrentHashMap<>();
    private final Map<String, Ban> bans = new ConcurrentHashMap<>();
    private final Map<String, Integer> authVersions = new ConcurrentHashMap<>();
    private volatile String cursor = "0";
    private volatile boolean synchronizedOnce;
    private volatile boolean bindingSnapshotApplied;
    private volatile String maintenanceJobId;
    private volatile String pendingAckCursor;
    private volatile ControlCompletion pendingControlCompletion;
    private volatile boolean resynchronizing;

    public LocalAccessState(File file) {
        this.file = file;
        load();
    }

    public UUID expectedUuid(String username) {
        Identity identity = identities.get(normalize(username));
        if (identity == null
                || identity.minecraftUuid() == null
                || identity.minecraftUuid().isBlank()) return null;
        try {
            return UUID.fromString(identity.minecraftUuid());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public void recordIdentity(String username, String accountId, String minecraftUuid) {
        recordIdentity(username, accountId, minecraftUuid, false, List.of());
    }

    public void recordIdentity(
            String username,
            String accountId,
            String minecraftUuid,
            boolean bot,
            List<String> allowedCidrs) {
        identities.put(
                normalize(username),
                new Identity(
                        accountId,
                        minecraftUuid,
                        bot,
                        allowedCidrs == null ? List.of() : List.copyOf(allowedCidrs)));
    }

    /** Test convenience where the account id is also the effective game UUID. */
    public void recordIdentity(String username, String accountId) {
        recordIdentity(username, accountId, accountId);
    }

    public void revoke(String username) {
        identities.remove(normalize(username));
    }

    public boolean hasIdentity(String username) {
        return identities.containsKey(normalize(username));
    }

    public Identity identity(String username) {
        return identities.get(normalize(username));
    }

    public Ban activeBan(String username, java.time.Instant now) {
        Ban ban = bans.get(normalize(username));
        if (ban == null || ban.expiresAt() == null || ban.expiresAt().isBlank()) return ban;
        try {
            return java.time.Instant.parse(ban.expiresAt()).isAfter(now) ? ban : null;
        } catch (java.time.format.DateTimeParseException ignored) {
            return null;
        }
    }

    public synchronized void ban(String username, String reason, String expiresAt)
            throws IOException {
        AuthIdentity.requireUsername(username);
        if (expiresAt != null && !expiresAt.isBlank()) java.time.Instant.parse(expiresAt);
        bans.put(
                normalize(username),
                new Ban(
                        reason == null ? "" : reason,
                        expiresAt == null || expiresAt.isBlank() ? null : expiresAt));
        save();
    }

    public synchronized void unban(String username) throws IOException {
        bans.remove(normalize(username));
        save();
    }

    /** Reconciles local access metadata after an authoritative allowlist cleanup. */
    public synchronized void retainIdentities(Set<String> usernames) throws IOException {
        Set<String> normalized = new java.util.HashSet<>();
        for (String username : usernames) {
            if (username == null)
                throw new IllegalArgumentException("Allowed username is required");
            normalized.add(normalize(username));
        }
        identities.keySet().retainAll(normalized);
        authVersions.keySet().retainAll(normalized);
        save();
    }

    public void rename(
            String oldUsername, String newUsername, String accountId, String minecraftUuid) {
        String oldKey = normalize(oldUsername);
        String newKey = normalize(newUsername);
        Identity existing = identities.remove(oldKey);
        if (existing != null)
            identities.put(
                    newKey,
                    new Identity(
                            accountId == null || accountId.isBlank()
                                    ? existing.accountId()
                                    : accountId,
                            minecraftUuid == null || minecraftUuid.isBlank()
                                    ? existing.minecraftUuid()
                                    : minecraftUuid,
                            existing.bot(),
                            existing.allowedCidrs()));
        Integer version = authVersions.remove(oldKey);
        if (version != null) authVersions.merge(newKey, version, Math::max);
    }

    public int authVersion(String username) {
        return authVersions.getOrDefault(normalize(username), 0);
    }

    public void setAuthVersion(String username, int version) {
        authVersions.merge(normalize(username), version, Math::max);
    }

    public String cursor() {
        return cursor;
    }

    public boolean synchronizedOnce() {
        return synchronizedOnce;
    }

    public boolean bindingSnapshotApplied() {
        return bindingSnapshotApplied;
    }

    public synchronized void markBindingSnapshotApplied() throws IOException {
        bindingSnapshotApplied = true;
        save();
    }

    public boolean maintenanceInProgress() {
        return maintenanceJobId != null && !maintenanceJobId.isBlank();
    }

    public synchronized void beginMaintenance(String jobId) throws IOException {
        if (maintenanceJobId != null
                && !maintenanceJobId.isBlank()
                && !maintenanceJobId.equals(jobId)) {
            throw new IllegalStateException("A different maintenance job is still incomplete");
        }
        maintenanceJobId = jobId;
        save();
    }

    public synchronized void clearMaintenance(String jobId) throws IOException {
        if (jobId == null || maintenanceJobId == null || maintenanceJobId.equals(jobId)) {
            maintenanceJobId = null;
            save();
        }
    }

    /**
     * True while the bridge rebuilds its state from a fresh snapshot and replays the outbox from
     * the start. Replayed events describe the past, so they must not kick online players.
     */
    public boolean resynchronizing() {
        return resynchronizing;
    }

    /**
     * cc-web rejected the saved cursor, typically because its database was restored from an older
     * backup. Forget everything derived from the outbox so the next run imports the snapshot and
     * replays the outbox like a fresh install. Identities stay until the snapshot replaces them, so
     * logins keep working in between; password versions are cleared because a restored website
     * reissues lower versions that would otherwise be ignored.
     */
    public synchronized void beginResynchronization() throws IOException {
        cursor = "0";
        pendingAckCursor = null;
        bindingSnapshotApplied = false;
        authVersions.clear();
        resynchronizing = true;
        save();
    }

    public synchronized void finishResynchronization() throws IOException {
        if (!resynchronizing) return;
        resynchronizing = false;
        save();
    }

    /** Adopts the website's active bans as the authoritative local ban list. */
    public synchronized void replaceBans(Map<String, Ban> activeBans) throws IOException {
        Map<String, Ban> replacement = new LinkedHashMap<>();
        for (Map.Entry<String, Ban> entry : activeBans.entrySet()) {
            AuthIdentity.requireUsername(entry.getKey());
            String expiresAt = entry.getValue().expiresAt();
            if (expiresAt != null && !expiresAt.isBlank()) java.time.Instant.parse(expiresAt);
            replacement.put(normalize(entry.getKey()), entry.getValue());
        }
        bans.clear();
        bans.putAll(replacement);
        save();
    }

    public synchronized PendingAcknowledgement pendingAcknowledgement() {
        if (pendingAckCursor == null || pendingAckCursor.isBlank()) return null;
        return new PendingAcknowledgement(pendingAckCursor);
    }

    public synchronized void advance(String cursor) throws IOException {
        String previous = this.cursor;
        String previousAck = pendingAckCursor;
        boolean wasSynchronized = synchronizedOnce;
        this.cursor = cursor;
        synchronizedOnce = true;
        pendingAckCursor = cursor;
        try {
            save();
        } catch (IOException failure) {
            this.cursor = previous;
            pendingAckCursor = previousAck;
            synchronizedOnce = wasSynchronized;
            throw failure;
        }
    }

    public synchronized void confirmAcknowledged(String cursor) throws IOException {
        if (pendingAckCursor == null || !pendingAckCursor.equals(cursor)) return;
        pendingAckCursor = null;
        save();
    }

    public synchronized ControlCompletion pendingControlCompletion() {
        return pendingControlCompletion;
    }

    public synchronized void stageControlCompletion(String jobId, Map<String, Object> result)
            throws IOException {
        pendingControlCompletion = new ControlCompletion(jobId, Map.copyOf(result));
        save();
    }

    public synchronized void finishControlCompletion(String jobId) throws IOException {
        if (pendingControlCompletion != null && pendingControlCompletion.jobId().equals(jobId)) {
            pendingControlCompletion = null;
        }
        if (maintenanceJobId != null && maintenanceJobId.equals(jobId)) maintenanceJobId = null;
        save();
    }

    public synchronized void migrateIdentityUuids(Map<String, String> uuidsByAccountId)
            throws IOException {
        identities.replaceAll(
                (name, identity) -> {
                    String uuid = uuidsByAccountId.get(identity.accountId());
                    return uuid == null
                            ? identity
                            : new Identity(
                                    identity.accountId(),
                                    uuid,
                                    identity.bot(),
                                    identity.allowedCidrs());
                });
        save();
    }

    private void load() {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        cursor = yaml.getString("cursor", "0");
        synchronizedOnce = yaml.getBoolean("synchronized-once", false);
        bindingSnapshotApplied = yaml.getBoolean("binding-snapshot-applied", false);
        maintenanceJobId = yaml.getString("maintenance-job-id", yaml.getString("migration-job-id"));
        pendingAckCursor = yaml.getString("pending-ack.cursor");
        resynchronizing = yaml.getBoolean("resynchronizing", false);
        var identitySectionRoot = yaml.getConfigurationSection("identities");
        if (identitySectionRoot == null)
            identitySectionRoot = yaml.getConfigurationSection("whitelist");
        if (identitySectionRoot != null)
            for (String key : identitySectionRoot.getKeys(false)) {
                var identitySection = identitySectionRoot.getConfigurationSection(key);
                if (identitySection == null) {
                    String legacy = identitySectionRoot.getString(key, "");
                    identities.put(key, new Identity(legacy, legacy, false, List.of()));
                } else {
                    String accountId = identitySection.getString("account-id", "");
                    identities.put(
                            key,
                            new Identity(
                                    accountId,
                                    identitySection.getString("minecraft-uuid", accountId),
                                    identitySection.getBoolean("bot", false),
                                    identitySection.getStringList("allowed-cidrs")));
                }
            }
        String pendingControlId = yaml.getString("pending-control-completion.job-id");
        if (pendingControlId != null && !pendingControlId.isBlank()) {
            Map<String, Object> result = new LinkedHashMap<>();
            var section = yaml.getConfigurationSection("pending-control-completion.result");
            if (section != null)
                for (String key : section.getKeys(false)) result.put(key, section.get(key));
            pendingControlCompletion = new ControlCompletion(pendingControlId, Map.copyOf(result));
        }
        var versionSection = yaml.getConfigurationSection("auth-versions");
        if (versionSection != null)
            for (String key : versionSection.getKeys(false))
                authVersions.put(key, versionSection.getInt(key));
        var banSection = yaml.getConfigurationSection("bans");
        if (banSection != null)
            for (String key : banSection.getKeys(false)) {
                var entry = banSection.getConfigurationSection(key);
                if (entry == null) continue;
                String expiresAt = entry.getString("expires-at");
                if (expiresAt != null && !expiresAt.isBlank()) {
                    try {
                        java.time.Instant.parse(expiresAt);
                    } catch (java.time.format.DateTimeParseException ignored) {
                        continue;
                    }
                }
                bans.put(key, new Ban(entry.getString("reason", ""), expiresAt));
            }
    }

    private void save() throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("cursor", cursor);
        yaml.set("synchronized-once", synchronizedOnce);
        yaml.set("binding-snapshot-applied", bindingSnapshotApplied);
        yaml.set("maintenance-job-id", maintenanceJobId);
        yaml.set("pending-ack.cursor", pendingAckCursor);
        yaml.set("resynchronizing", resynchronizing);
        yaml.set(
                "pending-control-completion.job-id",
                pendingControlCompletion == null ? null : pendingControlCompletion.jobId());
        yaml.set(
                "pending-control-completion.result",
                pendingControlCompletion == null ? null : pendingControlCompletion.result());
        identities.forEach(
                (name, identity) -> {
                    yaml.set("identities." + name + ".account-id", identity.accountId());
                    yaml.set("identities." + name + ".minecraft-uuid", identity.minecraftUuid());
                    yaml.set("identities." + name + ".bot", identity.bot());
                    yaml.set("identities." + name + ".allowed-cidrs", identity.allowedCidrs());
                });
        authVersions.forEach((name, version) -> yaml.set("auth-versions." + name, version));
        bans.forEach(
                (name, ban) -> {
                    yaml.set("bans." + name + ".reason", ban.reason());
                    yaml.set("bans." + name + ".expires-at", ban.expiresAt());
                });
        var target = file.toPath();
        var temporary = target.resolveSibling(target.getFileName() + ".tmp");
        yaml.save(temporary.toFile());
        try {
            Files.move(
                    temporary,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String normalize(String username) {
        return AuthIdentity.normalizeUsername(username);
    }

    public record Identity(
            String accountId, String minecraftUuid, boolean bot, List<String> allowedCidrs) {}

    public record Ban(String reason, String expiresAt) {}

    public record PendingAcknowledgement(String cursor) {}

    public record ControlCompletion(String jobId, Map<String, Object> result) {}
}
