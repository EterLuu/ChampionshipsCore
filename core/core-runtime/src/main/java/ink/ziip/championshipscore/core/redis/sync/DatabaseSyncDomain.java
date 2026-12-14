package ink.ziip.championshipscore.core.redis.sync;

/** Database-backed cache families invalidated across Core instances. */
public enum DatabaseSyncDomain {
    TEAM,
    PLAYER,
    RANK,
    EVENT,
    CHAT_MUTE
}
