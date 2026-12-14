package ink.ziip.championshipscore.platform.bukkit.scoreboard;

import static org.junit.jupiter.api.Assertions.*;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class SharedSidebarTest {
    private static final class TestBoard implements SharedSidebar.Board {
        boolean broken;
        boolean deleted;
        int updates;

        public void update(Component title, List<Component> lines) {
            assertFalse(deleted);
            if (broken) throw new IllegalStateException("send failed");
            updates++;
        }

        public void delete() {
            deleted = true;
        }
    }

    @Test
    void aBrokenViewerIsDisposedAndCanRecoverWithoutInterruptingOthers() {
        var affected = connection(UUID.randomUUID());
        var other = connection(UUID.randomUUID());
        var warnings = new ArrayList<String>();
        var healthy = new TestBoard();
        var attempts = new ArrayList<TestBoard>();
        var sidebar =
                new SharedSidebar(
                        "test",
                        Component.empty(),
                        warnings::add,
                        player -> {
                            if (player == other) return healthy;
                            var board = new TestBoard();
                            board.broken = attempts.size() == 1;
                            attempts.add(board);
                            return board;
                        });
        sidebar.show(other);
        sidebar.show(affected);
        attempts.getFirst().broken = true;
        sidebar.show(affected);
        assertFalse(sidebar.isShown(affected));
        assertTrue(attempts.getFirst().deleted);
        sidebar.refresh(affected);
        assertTrue(attempts.getLast().deleted);
        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains(affected.getUniqueId().toString()));
        sidebar.refresh(other);
        assertTrue(sidebar.isShown(other));
        assertFalse(healthy.deleted);
        assertEquals(2, healthy.updates);
        sidebar.render(affected, Component.text("Recovered"), List.of());
        assertTrue(sidebar.isShown(affected));
        assertEquals(3, attempts.size());
        sidebar.hideAll();
        assertTrue(healthy.deleted);
        assertTrue(attempts.getLast().deleted);
    }

    @Test
    void staleQuitCannotDeleteTheBoardOfAnotherConnection() {
        UUID id = UUID.randomUUID();
        Player previous = connection(id);
        Player current = connection(id);
        var sidebar =
                new SharedSidebar(
                        "test",
                        Component.empty(),
                        message -> fail(message),
                        player -> new TestBoard());
        sidebar.show(previous);
        sidebar.show(current);
        assertFalse(sidebar.isShown(previous));
        sidebar.hide(previous);
        assertTrue(sidebar.isShown(current));
    }

    private static Player connection(UUID id) {
        return (Player)
                Proxy.newProxyInstance(
                        Player.class.getClassLoader(),
                        new Class<?>[] {Player.class},
                        (player, method, args) -> {
                            assertEquals("getUniqueId", method.getName());
                            return id;
                        });
    }
}
