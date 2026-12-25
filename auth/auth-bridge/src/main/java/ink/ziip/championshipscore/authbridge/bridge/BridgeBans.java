package ink.ziip.championshipscore.authbridge.bridge;

import ink.ziip.championshipscore.auth.AuthIdentity;
import ink.ziip.championshipscore.authbridge.bridge.LocalAccessState.Ban;

import org.bukkit.configuration.file.YamlConfiguration;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

/** Accessed under the state's lock. Historical unbans cannot undo the replay barrier. */
final class BridgeBans {
    private final Map<String, Ban> current = new HashMap<>();
    private final Map<String, Ban> protectedBans = new HashMap<>();

    void protectCurrent() {
        current.forEach((name, ban) -> protectedBans.merge(name, ban, BridgeBans::longer));
    }

    private static Ban longer(Ban first, Ban second) {
        if (corrupt(first)) return first;
        if (corrupt(second)) return second;
        return expiry(first).isAfter(expiry(second)) ? first : second;
    }

    void finishReplay() {
        protectedBans.clear();
    }

    void replace(Map<String, Ban> replacement) {
        current.clear();
        current.putAll(replacement);
    }

    void put(String name, Ban ban) {
        current.put(name, ban);
    }

    void remove(String name) {
        current.remove(name);
    }

    boolean corrupted(String key) {
        return corrupt(current.get(key)) || corrupt(protectedBans.get(key));
    }

    private static boolean corrupt(Ban ban) {
        if (ban == null) return false;
        try {
            expiry(ban);
            return false;
        } catch (DateTimeParseException invalid) {
            return true;
        }
    }

    private static Instant expiry(Ban ban) {
        String expiresAt = ban.expiresAt();
        return expiresAt == null || expiresAt.isBlank() ? Instant.MAX : Instant.parse(expiresAt);
    }

    Ban active(String key, Instant now) {
        Ban ban = current.get(key);
        if (ban != null && (corrupt(ban) || expiry(ban).isAfter(now))) return ban;
        ban = protectedBans.get(key);
        return ban != null && (corrupt(ban) || expiry(ban).isAfter(now)) ? ban : null;
    }

    void load(YamlConfiguration yaml, boolean replay) {
        load(yaml, "bans", current);
        if (replay) {
            load(yaml, "replay-bans", protectedBans);
            if (!yaml.contains("replay-bans")) protectCurrent();
        }
    }

    private static void load(YamlConfiguration yaml, String path, Map<String, Ban> target) {
        var section = yaml.getConfigurationSection(path);
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            var entry = section.getConfigurationSection(key);
            Ban ban =
                    entry == null
                            ? new Ban("", "invalid")
                            : new Ban(entry.getString("reason", ""), entry.getString("expires-at"));
            target.put(AuthIdentity.normalizeUsername(key), ban);
        }
    }

    void save(YamlConfiguration yaml, boolean replay) {
        save(yaml, "bans", current);
        if (replay) save(yaml, "replay-bans", protectedBans);
    }

    private static void save(YamlConfiguration yaml, String path, Map<String, Ban> source) {
        var section = yaml.createSection(path);
        source.forEach(
                (name, ban) -> {
                    section.set(name + ".reason", ban.reason());
                    section.set(name + ".expires-at", ban.expiresAt());
                });
    }
}
