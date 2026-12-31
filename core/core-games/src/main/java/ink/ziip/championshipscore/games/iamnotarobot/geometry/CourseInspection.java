package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.iamnotarobot.model.ButtonHunt;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderPuzzle;
import ink.ziip.championshipscore.games.iamnotarobot.model.WarehouseCode;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

/** Read-only checks of the blocks a round depends on. Run at sync and publication only. */
public final class CourseInspection {
    public static final int MAX_FAULTS = 5;
    private final World world;
    private final int dx, dy, dz;
    private final List<String> faults = new ArrayList<>();

    public CourseInspection(World world, Vector delta) {
        this.world = world;
        dx = delta.getBlockX();
        dy = delta.getBlockY();
        dz = delta.getBlockZ();
    }

    private Block block(int x, int y, int z) {
        return world.getBlockAt(x + dx, y + dy, z + dz);
    }

    private void fault(String key, int x, int y, int z) {
        if (faults.size() < MAX_FAULTS)
            faults.add(MessageConfig.codeText(key, x + dx, y + dy, z + dz));
    }

    private void expect(int x, int y, int z, Material expected) {
        if (block(x, y, z).getType() != expected && faults.size() < MAX_FAULTS)
            faults.add(
                    MessageConfig.codeText(
                            "studio.games.IAmNotARobot.block", x + dx, y + dy, z + dz, expected));
    }

    private void solid(int x, int y, int z) {
        if (!block(x, y, z).isSolid()) fault("studio.games.IAmNotARobot.support", x, y, z);
    }

    private boolean clear(int x, int y, int z) {
        var b = block(x, y, z);
        return b.isPassable() && !b.isLiquid();
    }

    private void open(int x, int y, int z) {
        if (!clear(x, y, z)) fault("studio.games.IAmNotARobot.obstruction", x, y, z);
    }

    private void standing(int x, int y, int z) {
        solid(x, y - 1, z);
        open(x, y, z);
        open(x, y + 1, z);
    }

    private void standing(ConfiguredLocation p) {
        var v = p.toVector();
        standing(v.getBlockX(), v.getBlockY(), v.getBlockZ());
    }

    private void standing(BlockBox area) {
        for (int x = area.minBlockX(); x <= area.maxBlockX(); x++)
            for (int z = area.minBlockZ(); z <= area.maxBlockZ(); z++)
                standing(x, area.minBlockY(), z);
    }

    private void gate(BlockBox box, boolean passage) {
        // The slider vestibule can start open behind the closed warehouse exits.
        boolean closed =
                !passage
                        || block(box.minBlockX(), box.minBlockY(), box.minBlockZ()).getType()
                                == Material.RED_STAINED_GLASS;
        for (int z = box.minBlockZ(); z <= box.maxBlockZ(); z++) {
            for (int x = box.minBlockX(); x <= box.maxBlockX(); x++) {
                solid(x, box.minBlockY() - 1, z);
                solid(x, box.maxBlockY() + 1, z);
                for (int y = box.minBlockY(); y <= box.maxBlockY(); y++) {
                    expect(x, y, z, closed ? Material.RED_STAINED_GLASS : Material.AIR);
                }
            }
            for (int y = box.minBlockY(); y <= box.maxBlockY(); y++) {
                solid(box.minBlockX() - 1, y, z);
                solid(box.maxBlockX() + 1, y, z);
            }
        }
    }

    public List<String> check(VerificationCourse course) {
        for (var track : course.tracks()) {
            for (var checkpoint : track.checkpoints()) {
                standing(checkpoint.spawn());
                var trigger = checkpoint.trigger();
                for (int x = trigger.minBlockX(); x <= trigger.maxBlockX(); x++)
                    for (int z = trigger.minBlockZ(); z <= trigger.maxBlockZ(); z++)
                        solid(x, trigger.minBlockY() - 1, z);
            }
            standing(track.finishSpawn());
            standing(track.finish());
            gate(track.startGate(), false);
        }
        warehouse(course.warehouse());
        slider(course.slider());
        joint(course.joint());
        park(course.park(), course.joint().exit());
        sprint(course.sprint());
        return List.copyOf(faults);
    }

    private void warehouse(WarehouseRoom room) {
        room.spawns().forEach(this::standing);
        for (var entrance : room.entrances()) gate(entrance, false);
        for (var exit : room.exits()) gate(exit, false);
        for (var chest : room.chests()) expect(chest.x(), chest.y(), chest.z(), Material.CHEST);
        for (var p : room.barrels()) expect((int) p.x(), (int) p.y(), (int) p.z(), Material.BARREL);
        for (var bay : room.bays())
            for (var cell : bay)
                if (!WarehouseCode.STOCK_POOL.contains(
                        block(cell.x(), cell.y(), cell.z()).getType()))
                    fault("studio.games.IAmNotARobot.shelf", cell.x(), cell.y(), cell.z());
    }

    private void slider(SliderRoom room) {
        room.spawns().forEach(this::standing);
        gate(room.entrance(), true);
        gate(room.exit(), false);
        for (var station : room.stations()) {
            standing(station.outside());
            int y = (int) station.rail().y();
            int z = station.trench();
            expect(station.railX(0), y - 1, z, Material.OCHRE_FROGLIGHT);
            standing(station.railX(0), y, z + station.step());
            for (int i = 0; i <= SliderPuzzle.LAST + 1; i++) standing(station.railX(i), y, z);
            for (int i = 0; i < SliderPuzzle.MAP_COLUMNS; i++)
                for (int j = 0; j < SliderPuzzle.MAP_ROWS; j++) {
                    int wall = (int) station.screen().z();
                    solid(station.mapX(i), station.mapY(j), wall);
                    open(station.mapX(i), station.mapY(j), wall + station.step());
                }
        }
    }

    private void joint(JointPlaza plaza) {
        plaza.spawns().forEach(this::standing);
        gate(plaza.exit(), false);
        standing(plaza.entrance());
        standing(plaza.ejection());
        for (var side : JointPlaza.Side.values())
            for (var cell : plaza.blocks(side))
                expect(cell.x(), cell.y(), cell.z(), plaza.loadMaterial(side, cell.x()));
        for (int y = plaza.gray().minBlockY(); y <= plaza.gray().maxBlockY(); y++)
            for (int z = plaza.gray().minBlockZ(); z <= plaza.gray().maxBlockZ(); z++) {
                Material plate = plaza.plate(y, z);
                expect(plaza.gray().minBlockX() - 1, y, z, plate);
                expect(plaza.faceX(), y, z, plate);
                for (int x = plaza.gray().maxBlockX() + 1; x < plaza.white().minBlockX(); x++)
                    expect(x, y, z, Material.AIR);
            }
        for (var cell : plaza.buttonCells())
            expect(cell.x(), cell.y(), cell.z(), JointPlaza.BUTTON_IDLE);
        for (var pair : plaza.roundLamps())
            for (var lamp : pair) expect(lamp.x(), lamp.y(), lamp.z(), JointPlaza.LAMP_OFF);
    }

    private static final int REQUIRED_SPOTS = 40;

    private void park(ParkGarden park, BlockBox entrance) {
        park.spawns().forEach(this::standing);
        gate(park.exit(), false);
        var scene = new ParkScene(world, new Vector(dx, dy, dz));
        var survey = new ParkSurvey(park, entrance, scene);
        while (!survey.scan()) {
            // Publication checks one entire lane synchronously.
        }
        for (var cell : scene.buttons)
            if (park.area().contains(cell.x(), cell.y(), cell.z()))
                fault("studio.games.IAmNotARobot.park-button", cell.x(), cell.y(), cell.z());
        var exit = park.exit();
        if (!survey.reachesExit())
            fault(
                    "studio.games.IAmNotARobot.obstruction",
                    exit.minBlockX(),
                    exit.minBlockY(),
                    exit.minBlockZ() - 1);
        var found = new HashSet<Cell>();
        for (var spot : survey.candidates(new Random(0))) {
            if (!found.contains(spot.cell())
                    && survey.pressable(spot)
                    && scene.supports(new ButtonHunt.Button(ButtonHunt.Color.RED, spot))
                    && survey.hidden(spot)) {
                found.add(spot.cell());
                if (found.size() == REQUIRED_SPOTS) return;
            }
        }
        if (faults.size() < MAX_FAULTS)
            faults.add(
                    MessageConfig.codeText(
                            "studio.games.IAmNotARobot.park-spots", found.size(), REQUIRED_SPOTS));
    }

    private void sprint(SprintStadium stadium) {
        stadium.spawns().forEach(this::standing);
        stadium.finishSpawns().forEach(this::standing);
        var track = stadium.area();
        int y = track.minBlockY();
        // Propagate reachable intervals along +Z. One-block hurdles leave a way around the end.
        boolean[] reachable = new boolean[track.maxBlockX() - track.minBlockX() + 1];
        for (var spawn : stadium.spawns())
            reachable[spawn.toVector().getBlockX() - track.minBlockX()] = true;
        for (int z = track.minBlockZ(); z <= stadium.finishZ(); z++) {
            int start = 0;
            boolean connected = false, any = false;
            for (int i = 0; i <= reachable.length; i++) {
                if (i < reachable.length) {
                    int x = track.minBlockX() + i;
                    solid(x, y - 1, z);
                    open(x, y + 1, z);
                    open(x, y + 2, z);
                    if (clear(x, y, z)) {
                        connected |= reachable[i];
                        continue;
                    }
                    if (z == stadium.finishZ())
                        fault("studio.games.IAmNotARobot.obstruction", x, y, z);
                    reachable[i] = false;
                }
                java.util.Arrays.fill(reachable, start, i, connected);
                any |= connected;
                start = i + 1;
                connected = false;
            }
            if (!any) {
                fault("studio.games.IAmNotARobot.sprint", track.minBlockX(), y, z);
                break;
            }
        }
    }
}
