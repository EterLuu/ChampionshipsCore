package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.iamnotarobot.model.JointShape;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

import org.bukkit.Material;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

@Getter
@Accessors(fluent = true)
public final class JointPlaza {
    private static final int LOAD_LENGTH = 9;
    public static final Material BUTTON_IDLE = Material.RED_CONCRETE,
            BUTTON_PRESSED = Material.ORANGE_CONCRETE,
            LAMP_OFF = Material.LIGHT_GRAY_CONCRETE,
            LAMP_ON = Material.LIME_CONCRETE;

    public enum Side {
        WEST,
        EAST
    }

    public record Face(ConfiguredLocation point, double width, double height) {}

    private final BlockBox entrance, yard, exit, ejection, gray, white, displayBounds;
    private final List<ConfiguredLocation> spawns;
    private final int whiteBaseX, stroke, faceX;
    private final List<Cell> buttonCells;
    private final List<List<Cell>> roundLamps;
    private final Face title, status, progress, buttonLabel;
    private final BlockBox sweep, digZone, button;
    @Getter(AccessLevel.NONE)
    private final List<Cell> grayBlocks, whiteBlocks;

    static JointPlaza read(CourseReader reader, MapSettings settings) {
        var entrance = reader.floorArea(settings, "entrance");
        var yard = reader.box(settings, "yard");
        var exit = reader.gate(settings, "exit");
        var spawns = reader.spawns(settings, "spawns", yard);
        var ejection = reader.floorArea(settings, "ejection");
        var grayAnchor = reader.anchor(settings, "gray-load", -90);
        var whiteAnchor = reader.anchor(settings, "white-load", 90);
        var button = reader.anchor(settings, "button", 0, 180);
        var title = reader.point(settings, "title");
        var status = reader.point(settings, "status");
        var progress = reader.point(settings, "progress");
        if (!settings.valid() || reader.bounds() == null) return null;
        if (entrance.maxBlockZ() + 1 != yard.minBlockZ()) settings.reject("entrance");
        if (exit.minBlockZ() != yard.maxBlockZ() + 1) settings.reject("exit");
        if (!yard.contains(ejection)
                || ejection.minBlockY() != ejection.maxBlockY()
                || ejection.minBlockZ() != ejection.maxBlockZ()) settings.reject("ejection");
        var gray = load(grayAnchor);
        var white = load(whiteAnchor);
        if (!yard.contains(gray) || gray.minBlockX() <= yard.minBlockX())
            settings.reject("gray-load");
        if (!yard.contains(white)
                || white.maxBlockX() + 1 >= yard.maxBlockX()
                || whiteAnchor.x() <= grayAnchor.x()
                || grayAnchor.y() != whiteAnchor.y()
                || grayAnchor.z() != whiteAnchor.z()) settings.reject("white-load");
        if (!settings.valid()) return null;
        var plaza =
                new JointPlaza(
                        reader.bounds(),
                        entrance,
                        yard,
                        exit,
                        spawns,
                        ejection,
                        gray,
                        white,
                        button,
                        title,
                        status,
                        progress);
        if (!plaza.displayBounds.contains(title.toVector())) settings.reject("title");
        if (!plaza.displayBounds.contains(status.toVector())) settings.reject("status");
        if (!plaza.displayBounds.contains(progress.toVector())) settings.reject("progress");
        for (var pair : plaza.roundLamps)
            for (var lamp : pair)
                if (!yard.contains(lamp.x(), lamp.y(), lamp.z())) settings.reject("button");
        if (!reader.bounds().contains(plaza.buttonLabel.point.toVector()))
            settings.reject("button");
        return plaza;
    }

    private JointPlaza(
            BlockBox bounds,
            BlockBox entrance,
            BlockBox yard,
            BlockBox exit,
            List<ConfiguredLocation> spawns,
            BlockBox ejection,
            BlockBox gray,
            BlockBox white,
            ConfiguredLocation panel,
            ConfiguredLocation title,
            ConfiguredLocation status,
            ConfiguredLocation progress) {
        this.entrance = entrance;
        this.yard = yard;
        this.exit = exit;
        this.spawns = List.copyOf(spawns);
        this.ejection = ejection;
        displayBounds =
                new BlockBox(
                        bounds.min().setZ(entrance.minBlockZ()),
                        bounds.max().setZ(exit.maxBlockZ()));
        this.gray = gray;
        this.white = white;
        grayBlocks = Cell.blocks(gray);
        whiteBlocks = Cell.blocks(white);
        whiteBaseX = white.minBlockX() + JointShape.MAX_DEPTH;
        stroke = whiteBaseX - gray.maxBlockX() - 1;
        faceX = white.maxBlockX() + 1;
        int front = gray.maxBlockX() + 1 - JointShape.MAX_DEPTH;
        digZone = new BlockBox(gray.min().setX(front), gray.max());
        sweep = new BlockBox(digZone.min(), gray.max().setX(faceX).setY(yard.maxBlockY()));

        this.title = new Face(title, 5.4, .85);
        this.status = new Face(status, 4.4, .65);
        this.progress = new Face(progress, 4.4, .36);
        int x = (int) panel.x(), y = (int) panel.y(), z = (int) panel.z();
        int facing = panel.yaw() == 0 ? 1 : -1;
        button = new BlockBox(new Vector(x - 1, y - 1, z), new Vector(x + 1, y + 1, z));

        var lamps = new ArrayList<List<Cell>>();
        for (int i = -1; i <= 1; i++) {
            lamps.add(
                    List.of(
                            new Cell(x - 2 * facing, y + i, z),
                            new Cell(x + 2 * facing, y + i, z)));
        }
        buttonCells = Cell.blocks(button);
        roundLamps = List.copyOf(lamps);
        buttonLabel =
                new Face(
                        new ConfiguredLocation(
                                null,
                                x + .5,
                                y + .5,
                                z + (facing == 1 ? 1 : 0) + facing * .04,
                                panel.yaw(),
                                0),
                        2.6,
                        .6);
    }

    private static BlockBox load(ConfiguredLocation anchor) {
        int x = (int) anchor.x(), y = (int) anchor.y(), z = (int) anchor.z();
        int back = x + (anchor.yaw() == -90 ? -1 : 1) * (LOAD_LENGTH - 1);
        return new BlockBox(
                new Vector(Math.min(x, back), y, z),
                new Vector(Math.max(x, back), y + JointShape.SIZE - 1, z + JointShape.SIZE - 1));
    }

    public boolean contains(Vector position, boolean cleared) {
        if (entrance.contains(position) || cleared && exit.contains(position)) return true;
        return yard.contains(position)
                && !(position.getX() < digZone.minBlockX() && gray.contains(position))
                && !(position.getX() >= whiteBaseX && white.contains(position));
    }

    public List<Cell> blocks(Side side) {
        return side == Side.WEST ? grayBlocks : whiteBlocks;
    }

    public Material plate(int y, int z) {
        boolean corner =
                (y == gray.minBlockY() || y == gray.maxBlockY())
                        && (z == gray.minBlockZ() || z == gray.maxBlockZ());
        return corner ? Material.IRON_BLOCK : Material.OAK_PLANKS;
    }

    public Vector ejectTarget(double x) {
        double targetX =
                Double.isFinite(x)
                        ? Math.clamp(x, ejection.minBlockX() + .5, ejection.maxBlockX() + .5)
                        : (ejection.minBlockX() + ejection.maxBlockX() + 1) / 2.0;
        return new Vector(targetX, ejection.minBlockY(), ejection.minBlockZ() + .5);
    }

    public Material loadMaterial(Side side, int homeX) {
        if (side == Side.WEST)
            return homeX < digZone.minBlockX()
                    ? Material.LIGHT_GRAY_CONCRETE
                    : Material.GRAY_CONCRETE;
        return homeX >= whiteBaseX ? Material.LIGHT_GRAY_CONCRETE : Material.WHITE_CONCRETE;
    }

    public boolean chunkInBounds(int cx, int cz, Vector delta) {
        return cx >= (displayBounds.minBlockX() + delta.getBlockX() >> 4)
                && cx <= (displayBounds.maxBlockX() + delta.getBlockX() >> 4)
                && cz >= (displayBounds.minBlockZ() + delta.getBlockZ() >> 4)
                && cz <= (displayBounds.maxBlockZ() + delta.getBlockZ() >> 4);
    }
}
