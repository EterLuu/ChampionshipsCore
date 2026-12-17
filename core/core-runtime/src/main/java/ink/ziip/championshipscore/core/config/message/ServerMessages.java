package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the Server domain; persisted by MessageConfig. */
public final class ServerMessages {
    private ServerMessages() {}

    @ConfigOption(path = "server.full")
    public static String SERVER_FULL;

    @ConfigOption(path = "server.no-permission")
    public static String NO_PERMISSION;

    @ConfigOption(path = "server.mode-switched")
    public static String SERVER_MODE_SWITCHED;
}
