package ink.ziip.championshipscore.authproxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class ProxyAccessStateTest {
    private static final String UUID = "11111111-1111-4111-8111-111111111111";

    @TempDir Path tempDirectory;

    @Test
    void persistsProfilesBansMaintenanceAndCursorAcrossRestart() throws Exception {
        Path file = tempDirectory.resolve("access.properties");
        ProxyAccessState state = new ProxyAccessState(file.toFile());
        ProxyIdentityClient.ProxyBanSnapshot snapshot = new ProxyIdentityClient.ProxyBanSnapshot();
        snapshot.maintenance = false;
        snapshot.nextCursor = "9";
        snapshot.profiles = List.of(profile("AllowedPlayer", "ALLOWED", UUID));
        snapshot.bans = List.of(ban("BannedPlayer", "rule violation", null));

        state.replaceSnapshot(snapshot, Instant.parse("2026-08-30T00:00:00Z"));
        ProxyAccessState restored = new ProxyAccessState(file.toFile());

        assertEquals("9", restored.cursor());
        assertTrue(restored.initialized());
        assertEquals(
                UUID, restored.cachedProfile("allowedplayer", Duration.ZERO, Instant.now()).uuid);
        assertEquals(
                "BANNED",
                restored.cachedProfile("BannedPlayer", Duration.ZERO, Instant.now()).status);
        assertEquals(
                "rule violation",
                restored.cachedProfile("BannedPlayer", Duration.ZERO, Instant.now()).reason);
    }

    @Test
    void legacyBanCursorStillRequiresOneFullAccessSnapshot() throws Exception {
        Path file = tempDirectory.resolve("legacy.properties");
        java.nio.file.Files.writeString(file, "ban-event-cursor=79\n");

        ProxyAccessState state = new ProxyAccessState(file.toFile());

        assertEquals("79", state.cursor());
        assertFalse(state.initialized());
    }

    @Test
    void aRejectedCursorRequiresASnapshotButKeepsTheOfflineFallback() throws Exception {
        Path file = tempDirectory.resolve("rejected.properties");
        ProxyAccessState state = new ProxyAccessState(file.toFile());
        ProxyIdentityClient.ProxyBanSnapshot snapshot = new ProxyIdentityClient.ProxyBanSnapshot();
        snapshot.maintenance = false;
        snapshot.nextCursor = "120";
        snapshot.profiles = List.of(profile("AllowedPlayer", "ALLOWED", UUID));
        snapshot.bans = List.of(ban("BannedPlayer", "rule violation", null));
        state.replaceSnapshot(snapshot, Instant.now());

        state.requireSnapshot();
        ProxyAccessState restored = new ProxyAccessState(file.toFile());

        assertFalse(state.initialized());
        assertFalse(restored.initialized());
        assertEquals(
                UUID, restored.cachedProfile("AllowedPlayer", Duration.ZERO, Instant.now()).uuid);
        assertEquals(
                "BANNED",
                restored.cachedProfile("BannedPlayer", Duration.ZERO, Instant.now()).status);
    }

    @Test
    void appliesRenameRevocationAndMaintenanceFromIncrementalState() throws Exception {
        ProxyAccessState state =
                new ProxyAccessState(tempDirectory.resolve("changes.properties").toFile());
        ProxyIdentityClient.ProxyBanSnapshot snapshot = new ProxyIdentityClient.ProxyBanSnapshot();
        snapshot.maintenance = false;
        snapshot.nextCursor = "2";
        snapshot.profiles = List.of(profile("OldName", "ALLOWED", UUID));
        snapshot.bans = List.of();
        state.replaceSnapshot(snapshot, Instant.now());

        ProxyIdentityClient.ProxyChange rename = new ProxyIdentityClient.ProxyChange();
        rename.operation = "USERNAME_UPDATED";
        rename.authmeUsername = "NewName";
        rename.previousUsername = "OldName";
        rename.status = "ALLOWED";
        rename.uuid = UUID;
        ProxyIdentityClient.ProxyChangeBatch batch = new ProxyIdentityClient.ProxyChangeBatch();
        batch.maintenance = false;
        batch.nextCursor = "3";
        batch.changes = List.of(rename);
        state.applyChanges(batch, Instant.now());

        assertNull(state.cachedProfile("OldName", Duration.ZERO, Instant.now()));
        assertEquals(UUID, state.cachedProfile("NewName", Duration.ZERO, Instant.now()).uuid);

        batch.maintenance = true;
        batch.nextCursor = "4";
        batch.changes = List.of();
        state.applyChanges(batch, Instant.now());
        assertEquals(
                "MAINTENANCE", state.cachedProfile("NewName", Duration.ZERO, Instant.now()).status);
    }

    @Test
    void optionalMaximumAgeRejectsStaleProfiles() throws Exception {
        ProxyAccessState state =
                new ProxyAccessState(tempDirectory.resolve("stale.properties").toFile());
        ProxyIdentityClient.LoginProfile live = profile(null, "ALLOWED", UUID);
        Instant recordedAt = Instant.parse("2026-08-30T00:00:00Z");
        state.recordLiveProfile("Player", live, recordedAt);
        state.close();

        assertEquals(
                UUID,
                state.cachedProfile("Player", Duration.ZERO, recordedAt.plus(Duration.ofDays(30)))
                        .uuid);
        assertNull(
                state.cachedProfile(
                        "Player", Duration.ofHours(1), recordedAt.plus(Duration.ofHours(2))));
    }

    @Test
    void persistsBotNetworkMetadataForOfflineFallback() throws Exception {
        Path file = tempDirectory.resolve("bot.properties");
        ProxyAccessState state = new ProxyAccessState(file.toFile());
        ProxyIdentityClient.LoginProfile live = profile("autobot00", "ALLOWED", UUID);
        live.bot = true;
        live.allowedCidrs = List.of("10.20.0.0/16");
        state.recordLiveProfile("autobot00", live, Instant.now());
        state.close();

        ProxyIdentityClient.LoginProfile restored =
                new ProxyAccessState(file.toFile())
                        .cachedProfile("autobot00", Duration.ZERO, Instant.now());
        assertEquals(true, restored.bot);
        assertEquals(List.of("10.20.0.0/16"), restored.allowedCidrs);
    }

    private static ProxyIdentityClient.LoginProfile profile(
            String username, String status, String uuid) {
        ProxyIdentityClient.LoginProfile profile = new ProxyIdentityClient.LoginProfile();
        profile.username = username;
        profile.status = status;
        profile.uuid = uuid;
        return profile;
    }

    private static ProxyIdentityClient.ProxyBan ban(
            String username, String reason, String expiresAt) {
        ProxyIdentityClient.ProxyBan ban = new ProxyIdentityClient.ProxyBan();
        ban.username = username;
        ban.reason = reason;
        ban.expiresAt = expiresAt;
        return ban;
    }

    @Test
    void concurrentLoginsCoalesceAndClosePersistsEveryEntry() throws Exception {
        Path file = tempDirectory.resolve("coalesced.properties");
        var writes = new java.util.concurrent.atomic.AtomicInteger();
        var target =
                new java.io.File(file.toString()) {
                    @Override
                    public Path toPath() {
                        writes.incrementAndGet();
                        return super.toPath();
                    }
                };
        var state = new ProxyAccessState(target, 60000);
        try (state) {
            java.util.stream.IntStream.range(0, 128)
                    .parallel()
                    .forEach(
                            i -> {
                                String name = "User" + i;
                                state.recordLiveProfile(
                                        name, profile(name, "ALLOWED", UUID), Instant.now());
                                assertEquals(
                                        UUID,
                                        state.cachedProfile(name, Duration.ZERO, Instant.now())
                                                .uuid);
                            });
            assertFalse(java.nio.file.Files.exists(file));
            assertEquals(0, writes.get());
        }
        assertEquals(1, writes.get());
        try (var restored = new ProxyAccessState(file.toFile())) {
            for (int i = 0; i < 128; i++)
                assertEquals(
                        UUID,
                        restored.cachedProfile("User" + i, Duration.ZERO, Instant.now()).uuid);
        }
    }

    @Test
    void backgroundFlushAndDurableTransitionsCannotOverwriteEachOther() throws Exception {
        Path file = tempDirectory.resolve("background.properties");
        try (var state = new ProxyAccessState(file.toFile(), 5)) {
            state.recordLiveProfile("User", profile("User", "ALLOWED", UUID), Instant.now());
            long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            while (!java.nio.file.Files.exists(file) && System.nanoTime() < deadline)
                Thread.sleep(5);
            assertTrue(java.nio.file.Files.isRegularFile(file));
            state.recordLiveProfile("User", profile("User", "ALLOWED", UUID), Instant.now());
            var snapshot = new ProxyIdentityClient.ProxyBanSnapshot();
            snapshot.nextCursor = "12";
            snapshot.maintenance = false;
            snapshot.bans = List.of();
            snapshot.profiles = List.of(profile("User", "REVOKED", null));
            state.replaceSnapshot(snapshot, Instant.now());
        }
        try (var restored = new ProxyAccessState(file.toFile())) {
            assertEquals(
                    "REVOKED", restored.cachedProfile("User", Duration.ZERO, Instant.now()).status);
            assertEquals("12", restored.cursor());
        }
    }

    @Test
    void readersSeeCompleteOldSnapshotWhileNewSnapshotIsSaving() throws Exception {
        var writing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var target =
                new java.io.File(tempDirectory.resolve("reads.properties").toString()) {
                    @Override
                    public Path toPath() {
                        if (isFile()) {
                            writing.countDown();
                            try {
                                if (!release.await(5, TimeUnit.SECONDS))
                                    throw new AssertionError("Readers blocked on disk");
                            } catch (InterruptedException ex) {
                                throw new AssertionError(ex);
                            }
                        }
                        return super.toPath();
                    }
                };
        try (var state = new ProxyAccessState(target);
                var executor = Executors.newSingleThreadExecutor()) {
            var snapshot = new ProxyIdentityClient.ProxyBanSnapshot();
            snapshot.maintenance = false;
            snapshot.bans = List.of();
            snapshot.nextCursor = "1";
            snapshot.profiles = List.of(profile("User", "ALLOWED", UUID));
            state.replaceSnapshot(snapshot, Instant.now());
            snapshot.nextCursor = "2";
            snapshot.profiles = List.of(profile("User", "REVOKED", null));
            var transition =
                    executor.submit(
                            () -> {
                                state.replaceSnapshot(snapshot, Instant.now());
                                return null;
                            });
            try {
                assertTrue(writing.await(2, TimeUnit.SECONDS));
                assertTrue(state.initialized());
                assertEquals("1", state.cursor());
                assertEquals(
                        "ALLOWED",
                        state.cachedProfile("User", Duration.ZERO, Instant.now()).status);
            } finally {
                release.countDown();
            }
            transition.get(2, TimeUnit.SECONDS);
            assertEquals("2", state.cursor());
            assertEquals(
                    "REVOKED", state.cachedProfile("User", Duration.ZERO, Instant.now()).status);
        }
    }
}
