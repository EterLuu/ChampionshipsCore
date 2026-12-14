package ink.ziip.championshipscore.core.game.spectate;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import java.util.*;

class SpectatorInventoryRefreshTest {
    private final UUID id = UUID.randomUUID();
    private UUID token = UUID.randomUUID();
    private final List<Runnable> scheduled = new ArrayList<>();
    private int sent;
    private boolean reject;
    private Player current = player();
    private final SpectatorInventoryRefresh requests =
            new SpectatorInventoryRefresh(
                    r -> {
                        if (reject) throw new IllegalStateException();
                        scheduled.add(r);
                        return proxy(
                                BukkitTask.class,
                                (p, m, a) -> {
                                    scheduled.remove(r);
                                    return null;
                                });
                    },
                    (p, key) -> p == current && token.equals(key));

    private Player player() {
        return proxy(
                Player.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> id;
                            case "updateInventory" -> {
                                sent++;
                                yield null;
                            }
                            default -> throw new AssertionError(m.getName());
                        });
    }

    @Test
    void burstCollapsesAndNewConnectionAndNewSessionInvalidateOldWork() {
        for (int i = 0; i < 64; i++) requests.request(current, token);
        assertEquals(1, scheduled.size());
        scheduled.removeFirst().run();
        assertEquals(1, sent);
        requests.request(current, token);
        current = player();
        scheduled.removeFirst().run();
        requests.request(current, token);
        token = UUID.randomUUID();
        scheduled.removeFirst().run();
        assertEquals(1, sent);
    }

    @Test
    void closeAndQuitForgetPendingWorkAndRejectionIsRetryable() {
        reject = true;
        assertThrows(IllegalStateException.class, () -> requests.request(current, token));
        reject = false;
        requests.request(current, token);
        requests.forget(id);
        scheduled.removeFirst().run();
        requests.request(current, token);
        requests.clear();
        assertTrue(scheduled.isEmpty());
        assertEquals(0, sent);
    }
}
