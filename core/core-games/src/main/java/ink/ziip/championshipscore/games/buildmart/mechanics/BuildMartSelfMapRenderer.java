package ink.ziip.championshipscore.games.buildmart.mechanics;

/** Quantizes player positions into vanilla map cursor coordinates. */
public final class BuildMartSelfMapRenderer {
    private BuildMartSelfMapRenderer() {}

    public record CursorPlacement(
            byte x, byte z, byte rotation, boolean inBounds, boolean self, String label) {}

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
}
