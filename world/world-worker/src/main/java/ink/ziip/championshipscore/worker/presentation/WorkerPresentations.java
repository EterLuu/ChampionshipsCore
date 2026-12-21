package ink.ziip.championshipscore.worker.presentation;

import ink.ziip.championshipscore.protocol.model.PresentationBundle;
import ink.ziip.championshipscore.protocol.transport.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/** Hydrate before admission and hash validation, off the global and entity threads. */
public final class WorkerPresentations implements DeliveryHandler<MatchInboundMessage> {
    private final Map<String, PresentationBundle> cache = new LinkedHashMap<>();
    private final Function<String, CompletionStage<PresentationBundle>> fetch;
    private final DeliveryHandler<MatchInboundMessage> next;

    public WorkerPresentations(
            Function<String, CompletionStage<PresentationBundle>> fetch,
            DeliveryHandler<MatchInboundMessage> next) {
        this.fetch = fetch;
        this.next = next;
    }

    @Override
    public CompletionStage<DeliveryDisposition> handle(
            InboundDelivery<MatchInboundMessage> delivery) {
        if (!(delivery.payload() instanceof MatchInboundMessage.Manifest envelope)
                || envelope.manifest().presentationBundleId() == null) return next.handle(delivery);
        var manifest = envelope.manifest();
        String id = manifest.presentationBundleId();
        var inline = manifest.payload().messages();
        PresentationBundle cached;
        synchronized (cache) {
            cached = cache.get(id);
        }
        CompletionStage<PresentationBundle> lookup =
                cached != null ? CompletableFuture.completedFuture(cached) : fetch.apply(id);
        return lookup.handle(
                        (bundle, error) -> {
                            if (bundle == null && !inline.isEmpty())
                                bundle = new PresentationBundle(id, inline);
                            return bundle;
                        })
                .thenCompose(
                        bundle -> {
                            if (bundle == null || !id.equals(bundle.bundleId()))
                                return CompletableFuture.completedFuture(DeliveryDisposition.RETRY);
                            synchronized (cache) {
                                cache.put(id, bundle);
                                if (cache.size() > 32)
                                    cache.remove(cache.keySet().iterator().next());
                            }
                            var hydrated = manifest.withPresentation(null, bundle.messages());
                            return next.handle(
                                    new InboundDelivery<>(
                                            delivery.stream(),
                                            delivery.streamEntryId(),
                                            delivery.deliveryCount(),
                                            delivery.reclaimed(),
                                            new MatchInboundMessage.Manifest(
                                                    envelope.messageId(), hydrated)));
                        });
    }
}
