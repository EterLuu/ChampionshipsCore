package ink.ziip.championshipscore.core.world.template;

import org.bukkit.configuration.ConfigurationSection;

/** Immutable fingerprint of the actual snapshot, independent of its content revision. */
public record TemplateWorldFormat(
        int formatVersion,
        int minDataVersion,
        int maxDataVersion,
        int serverDataVersion,
        int paperWorldVersion) {
    public static final int CURRENT = 2;

    public TemplateWorldFormat {
        if (formatVersion < 1
                || minDataVersion < 0
                || maxDataVersion < minDataVersion
                || serverDataVersion < 0
                || paperWorldVersion < 0)
            throw new IllegalArgumentException("Invalid world fingerprint");
    }

    public record Server(int dataVersion, int paperWorldVersion) {}

    public boolean needsUpgrade(Server server) {
        return formatVersion < CURRENT
                || minDataVersion < server.dataVersion()
                || paperWorldVersion > 0 && server.paperWorldVersion() > paperWorldVersion;
    }

    public boolean canLink(Server server) {
        return server.dataVersion() > 0 && formatVersion == CURRENT && !needsUpgrade(server);
    }

    void write(ConfigurationSection yaml) {
        yaml.set("world.format-version", formatVersion);
        yaml.set("world.min-data-version", minDataVersion);
        yaml.set("world.max-data-version", maxDataVersion);
        yaml.set("world.server-data-version", serverDataVersion);
        yaml.set("world.paper-world-version", paperWorldVersion);
    }

    static TemplateWorldFormat parse(ConfigurationSection yaml) {
        return new TemplateWorldFormat(
                integer(yaml, "format-version"),
                integer(yaml, "min-data-version"),
                integer(yaml, "max-data-version"),
                integer(yaml, "server-data-version"),
                integer(yaml, "paper-world-version"));
    }

    private static int integer(ConfigurationSection yaml, String name) {
        if (yaml.get("world." + name) instanceof Integer value) return value;
        throw new IllegalArgumentException("Missing world." + name);
    }
}
