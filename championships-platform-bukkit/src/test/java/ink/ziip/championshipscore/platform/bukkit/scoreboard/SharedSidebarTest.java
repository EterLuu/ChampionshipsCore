package ink.ziip.championshipscore.platform.bukkit.scoreboard;

import static org.junit.jupiter.api.Assertions.*;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.UUID;

class SharedSidebarTest {
    @Test
    @SuppressWarnings("unchecked")
    void staleQuitCannotDeleteTheBoardOfAnotherConnection() throws ReflectiveOperationException {
        UUID id = UUID.randomUUID();
        Player previous = connection(id);
        Player current = connection(id);
        var sidebar = new SharedSidebar("test", Component.empty(), message -> fail(message));
        // Install an existing viewer without creating a native scoreboard on the test JVM.
        var viewers = SharedSidebar.class.getDeclaredField("viewers");
        viewers.setAccessible(true);
        var ctor =
                Class.forName(SharedSidebar.class.getName() + "$Viewer")
                        .getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        ((Map<UUID, Object>) viewers.get(sidebar)).put(id, ctor.newInstance(current, null));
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
