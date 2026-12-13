package ink.ziip.championshipscore.api.game.buildmart.mechanics;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapCursor;
import org.bukkit.map.MapCursorCollection;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Renders the existing map image plus viewer and teammate cursors, separately for each viewer. */
public final class BuildMartSelfMapRenderer extends MapRenderer {
    public record CursorPlacement(
            byte x, byte z, byte rotation, boolean inBounds, boolean self, String label) {}

    private static final Function<Player, List<Player>> NO_TEAMMATES = ignored -> List.of();
    private final List<MapRenderer> backgrounds;
    private volatile Function<Player, List<Player>> teammates;

    private BuildMartSelfMapRenderer(
            List<MapRenderer> backgrounds, Function<Player, List<Player>> teammates) {
        super(true);
        this.backgrounds = backgrounds;
        this.teammates = teammates == null ? NO_TEAMMATES : teammates;
    }

    public static void attach(MapView view, World world) {
        attach(view, world, NO_TEAMMATES);
    }

    public static void attach(
            MapView view, World world, Function<Player, List<Player>> teammatesProvider) {
        // Saved map 183 predates the renamed/cloned Build Mart world; its old world can be absent.
        view.setWorld(world);
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
        Function<Player, List<Player>> provider =
                teammatesProvider == null ? NO_TEAMMATES : teammatesProvider;
        for (MapRenderer existing : view.getRenderers()) {
            if (existing instanceof BuildMartSelfMapRenderer renderer) {
                renderer.teammates = provider;
                return;
            }
        }
        List<MapRenderer> backgrounds = List.copyOf(view.getRenderers());
        backgrounds.forEach(view::removeRenderer);
        view.addRenderer(new BuildMartSelfMapRenderer(backgrounds, provider));
    }

    public static void detach(MapView view) {
        for (MapRenderer renderer : List.copyOf(view.getRenderers())) {
            if (renderer instanceof BuildMartSelfMapRenderer self) {
                view.removeRenderer(self);
                self.backgrounds.forEach(view::addRenderer);
            }
        }
    }

    public static CursorPlacement project(
            double posX,
            double posZ,
            float yaw,
            int centerX,
            int centerZ,
            int scaleValue,
            boolean self,
            String label) {
        int scale = 1 << scaleValue;
        double x = (posX - centerX) / scale;
        double z = (posZ - centerZ) / scale;
        byte cursorX = (byte) Math.clamp(Math.round(x * 2), -128, 127);
        byte cursorZ = (byte) Math.clamp(Math.round(z * 2), -128, 127);
        byte rotation = (byte) Math.floorMod(Math.round(yaw * 16.0F / 360.0F), 16);
        boolean inBounds = Math.abs(x) <= 63 && Math.abs(z) <= 63;
        return new CursorPlacement(cursorX, cursorZ, rotation, inBounds, self, label);
    }

    @Override
    public void render(@NotNull MapView view, @NotNull MapCanvas canvas, @NotNull Player player) {
        // Bukkit merges cursors from separate renderer layers. Render the image in this same layer
        // before replacing its cursors, so stale vanilla/player decorations cannot leak through.
        for (MapRenderer background : backgrounds) background.render(view, canvas, player);
        MapCursorCollection cursors = new MapCursorCollection();
        World mapWorld = view.getWorld();
        if (mapWorld != null && mapWorld.equals(player.getWorld())) {
            int centerX = view.getCenterX();
            int centerZ = view.getCenterZ();
            int scaleValue = view.getScale().getValue();
            List<Player> allies = new ArrayList<>();
            try {
                List<Player> resolved = teammates.apply(player);
                if (resolved != null) allies.addAll(resolved);
            } catch (RuntimeException ignored) {
                // Keep self cursor rendering even if team snapshot is transiently unavailable.
            }
            for (Player ally : allies) {
                if (ally == null
                        || ally.getUniqueId().equals(player.getUniqueId())
                        || !ally.isOnline()
                        || !mapWorld.equals(ally.getWorld())) continue;
                CursorPlacement placed =
                        project(
                                ally.getX(),
                                ally.getZ(),
                                ally.getYaw(),
                                centerX,
                                centerZ,
                                scaleValue,
                                false,
                                ally.getName());
                MapCursor.Type type =
                        placed.inBounds() ? MapCursor.Type.FRAME : MapCursor.Type.PLAYER_OFF_MAP;
                cursors.addCursor(
                        new MapCursor(
                                placed.x(),
                                placed.z(),
                                placed.rotation(),
                                type,
                                true,
                                Component.text(placed.label(), TextColor.color(0x31E061))));
            }
            // Render viewer last so self stays on top of teammate markers.
            CursorPlacement self =
                    project(
                            player.getX(),
                            player.getZ(),
                            player.getYaw(),
                            centerX,
                            centerZ,
                            scaleValue,
                            true,
                            null);
            MapCursor.Type selfType =
                    self.inBounds() ? MapCursor.Type.RED_MARKER : MapCursor.Type.PLAYER_OFF_MAP;
            cursors.addCursor(new MapCursor(self.x(), self.z(), self.rotation(), selfType, true));
        }
        canvas.setCursors(cursors);
    }
}
