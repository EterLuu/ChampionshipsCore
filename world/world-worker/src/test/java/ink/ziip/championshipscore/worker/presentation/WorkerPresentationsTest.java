package ink.ziip.championshipscore.worker.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.model.PresentationBundle;
import ink.ziip.championshipscore.protocol.transport.*;
import ink.ziip.championshipscore.worker.support.WorkerPresentationFixture;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

class WorkerPresentationsTest {
    @Test
    void hydrateOnceBeforeAdmissionAndUseInlineOnMiss() {
        var original = WorkerPresentationFixture.manifest(3, BingoRemix.NONE, Map.of());
        var bundle = PresentationBundle.of(original.runtimeRules().presentation().messages());
        for (boolean miss : List.of(false, true)) {
            var calls = new AtomicInteger();
            var handler =
                    new WorkerPresentations(
                            id -> {
                                calls.incrementAndGet();
                                assertEquals(bundle.bundleId(), id);
                                return CompletableFuture.completedFuture(miss ? null : bundle);
                            },
                            delivery -> {
                                assertEquals(
                                        original,
                                        ((MatchInboundMessage.Manifest) delivery.payload())
                                                .manifest());
                                return CompletableFuture.completedFuture(DeliveryDisposition.ACK);
                            });
            for (int index = 0; index < 2; index++) {
                var manifest =
                        original.withPresentation(
                                bundle.bundleId(),
                                miss && index == 0 ? bundle.messages() : Map.of());
                var payload = new MatchInboundMessage.Manifest(UUID.randomUUID(), manifest);
                assertEquals(
                        DeliveryDisposition.ACK,
                        handler.handle(new InboundDelivery<>("stream", "id", 1, false, payload))
                                .toCompletableFuture()
                                .join());
            }
            assertEquals(1, calls.get());
        }
    }
}
