package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey.Shape;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey.Spot;
import ink.ziip.championshipscore.games.iamnotarobot.model.ButtonHunt.Button;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.FaceAttachable.AttachedFace;
import org.bukkit.block.data.type.Switch;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** The only park survey operations that need the main thread. */
public final class ParkScene implements ParkSurvey.Scene {
    final List<Cell> buttons = new ArrayList<>();
    private final World world;
    private final Vector delta;

    public ParkScene(World world, Vector delta) {
        this.world = world;
        this.delta = delta;
    }

    static boolean air(Material type) {
        return type == Material.AIR || type == Material.CAVE_AIR;
    }

    public Block block(Cell cell) {
        return world.getBlockAt(
                cell.x() + delta.getBlockX(),
                cell.y() + delta.getBlockY(),
                cell.z() + delta.getBlockZ());
    }

    public static Switch state(Material type, Spot spot) {
        var data = (Switch) type.createBlockData();
        data.setAttachedFace(
                switch (spot.normal()) {
                    case UP -> AttachedFace.FLOOR;
                    case DOWN -> AttachedFace.CEILING;
                    default -> AttachedFace.WALL;
                });
        data.setFacing(spot.facing());
        return data;
    }

    public boolean supports(Button button) {
        var block = block(button.spot().cell());
        return air(block.getType())
                && state(button.color().material, button.spot()).isSupported(block);
    }

    @Override
    public Shape read(int x, int y, int z) {
        var b = block(new Cell(x, y, z));
        Material type = b.getType();
        if (air(type)) return Shape.AIR;
        if (type.name().endsWith("_BUTTON")) buttons.add(new Cell(x, y, z));
        var data = b.getBlockData();
        var sturdy = EnumSet.noneOf(BlockFace.class);
        for (var face : ParkSurvey.FACES)
            if (data.isFaceSturdy(face, BlockSupport.FULL)) sturdy.add(face);
        return new Shape(false, sturdy, b.getCollisionShape().getBoundingBoxes());
    }

    @Override
    public boolean clear(Vector eye, Vector target) {
        var line = target.clone().subtract(eye);
        return world.rayTraceBlocks(
                        eye.clone().add(delta).toLocation(world),
                        line,
                        line.length() - .0001,
                        FluidCollisionMode.NEVER,
                        false)
                == null;
    }
}
