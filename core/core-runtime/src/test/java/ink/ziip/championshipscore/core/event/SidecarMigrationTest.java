package ink.ziip.championshipscore.core.event;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.chat.PublicChatMuteManager;
import ink.ziip.championshipscore.core.chat.PublicChatMuteStore;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncEvent;
import ink.ziip.championshipscore.core.vote.VotePoolStore;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.InboundDelivery;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestObjects;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.stream.Collectors;

@ExtendWith(ConfigurationStateExtension.class)
class SidecarMigrationTest {
    @Test
    void importsLegacyStateOnceAndPublishesDatabaseChanges(@TempDir Path directory)
            throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", directory.toFile());
        set(plugin, "logger", Logger.getAnonymousLogger());
        var event =
                new EventTeamImport.Event(
                        UUID.randomUUID().toString(),
                        "s4cc",
                        "Final",
                        "READY",
                        List.of(new EventTeamImport.Game("Bingo", null, "Bingo")),
                        List.of(1D));
        var legacy = new EventStateStore(plugin);
        legacy.save(event);
        var player = UUID.randomUUID();
        var fileMutes = new PublicChatMuteStore(plugin.paths().mutesFile(), Clock.systemUTC());
        var mute = fileMutes.mute(player, "Alice", 0, "spam", "admin");
        var database = new DatabaseManager(plugin);
        var redis = new RedisManager(plugin);
        var receivingMutes = new PublicChatMuteManager(plugin);
        set(plugin, "isEnabled", true);
        set(plugin, "publicChatMuteManager", receivingMutes);
        var ranks = allocate(RecordingRanks.class);
        set(ranks, "plugin", plugin);
        set(plugin, "rankManager", ranks);
        set(plugin, "databaseManager", database);
        set(plugin, "redisManager", redis);
        set(redis, "configuredEnabled", true);
        CCConfig.DATABASE_TYPE = "SQLITE";
        CCConfig.DATABASE_SQLITE_FILE = "event.db";
        CCConfig.DATABASE_CONNECT_TIMEOUT_SECONDS = 5;
        try {
            database.loadAsync().toCompletableFuture().join();
            var store = new EventStateStore(plugin);
            var mutes = new PublicChatMuteStore(plugin, Clock.systemUTC());
            assertEquals(legacy.load(), store.load());
            mutes.load();
            assertEquals(mute, mutes.activeMute(player));
            for (var name : List.of("active-event.yml", "mutes.yml")) {
                assertFalse(Files.exists(plugin.paths().stateDir().resolve(name)));
                assertTrue(Files.exists(plugin.paths().stateDir().resolve(name + ".migrated")));
            }
            var pending =
                    (Queue<?>)
                            TestObjects.field(RedisManager.class, "pendingPublications").get(redis);
            assertEquals(
                    Set.of(DatabaseSyncDomain.EVENT, DatabaseSyncDomain.CHAT_MUTE),
                    pending.stream()
                            .map(DatabaseSyncEvent.class::cast)
                            .flatMap(change -> change.domains().stream())
                            .collect(Collectors.toSet()));
            pending.clear();
            assertFalse(store.markArchived(UUID.randomUUID().toString()));
            assertTrue(store.markArchived());
            assertTrue(mutes.unmute(player));
            assertEquals(2, pending.size());
            var another = new EventStateStore(plugin);
            assertTrue(another.load().archived());
            set(plugin, "eventStateStore", another);
            var receivingPool = new VotePoolStore(plugin);
            set(plugin, "votePoolStore", receivingPool);
            assertNull(receivingPool.load());
            new VotePoolStore(plugin).saveRestricted(List.of(GameTypeEnum.Bingo));
            receivingMutes.load();
            assertNull(receivingMutes.activeMute(player));
            store.save(
                    new EventTeamImport.Event(
                            UUID.randomUUID().toString(),
                            "s5cc",
                            "Next",
                            "READY",
                            event.games(),
                            List.of(2D)));
            var replacement = mutes.mute(player, "Alice", 0, "again", "admin");
            assertTrue(another.load().archived());
            assertNull(receivingMutes.activeMute(player));
            var change =
                    new DatabaseSyncEvent(
                            UUID.randomUUID(),
                            "remote",
                            1234L,
                            Set.of(DatabaseSyncDomain.EVENT, DatabaseSyncDomain.CHAT_MUTE),
                            "remote-change");
            var delivery = new InboundDelivery<>("changes", "1-0", 1, false, change.fields());
            var consume =
                    RedisManager.class.getDeclaredMethod(
                            "consumeDatabaseSync", long.class, InboundDelivery.class);
            consume.setAccessible(true);
            var result = (CompletionStage<?>) consume.invoke(redis, 0L, delivery);
            assertEquals(
                    DeliveryDisposition.ACK, result.toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertEquals("s5cc", another.load().slug());
            assertEquals(List.of(GameTypeEnum.Bingo), receivingPool.load().games());
            assertFalse(another.load().archived());
            assertEquals(2D, ranks.multiplier);
            assertEquals(replacement, receivingMutes.activeMute(player));
            assertFalse(Files.exists(plugin.paths().activeEventFile()));
            assertFalse(Files.exists(plugin.paths().mutesFile()));
        } finally {
            redis.unload();
            receivingMutes.unload();
            database.unload();
        }
    }

    private static final class RecordingRanks extends RankManager {
        double multiplier;

        RecordingRanks(TestPlugin plugin) {
            super(plugin);
        }

        @Override
        public CompletionStage<Void> refreshFromDatabase() {
            multiplier = getPointMultiple(1);
            return CompletableFuture.completedFuture(null);
        }
    }
}
