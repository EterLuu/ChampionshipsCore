package ink.ziip.championshipscore.games.battlebox.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.battlebox.geometry.BattleBoxGeometry;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class BattleBoxWoolTest {

    @Test
    void woolBarRoundTripsNineColoredSquaresThroughMiniMessage() {
        var format = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
        var plain =
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        for (int r = 0; r <= 9; r++)
            for (int l = 0; l <= 9 - r; l++) {
                var bar = new BattleBoxMatch.WoolCount(r, l).bar("#cc3355", "#0088cc");
                var encoded = format.serialize(bar);
                assertEquals(
                        "■".repeat(r) + "□".repeat(9 - r - l) + "■".repeat(l),
                        plain.serialize(format.deserialize(encoded)));
                if (r > 0) assertTrue(encoded.toLowerCase(Locale.ROOT).contains("#cc3355"));
                if (l > 0) assertTrue(encoded.toLowerCase(Locale.ROOT).contains("#0088cc"));
            }
    }

    @Test
    void countsOnlyTeamWoolAndReadsExternalChangesOnTheNextScan() throws Exception {
        var f = new Fixture();
        f.blocks[0] = Material.RED_WOOL;
        f.blocks[1] = Material.BLUE_WOOL;
        f.blocks[2] = Material.RED_WOOL;
        assertEquals(new BattleBoxMatch.WoolCount(2, 1), f.match.countWool());
        Arrays.fill(f.blocks, Material.BLUE_WOOL);
        assertEquals(new BattleBoxMatch.WoolCount(0, 9), f.match.countWool());
        assertTrue(f.match.countWool().complete());
        assertEquals(27, f.reads);
    }

    @Test
    void resetWritesEachBlockOnceWithoutPhysicsAndPreservesNeutralColour() throws Exception {
        var f = new Fixture();
        Arrays.fill(f.blocks, Material.BLUE_WOOL);
        f.match.resetCenterWool();
        assertEquals(9, f.writes);
        for (Material m : f.blocks) assertEquals(Material.WHITE_WOOL, m);
        assertFalse(f.match.countWool().complete());
    }

    @Test
    void partialFloorTieAndChangedTeamColourAreCountedWithoutCachedScoring() throws Exception {
        var f = new Fixture();
        f.blocks[0] = Material.RED_WOOL;
        f.blocks[1] = Material.BLUE_WOOL;
        assertEquals(new BattleBoxMatch.WoolCount(1, 1), f.match.countWool());
        set(f.right, "colorName", "GREEN");
        f.blocks[2] = Material.GREEN_WOOL;
        assertEquals(new BattleBoxMatch.WoolCount(1, 1), f.match.countWool());
        assertFalse(f.match.countWool().complete());
    }

    private static final class Fixture {
        final Material[] blocks = new Material[9];
        final ChampionshipTeam right = allocate(ChampionshipTeam.class);
        final BattleBoxMatch match;
        int writes, reads;

        Fixture() throws Exception {
            Arrays.fill(blocks, Material.WHITE_WOOL);
            var left = allocate(ChampionshipTeam.class);
            set(right, "colorName", "RED");
            set(left, "colorName", "BLUE");
            World world =
                    proxy(
                            World.class,
                            (p, m, a) -> {
                                if (m.getName().equals("getName")) return "arena";
                                if (!m.getName().equals("getBlockAt"))
                                    throw new AssertionError(m.getName());
                                int index = (int) a[0] * 3 + (int) a[2];
                                return proxy(
                                        Block.class,
                                        (b, method, args) ->
                                                switch (method.getName()) {
                                                    case "getType" -> {
                                                        reads++;
                                                        yield blocks[index];
                                                    }
                                                    case "setType" -> {
                                                        assertEquals(2, args.length);
                                                        assertEquals(false, args[1]);
                                                        writes++;
                                                        blocks[index] = (Material) args[0];
                                                        yield null;
                                                    }
                                                    default ->
                                                            throw new AssertionError(
                                                                    method.getName());
                                                });
                            });
            var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
            set(plugin, "server", proxy(Server.class, (p, m, a) -> world));
            var config = new BattleBoxConfig(plugin, "arena");
            config.setRightSpawnPoint(new Location(world, 0, 70, 0));
            set(config, "woolPos1", new Vector(0, 70, 0));
            set(config, "woolPos2", new Vector(2, 70, 2));
            set(config, "areaPos1", new Vector(-10, 60, -10));
            set(config, "areaPos2", new Vector(10, 80, 10));
            match = new BattleBoxMatch(0, right, left, BattleBoxGeometry.from(config));
        }
    }

    @Test
    void ninthWoolSurvivesSameTickBreak() throws Exception {
        var f = new Fixture();
        Arrays.fill(f.blocks, Material.RED_WOOL);
        f.blocks[8] = Material.AIR;
        assertFalse(f.match.latch(f.match.countWool()));
        f.blocks[8] = Material.RED_WOOL;
        assertTrue(f.match.latch(f.match.countWool()));
        assertTrue(f.match.isFinished());
        f.blocks[0] = Material.AIR;
        assertEquals(8, f.match.countWool().right());
        assertEquals(new BattleBoxMatch.WoolCount(9, 0), f.match.settlementFloor());
        assertFalse(f.match.latch(new BattleBoxMatch.WoolCount(0, 9)));
    }
}
