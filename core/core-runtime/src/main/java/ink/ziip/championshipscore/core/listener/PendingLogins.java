package ink.ziip.championshipscore.core.listener;

import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.core.test.TestIdentityRegistry.BindingSnapshot;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.net.SocketAddress;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Carries one verified pre-login result across Paper's login and game connections. */
final class PendingLogins {
    private static final long MAX_AGE = TimeUnit.MINUTES.toNanos(2);

    private record Connection(UUID id, SocketAddress peer) {}

    private record Pending(Login login, long created, boolean exempt) {}

    private final LinkedHashMap<Connection, Pending> pending = new LinkedHashMap<>();

    private final Map<UUID, Player> online = new HashMap<>();

    synchronized void joined(UUID id, Player player) {
        online.put(id, player);
    }

    synchronized void quit(UUID id, Player player) {
        if (online.get(id) == player) online.remove(id);
    }

    sealed interface Login permits Formal, Test {
        String name();
    }

    record Formal(PlayerIdentityMigrationResult identity) implements Login {
        @Override
        public String name() {
            return identity.username();
        }
    }

    record Test(BindingSnapshot binding) implements Login {
        @Override
        public String name() {
            return binding.username();
        }
    }

    void accept(UUID id, SocketAddress peer, Login login, long now) {
        reserve(id, peer, login, now, Integer.MAX_VALUE, false);
    }

    synchronized boolean reserve(
            UUID id, SocketAddress peer, Login login, long now, int limit, boolean exempt) {
        if (login instanceof Formal(var identity)
                && (!identity.successful() || !id.equals(identity.currentUuid())))
            throw new IllegalArgumentException("Invalid pre-login identity");
        if (login instanceof Test(var binding) && !id.equals(binding.observedUuid()))
            throw new IllegalArgumentException("Test lease belongs to another login");
        expire(now);
        var key = new Connection(id, peer);
        pending.remove(key);
        if (!exempt
                && online.size() + pending.values().stream().filter(p -> !p.exempt()).count()
                        >= limit) return false;
        pending.put(key, new Pending(login, now, exempt));
        return true;
    }

    synchronized void cancel(UUID id, SocketAddress peer) {
        pending.remove(new Connection(id, peer));
    }

    synchronized @Nullable Login join(
            UUID id, SocketAddress peer, String name, Player player, long now) {
        Login login = consume(id, peer, name, now);
        if (login != null) joined(id, player);
        return login;
    }

    synchronized @Nullable Login consume(UUID id, SocketAddress peer, String name, long now) {
        expire(now);
        var result = pending.remove(new Connection(id, peer));
        return result != null && result.login().name().equalsIgnoreCase(name)
                ? result.login()
                : null;
    }

    private void expire(long now) {
        while (!pending.isEmpty() && now - pending.firstEntry().getValue().created() >= MAX_AGE)
            pending.pollFirstEntry();
    }
}
