package ink.ziip.championshipscore.protocol.transport;

import ink.ziip.championshipscore.protocol.model.PlayerRoute;

import java.util.concurrent.CompletionStage;

/**
 * Proxy-neutral player transfer port implemented by Bukkit plugin messages or a native proxy
 * adapter.
 */
@FunctionalInterface
public interface PlayerRoutingGateway {
    CompletionStage<RouteReceipt> route(PlayerRoute route);

    default CompletionStage<RouteReceipt> route(
            PlayerRoute route, java.util.function.BooleanSupplier current) {
        if (current.getAsBoolean()) return route(route);
        return java.util.concurrent.CompletableFuture.completedFuture(
                new RouteReceipt(route.playerId(), route.serverName(), false, "route-superseded"));
    }
}
