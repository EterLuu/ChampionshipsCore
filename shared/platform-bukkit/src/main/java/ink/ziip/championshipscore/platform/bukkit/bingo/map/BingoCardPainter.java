package ink.ziip.championshipscore.platform.bukkit.bingo.map;

import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.platform.bukkit.map.VirtualMapChannel;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;

import io.papermc.paper.advancement.AdvancementDisplay;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.Statistic;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * Shared 128px map layout. Adapters supply the task at each displayed slot and the ordered claims.
 */
public final class BingoCardPainter {
    public enum Badge {
        NONE,
        ANY,
        ALL
    }

    private static final int MAX_TEAMS = 6;
    private final byte[] canvas = new byte[128 * 128];

    public void flush(VirtualMapChannel channel) {
        channel.updatePixels(canvas);
    }

    private final int width;
    private final int offset;

    public BingoCardPainter(int width) {
        this.width = width;
        offset = (5 - width) / 2;
    }

    public void background() {
        var image = TaskImageAtlas.background();
        if (image != null && image.getWidth() == 128 && image.getHeight() == 128)
            System.arraycopy(MapColorMatcher.indices(image), 0, canvas, 0, canvas.length);
        else {
            java.util.Arrays.fill(canvas, (byte) 0);
            drawImage(canvas, 0, 0, image);
        }
    }

    private int column(int slot) {
        return slot % width + offset;
    }

    private int row(int slot) {
        return slot / width + offset;
    }

    public void blocked(int slot, boolean locked, BingoTaskPresentation theme) {
        var state =
                locked ? BingoTaskPresentation.State.LOCKED : BingoTaskPresentation.State.HIDDEN;
        var key = BingoTaskItems.material(theme.states().get(state).material()).key();
        item(slot, key, Badge.NONE, 1);
    }

    public void item(int slot, Key key, Badge badge, int amount) {
        paint(slot, TaskImageAtlas.imageFor(key), badge, amount, false);
    }

    public void advancement(int slot, Key key, AdvancementDisplay.Frame type) {
        var frame = TaskImageAtlas.advancementFrame(type);
        int x = column(slot) * 24 + 4, y = row(slot) * 24 + 4;
        if (frame != null) drawImageClipped(canvas, x - 1, y - 1, frame, x, y, 24, 24);
        item(slot, key, Badge.NONE, 1);
    }

    public void potion(int slot, Key fallback, String form, String effect, int amount) {
        var image = TaskImageAtlas.potionImageFor(form, effect);
        paint(
                slot,
                image == null ? TaskImageAtlas.imageFor(fallback) : image,
                Badge.NONE,
                amount,
                false);
    }

    public void statistic(int slot, Key subject, Statistic type, boolean any, int amount) {
        var image =
                any
                        ? TaskImageAtlas.statisticCell(subject, (BufferedImage) null)
                        : TaskImageAtlas.statisticCell(subject, type);
        paint(slot, image, any ? Badge.ANY : Badge.NONE, amount, true);
    }

    public void event(
            int slot, Key subject, Key badgeKey, boolean greenCheck, boolean any, int amount) {
        BufferedImage badge = null;
        if (!any) {
            if (greenCheck) badge = TaskImageAtlas.checkBadge();
            if (badge == null && badgeKey != null) badge = TaskImageAtlas.eventBadgeImage(badgeKey);
        }
        paint(
                slot,
                TaskImageAtlas.eventCell(subject, badge),
                any ? Badge.ANY : Badge.NONE,
                amount > 1 ? amount : 0,
                true);
    }

    private void paint(int slot, BufferedImage image, Badge badge, int amount, boolean framed) {
        int x = column(slot) * 24 + 4, y = row(slot) * 24 + 4;
        int inset = framed ? 0 : 1;
        drawImage(canvas, x + inset, y + inset, image);
        if (badge != Badge.NONE)
            drawWordBadge(canvas, x, y, badge == Badge.ANY ? ANY_GLYPHS : ALL_GLYPHS);
        if (amount > 1 || (framed && amount == 1))
            TaskCellLayout.drawAmount(canvas, column(slot), row(slot), amount, framed);
    }

    /** Own completion always fills the ring, even when it came after the six visible teams. */
    public <T> void border(
            int slot, List<T> claims, Predicate<T> own, Function<T, TextColor> color, int tiers) {
        if (claims.isEmpty()) return;
        int limit = tiers > 0 ? Math.min(MAX_TEAMS, tiers) : MAX_TEAMS;
        byte[] colors = new byte[limit];
        int filled = 0;
        for (var claim : claims) {
            boolean mine = own.test(claim);
            if (!mine && filled >= limit) continue;
            TextColor value = color.apply(claim);
            if (value == null) continue;
            if (mine) {
                colors[0] = palette(value);
                filled = 1;
                limit = 1;
                break;
            }
            colors[filled++] = palette(value);
        }
        if (filled == 0) return;
        int segments = tiers > 0 ? limit : filled;
        int gridX = column(slot), gridY = row(slot);
        final int ox = gridX * 24 + 4, oy = gridY * 24 + 4, size = 24;
        final int inset = 1, thickness = 2;
        final int lo = inset, hi = size - inset;
        double cx = ox + size / 2.0 - 0.5, cy = oy + size / 2.0 - 0.5;
        for (int dy = lo; dy < hi; dy++) {
            for (int dx = lo; dx < hi; dx++) {
                boolean onRing =
                        dx < lo + thickness
                                || dx >= hi - thickness
                                || dy < lo + thickness
                                || dy >= hi - thickness;
                if (!onRing) continue;
                if (segments == 1) {
                    pixel(canvas, ox + dx, oy + dy, colors[0]);
                    continue;
                }
                double angle = Math.atan2((oy + dy) - cy, (ox + dx) - cx);
                double normalized = (angle + Math.PI / 2) / (2 * Math.PI);
                normalized -= Math.floor(normalized);
                int segment = (int) (normalized * segments) % segments;
                if (segment < filled) pixel(canvas, ox + dx, oy + dy, colors[segment]);
            }
        }
    }

    private static byte palette(TextColor color) {
        return MapColorMatcher.matchColor(color.red(), color.green(), color.blue());
    }

    public void highlight(TextColor team, IntPredicate completed) {
        byte color = palette(team);
        for (int i = 0; i < width * width; i++)
            if (completed.test(i)) drawHaloAndHatch(canvas, column(i), row(i), color);
    }

    public void lines(TextColor team, IntPredicate completed) {
        byte color = palette(team);
        for (int i = 0; i < width; i++) {
            line(i * width, 1, completed, color);
            line(i, width, completed, color);
        }
        line(0, width + 1, completed, color);
        line(width - 1, width - 1, completed, color);
    }

    private void line(int first, int step, IntPredicate completed, byte color) {
        for (int i = 0; i < width; i++) if (!completed.test(first + i * step)) return;
        int last = first + step * (width - 1);
        int startX = (first % width + offset) * 24 + 16;
        int startY = (first / width + offset) * 24 + 16;
        int endX = (last % width + offset) * 24 + 16;
        int endY = (last / width + offset) * 24 + 16;
        int dx = endX - startX, dy = endY - startY;
        double length = Math.hypot(dx, dy);
        if (length < 1) return;
        double extend = 8.0;
        int extendedStartX = (int) Math.round(startX - dx / length * extend);
        int extendedStartY = (int) Math.round(startY - dy / length * extend);
        int extendedEndX = (int) Math.round(endX + dx / length * extend);
        int extendedEndY = (int) Math.round(endY + dy / length * extend);
        long seed = ((long) first * 73856093L) ^ ((long) last * 19349663L);
        drawScribbleLine(
                canvas, extendedStartX, extendedStartY, extendedEndX, extendedEndY, color, 3, seed);
    }

    private static final int GLYPH_W = 4;
    private static final int GLYPH_H = 5;
    private static final int GLYPH_GAP = 1;
    private static final int[][] ANY_GLYPHS = {
        {0b0110, 0b1001, 0b1111, 0b1001, 0b1001},
        {0b1001, 0b1101, 0b1011, 0b1001, 0b1001},
        {0b1001, 0b1001, 0b0110, 0b0010, 0b0010},
    };
    private static final int[][] ALL_GLYPHS = {
        {0b0110, 0b1001, 0b1111, 0b1001, 0b1001},
        {0b1000, 0b1000, 0b1000, 0b1000, 0b1111},
        {0b1000, 0b1000, 0b1000, 0b1000, 0b1111},
    };

    private static void drawWordBadge(byte[] canvas, int x, int y, int[][] glyphs) {
        byte foreground = MapColorMatcher.matchColor(255, 221, 85);
        byte shadow = MapColorMatcher.matchColor(28, 28, 30);
        int total = glyphs.length * GLYPH_W + (glyphs.length - 1) * GLYPH_GAP;
        int startX = x + (24 - total) / 2;
        int startY = y + 2;
        for (int pass = 0; pass < 2; pass++) {
            byte color = pass == 0 ? shadow : foreground;
            int nudgeX = pass == 0 ? 1 : 0;
            int nudgeY = pass == 0 ? 1 : 0;
            for (int glyphIndex = 0; glyphIndex < glyphs.length; glyphIndex++) {
                int glyphX = startX + glyphIndex * (GLYPH_W + GLYPH_GAP);
                int[] glyph = glyphs[glyphIndex];
                for (int row = 0; row < GLYPH_H; row++) {
                    for (int column = 0; column < GLYPH_W; column++) {
                        if ((glyph[row] & (1 << (GLYPH_W - 1 - column))) == 0) continue;
                        pixel(canvas, glyphX + column + nudgeX, startY + row + nudgeY, color);
                    }
                }
            }
        }
    }

    private static void drawImage(byte[] canvas, int x, int y, BufferedImage image) {
        if (image == null) return;
        byte[] colors = MapColorMatcher.indices(image);
        for (int iy = 0; iy < image.getHeight(); iy++) {
            for (int ix = 0; ix < image.getWidth(); ix++) {
                byte color = colors[iy * image.getWidth() + ix];
                if (color != MapColorMatcher.TRANSPARENT) pixel(canvas, x + ix, y + iy, color);
            }
        }
    }

    private static void drawImageClipped(
            byte[] canvas,
            int x,
            int y,
            BufferedImage image,
            int clipX,
            int clipY,
            int clipWidth,
            int clipHeight) {
        byte[] colors = MapColorMatcher.indices(image);
        for (int imageY = 0; imageY < image.getHeight(); imageY++) {
            int pixelY = y + imageY;
            if (pixelY < clipY || pixelY >= clipY + clipHeight) continue;
            for (int imageX = 0; imageX < image.getWidth(); imageX++) {
                int pixelX = x + imageX;
                if (pixelX < clipX || pixelX >= clipX + clipWidth) continue;
                byte color = colors[imageY * image.getWidth() + imageX];
                if (color != MapColorMatcher.TRANSPARENT) pixel(canvas, pixelX, pixelY, color);
            }
        }
    }

    private static void drawScribbleLine(
            byte[] canvas, int x1, int y1, int x2, int y2, byte color, int radius, long seed) {
        double dx = x2 - x1, dy = y2 - y1;
        double length = Math.hypot(dx, dy);
        if (length < 1) return;
        double normalX = -dy / length, normalY = dx / length;
        int steps = (int) Math.ceil(length * 2);
        long state = seed == 0 ? 1 : seed;
        for (int step = 0; step <= steps; step++) {
            double progress = (double) step / steps;
            state ^= state << 13;
            state ^= state >>> 7;
            state ^= state << 17;
            double wobble = ((state & 0x3) - 1.5) * 0.6;
            int centerX = (int) Math.round(x1 + dx * progress + normalX * wobble);
            int centerY = (int) Math.round(y1 + dy * progress + normalY * wobble);
            stampBrush(canvas, centerX, centerY, radius, color);
        }
    }

    private static void stampBrush(
            byte[] canvas, int centerX, int centerY, int radius, byte color) {
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dy * dy > radius * radius + radius) continue;
                pixel(canvas, centerX + dx, centerY + dy, color);
            }
        }
    }

    private static void drawHaloAndHatch(byte[] canvas, int gridX, int gridY, byte color) {
        final int originX = gridX * 24 + 4, originY = gridY * 24 + 4, size = 24;
        final int halo = 2;
        for (int dy = 1; dy < size - 1; dy++) {
            for (int dx = 1; dx < size - 1; dx++) {
                boolean onRing =
                        dx < 1 + halo
                                || dx >= size - 1 - halo
                                || dy < 1 + halo
                                || dy >= size - 1 - halo;
                if (onRing) pixel(canvas, originX + dx, originY + dy, color);
            }
        }
        for (int dy = 1 + halo; dy < size - 1 - halo; dy++) {
            for (int dx = 1 + halo; dx < size - 1 - halo; dx++) {
                if (((dx - dy) % 5 + 5) % 5 == 0) pixel(canvas, originX + dx, originY + dy, color);
            }
        }
    }

    private static void pixel(byte[] canvas, int x, int y, byte color) {
        if (x >= 0 && x < 128 && y >= 0 && y < 128) canvas[y * 128 + x] = color;
    }
}
