package ink.ziip.championshipscore.core.test.auth;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class TestLeaseNonceStoreTest {
    @TempDir Path directory;

    @Test
    void nonceRemainsConsumedAfterStoreRestart() {
        Path file = directory.resolve("test/lease-nonces.tsv");
        new TestLeaseNonceStore(file).consumeAll(java.util.List.of("abcdefghijklmnop"));

        assertThrows(
                IllegalStateException.class,
                () ->
                        new TestLeaseNonceStore(file)
                                .consumeAll(java.util.List.of("abcdefghijklmnop")));
    }

    @Test
    void duplicateInABatchDoesNotBurnTheOtherNonces() {
        for (var store :
                java.util.List.of(
                        new TestLeaseNonceStore(null),
                        new TestLeaseNonceStore(directory.resolve("batch.tsv")))) {
            String used = "abcdefghijklmnop";
            String fresh = "fresh-batch-nonce1";
            store.consumeAll(java.util.List.of(used));
            assertThrows(
                    IllegalStateException.class,
                    () -> store.consumeAll(java.util.List.of(fresh, used)));
            assertThrows(
                    IllegalStateException.class,
                    () -> store.consumeAll(java.util.List.of(fresh, fresh)));
            store.consumeAll(java.util.List.of(fresh, "fresh-batch-nonce2"));
            assertThrows(
                    IllegalStateException.class, () -> store.consumeAll(java.util.List.of(fresh)));
        }
        assertThrows(
                IllegalStateException.class,
                () ->
                        new TestLeaseNonceStore(directory.resolve("batch.tsv"))
                                .consumeAll(java.util.List.of("fresh-batch-nonce2")));
    }

    @Test
    void malformedNonceStateFailsClosed() throws Exception {
        Path file = directory.resolve("nonces.tsv");
        java.nio.file.Files.writeString(file, "CC_TEST_LEASE_NONCES_V1\ninvalid\n");

        assertThrows(
                IllegalStateException.class,
                () ->
                        new TestLeaseNonceStore(file)
                                .consumeAll(java.util.List.of("abcdefghijklmnop")));
    }
}
