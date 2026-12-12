package ink.ziip.championshipscore.api.game.bingo.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.bingo.gui.BingoCardMapRenderer;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class BingoCardViewsTest {
    @Test
    void releasesRoundRenderersAndReusesOnlyThePeakNumberOfViews() throws Exception {
        var serverField = field(Bukkit.class, "server");
        var previous = serverField.get(null);
        var allocated = new ArrayList<MapView>();
        Server server =
                proxy(
                        Server.class,
                        (p, m, a) -> {
                            assertEquals("createMap", m.getName());
                            var renderers = new ArrayList<MapRenderer>();
                            var view =
                                    proxy(
                                            MapView.class,
                                            (v, method, args) ->
                                                    switch (method.getName()) {
                                                        case "getRenderers" ->
                                                                List.copyOf(renderers);
                                                        case "addRenderer" -> {
                                                            renderers.add((MapRenderer) args[0]);
                                                            yield null;
                                                        }
                                                        case "removeRenderer" ->
                                                                renderers.remove(args[0]);
                                                        default ->
                                                                throw new AssertionError(
                                                                        method.getName());
                                                    });
                            allocated.add(view);
                            return view;
                        });
        try {
            serverField.set(null, server);
            var views = new BingoCardViews();
            for (int size : List.of(3, 1, 4, 2, 4)) {
                for (int i = 0; i < size; i++) {
                    var view = views.allocate(null);
                    assertSame(allocated.get(i), view);
                    view.addRenderer(allocate(BingoCardMapRenderer.class));
                }
                views.release();
                views.release();
                assertTrue(allocated.stream().allMatch(view -> view.getRenderers().isEmpty()));
            }
            assertEquals(4, allocated.size());
        } finally {
            serverField.set(null, previous);
        }
    }
}
