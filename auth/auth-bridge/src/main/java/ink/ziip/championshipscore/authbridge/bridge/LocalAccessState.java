package ink.ziip.championshipscore.authbridge.bridge;

import ink.ziip.championshipscore.auth.AuthIdentity;
import ink.ziip.championshipscore.auth.BotLoginPolicy;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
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
    private final BridgeBans bans = new BridgeBans();
    private final LoginFence logins = new LoginFence();
    private final Set<String> corruptIdentities = ConcurrentHashMap.newKeySet();
    private final Map<String, AuthVersion> authVersions = new ConcurrentHashMap<>();

    private record AuthVersion(String accountId, int version) {}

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
        return identity == null ? null : AuthIdentity.parseUuid(identity.minecraftUuid(), "uuid");
    }

    public synchronized boolean corrupted(String username) {
        String key = normalize(username);
        return corruptIdentities.contains(key) || bans.corrupted(key);
    }

    public synchronized boolean approveLogin(UUID id) {
        if (maintenanceInProgress()) return false;
        logins.approve(id, System.nanoTime());
        return true;
    }

    public void finishLogin(UUID id) {
        logins.finish(id);
    }

    public boolean hasPendingLogins() {
        return logins.active(System.nanoTime());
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
        String key = normalize(username);
        var identity = new Identity(accountId, minecraftUuid, bot, allowedCidrs);
        identities.put(key, identity);
        corruptIdentities.remove(key);
        authVersions.computeIfPresent(
                key,
                (ignored, old) -> {
                    if (old.accountId() == null)
                        return new AuthVersion(identity.accountId(), old.version());
                    return identity.accountId().equals(old.accountId()) ? old : null;
                });
    }

    /** Test convenience where the account id is also the effective game UUID. */
    public void recordIdentity(String username, String accountId) {
        recordIdentity(username, accountId, accountId);
    }

    public void revoke(String username) {
        String key = normalize(username);
        identities.remove(key);
        corruptIdentities.remove(key);
        authVersions.remove(key);
    }

    public boolean hasIdentity(String username) {
        return identities.containsKey(normalize(username));
    }

    public Identity identity(String username) {
        return identities.get(normalize(username));
    }

    public synchronized Ban activeBan(String username, java.time.Instant now) {
        return bans.active(normalize(username), now);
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
        corruptIdentities.retainAll(normalized);
        authVersions.keySet().retainAll(normalized);
        save();
    }

    public void rename(
            String oldUsername, String newUsername, String accountId, String minecraftUuid) {
        String oldKey = normalize(oldUsername);
        String newKey = normalize(newUsername);
        Identity existing = identities.get(oldKey);
        authVersions.remove(oldKey);
        authVersions.remove(newKey);
        if (existing != null) {
            recordIdentity(
                    newUsername,
                    accountId == null || accountId.isBlank() ? existing.accountId() : accountId,
                    minecraftUuid == null || minecraftUuid.isBlank()
                            ? existing.minecraftUuid()
                            : minecraftUuid,
                    existing.bot(),
                    existing.allowedCidrs());
            if (!oldKey.equals(newKey)) identities.remove(oldKey);
        } else if (corruptIdentities.remove(oldKey)) {
            corruptIdentities.add(newKey);
        }
    }

    public int authVersion(String username) {
        AuthVersion current = authVersions.get(normalize(username));
        return current == null ? 0 : current.version();
    }

    int authVersion(String username, String accountId) {
        AuthVersion current = authVersions.get(normalize(username));
        return current != null && canonicalAccount(accountId).equals(current.accountId())
                ? current.version()
                : -1;
    }

    public void setAuthVersion(String username, int version) {
        Identity identity = identity(username);
        String account = identity == null ? null : identity.accountId();
        authVersions.merge(
                normalize(username),
                new AuthVersion(account, version),
                (old, next) ->
                        java.util.Objects.equals(old.accountId(), account)
                                        && old.version() > version
                                ? old
                                : next);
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
     * replays the outbox like a fresh install. Identities stay until the snapshot replaces them and
     * the replay barrier retains earlier bans. Password versions are cleared because a restored
     * website reissues lower versions that would otherwise be ignored.
     */
    public synchronized void beginResynchronization() throws IOException {
        bans.protectCurrent();
        resynchronizing = true;
        cursor = "0";
        pendingAckCursor = null;
        bindingSnapshotApplied = false;
        authVersions.clear();
        save();
    }

    public synchronized void finishResynchronization() throws IOException {
        if (!resynchronizing) return;
        save(pendingControlCompletion, false);
        bans.finishReplay();
        resynchronizing = false;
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
        bans.replace(replacement);
        if (resynchronizing) bans.protectCurrent();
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
        var completion = new ControlCompletion(jobId, Map.copyOf(result));
        save(completion, resynchronizing);
        pendingControlCompletion = completion;
    }

    public synchronized void finishControlCompletion(String jobId) throws IOException {
        if (pendingControlCompletion == null || !pendingControlCompletion.jobId().equals(jobId))
            return;
        String remaining = jobId.equals(maintenanceJobId) ? null : maintenanceJobId;
        save(null, resynchronizing, remaining);
        pendingControlCompletion = null;
        maintenanceJobId = remaining;
    }

    public synchronized void migrateIdentityUuids(Map<String, String> uuidsByAccountId)
            throws IOException {
        Map<String, String> canonical = new LinkedHashMap<>();
        uuidsByAccountId.forEach(
                (account, uuid) -> {
                    String target = AuthIdentity.parseUuid(uuid, "uuid").toString();
                    if (canonical.put(canonicalAccount(account), target) != null)
                        throw new IllegalArgumentException("Duplicate accountId");
                });
        identities.replaceAll(
                (name, identity) -> {
                    String uuid = canonical.get(identity.accountId());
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
        for (String name : yaml.getStringList("corrupt-identities"))
            corruptIdentities.add(normalize(name));
        var identitySectionRoot = yaml.getConfigurationSection("identities");
        if (identitySectionRoot == null)
            identitySectionRoot = yaml.getConfigurationSection("whitelist");
        if (identitySectionRoot != null)
            for (String key : identitySectionRoot.getKeys(false)) {
                var identitySection = identitySectionRoot.getConfigurationSection(key);
                try {
                    if (identitySection == null) {
                        recordIdentity(key, identitySectionRoot.getString(key, ""));
                    } else {
                        recordIdentity(
                                key,
                                identitySection.getString("account-id"),
                                identitySection.getString("minecraft-uuid"),
                                identitySection.getBoolean("bot", false),
                                identitySection.getStringList("allowed-cidrs"));
                    }
                } catch (IllegalArgumentException invalid) {
                    corruptIdentities.add(normalize(key));
                }
            }
        String pendingControlId = yaml.getString("pending-control-completion.job-id");
        if (pendingControlId != null && !pendingControlId.isBlank()) {
            Map<String, Object> result = new LinkedHashMap<>();
            var section = yaml.getConfigurationSection("pending-control-completion.result");
            if (section != null)
                for (String key : section.getKeys(false)) {
                    var nested = section.getConfigurationSection(key);
                    result.put(key, nested == null ? section.get(key) : nested.getValues(false));
                }
            pendingControlCompletion = new ControlCompletion(pendingControlId, Map.copyOf(result));
        }
        var versionSection = yaml.getConfigurationSection("auth-versions");
        if (versionSection != null)
            for (String key : versionSection.getKeys(false)) {
                Identity owner = identity(key);
                if (owner == null) continue;
                var version = versionSection.getConfigurationSection(key);
                if (version == null) {
                    setAuthVersion(key, versionSection.getInt(key));
                } else if (owner.accountId()
                        .equals(canonicalAccount(version.getString("account-id")))) {
                    setAuthVersion(key, version.getInt("version"));
                }
            }
        bans.load(yaml, resynchronizing);
    }

    private void save() throws IOException {
        save(pendingControlCompletion, resynchronizing);
    }

    private void save(ControlCompletion completion, boolean replay) throws IOException {
        save(completion, replay, maintenanceJobId);
    }

    private void save(ControlCompletion completion, boolean replay, String maintenance)
            throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("cursor", cursor);
        yaml.set("synchronized-once", synchronizedOnce);
        yaml.set("binding-snapshot-applied", bindingSnapshotApplied);
        yaml.set("maintenance-job-id", maintenance);
        yaml.set("pending-ack.cursor", pendingAckCursor);
        yaml.set("resynchronizing", replay);
        yaml.set("corrupt-identities", List.copyOf(corruptIdentities));
        yaml.set(
                "pending-control-completion.job-id",
                completion == null ? null : completion.jobId());
        yaml.set(
                "pending-control-completion.result",
                completion == null ? null : completion.result());
        identities.forEach(
                (name, identity) -> {
                    yaml.set("identities." + name + ".account-id", identity.accountId());
                    yaml.set("identities." + name + ".minecraft-uuid", identity.minecraftUuid());
                    yaml.set("identities." + name + ".bot", identity.bot());
                    yaml.set("identities." + name + ".allowed-cidrs", identity.allowedCidrs());
                });
        authVersions.forEach(
                (name, version) -> {
                    if (version.accountId() == null) return;
                    String path = "auth-versions." + name;
                    yaml.set(path + ".account-id", version.accountId());
                    yaml.set(path + ".version", version.version());
                });
        bans.save(yaml, replay);
        var target = file.toPath();
        var temporary = target.resolveSibling(target.getFileName() + ".tmp");
        yaml.save(temporary.toFile());
        Files.move(
                temporary,
                target,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    private static String normalize(String username) {
        return AuthIdentity.normalizeUsername(username);
    }

    static String canonicalAccount(String accountId) {
        return AuthIdentity.parseUuid(accountId, "accountId").toString();
    }

    public record Identity(
            String accountId, String minecraftUuid, boolean bot, List<String> allowedCidrs) {
        public Identity {
            accountId = canonicalAccount(accountId);
            minecraftUuid = AuthIdentity.parseUuid(minecraftUuid, "minecraftUuid").toString();
            allowedCidrs =
                    BotLoginPolicy.compiledCidrs(allowedCidrs == null ? List.of() : allowedCidrs);
        }
    }

    public record Ban(String reason, String expiresAt) {}

    public record PendingAcknowledgement(String cursor) {}

    public record ControlCompletion(String jobId, Map<String, Object> result) {}
}
