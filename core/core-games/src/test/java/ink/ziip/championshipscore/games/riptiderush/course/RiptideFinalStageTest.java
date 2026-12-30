package ink.ziip.championshipscore.games.riptiderush.course;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideMathQuestion;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptidePassRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideSideMath;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideSideSweep;
import ink.ziip.championshipscore.games.riptiderush.support.RiptideTestFixtures;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Proxy;
import java.util.*;

@ExtendWith(ConfigurationStateExtension.class)
class RiptideFinalStageTest {
    @Test
    void finaleBorrowsPreviousBandInsteadOfCompressingDepartureAndMovingApproaches()
            throws Exception {
        var c = RiptideTestFixtures.config();
        var g = c.resolveGeometry();
        var dodge = RiptideLevelTemplate.create("dodge", RiptideLevelType.DODGE);
        var rhythm = RiptideLevelTemplate.create("rhythm", RiptideLevelType.RHYTHM);
        var input =
                List.of(
                        new RiptideCoursePlan.Level(1, 360, dodge, "ZOMBIE", 0, false, 1),
                        new RiptideCoursePlan.Level(2, 410, rhythm, "SHUTTER", 0, false, 2),
                        new RiptideCoursePlan.Level(3, 450, rhythm, "SHUTTER", 0, false, 3),
                        new RiptideCoursePlan.Level(4, 480, rhythm, "SHUTTER", 0, false, 4));
        var output = RiptideFinalStage.arrange(c, g, input, new Random(1));
        assertNotNull(output);
        assertEquals(output, RiptideFinalStage.arrange(c, g, input, new Random(1)));
        assertEquals(input.getFirst(), output.getFirst());
        assertTrue(output.get(1).step() < 400);
        assertEquals(4, output.stream().map(RiptideCoursePlan.Level::number).distinct().count());
        assertEquals(7, output.stream().filter(l -> l.type() == RiptideLevelType.RHYTHM).count());
        assertEquals(410, input.get(1).step());
        for (int i = 1; i < output.size(); i++) {
            var previous = output.get(i - 1);
            var next = output.get(i);
            assertTrue(RiptideCoursePlanner.safeTransition(c, g, previous, next));
            if (next.step() >= 400) assertEquals("RHYTHM_TRIPLE", next.rhythm());
        }
        assertTrue(output.getLast().step() < 496);
    }

    @Test
    void exactBlockColumnsMatchPaintForAllAxesIncludingJumpAndCentre() throws Exception {
        var base = RiptideTestFixtures.config().resolveGeometry();
        for (int[] axis : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            var start = base.centerAt(0);
            var g =
                    RiptideCourseGeometry.resolve(
                            RiptideTestFixtures.facing(start, axis), 500, 7, 9);
            var floor = RiptideSideMath.floor(g);
            assertEquals(
                    Set.of(Material.RED_CONCRETE, Material.LIGHT_BLUE_CONCRETE),
                    new HashSet<>(floor));
            for (int f = -4; f <= 4; f++)
                for (int x = -3; x <= 3; x++)
                    for (double y : new double[] {80, 81.2, 82}) {
                        var feet =
                                new Location(
                                        start.getWorld(),
                                        g.blockX(400 + f, x) + .01,
                                        y,
                                        g.blockZ(400 + f, x) + .99);
                        boolean red = floor.get((f + 4) * 7 + x + 3) == Material.RED_CONCRETE;
                        assertEquals(
                                red,
                                RiptideSideMath.matches(
                                        feet, g, 400, new RiptideMathQuestion(1, 2, 3, 4, true)));
                        assertEquals(
                                !red,
                                RiptideSideMath.matches(
                                        feet, g, 400, new RiptideMathQuestion(1, 2, 3, 4, false)));
                    }
            assertFalse(
                    RiptideSideMath.matches(
                            g.centerAt(400).add(0, -.01, 0),
                            g,
                            400,
                            new RiptideMathQuestion(1, 2, 3, 4, true)));
            assertFalse(
                    RiptideSideMath.matches(
                            g.centerAt(410), g, 400, new RiptideMathQuestion(1, 2, 3, 4, true)));
        }
    }

    @Test
    void eachWallProducesExactlyOneBatchAtItsFinalTick() throws Exception {
        var c = RiptideTestFixtures.config();
        var g = c.resolveGeometry();
        ink.ziip.championshipscore.core.config.message.RiptideRushMessages
                        .RIPTIDE_RUSH_SWEEP_TITLE =
                "侧向来墙！";
        var template = RiptideLevelTemplate.create("wall", RiptideLevelType.PASS);
        var walls =
                List.of(
                        new RiptideCoursePlan.SideWall(template, "GAP", 0, 1, 4),
                        new RiptideCoursePlan.SideWall(template, "GAP", 0, -1, 4),
                        new RiptideCoursePlan.SideWall(template, "GAP", 0, 1, 4));
        var level =
                new RiptideCoursePlan.Level(
                        1, 400, template, "GAP", 0, false, 123, 0, 0, "SIDE_MATH", 1, walls);
        var run = new RiptidePassRun(g, List.of(level), c);
        var id = UUID.randomUUID();
        var player =
                (Player)
                        Proxy.newProxyInstance(
                                Player.class.getClassLoader(),
                                new Class[] {Player.class},
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "hashCode" -> 1;
                                            case "equals" -> p == a[0];
                                            case "getUniqueId" -> id;
                                            case "getLocation" -> g.centerAt(400);
                                            default -> null;
                                        });
        int duration = RiptideSideSweep.beatTicks(3, 5.2, walls.getFirst());
        for (int beat = 1; beat <= 3; beat++)
            for (int delta : new int[] {-2, -1}) {
                int tick = beat * duration + delta;
                for (var e :
                        Map.<String, Object>of(
                                        "active",
                                        level,
                                        "speed",
                                        5.2,
                                        "tick",
                                        tick,
                                        "rendered",
                                        RiptideSideSweep.frame(tick, walls, 3, 5.2))
                                .entrySet()) {
                    var field = RiptidePassRun.class.getDeclaredField(e.getKey());
                    field.setAccessible(true);
                    field.set(run, e.getValue());
                }
                var answers = run.tick(List.of(player));
                assertEquals(delta == -1 ? 1 : 0, answers.size());
                if (delta == -1) {
                    assertEquals(beat, answers.getFirst().beat());
                    assertEquals(
                            RiptideSideMath.question(level, beat, 10, 99),
                            answers.getFirst().question());
                }
            }
        assertFalse(run.active());
        assertTrue(run.tick(List.of(player)).isEmpty());
        run.close();
    }

    @Test
    void runtimePoolPlansWithoutChangingSavedPublication() throws Exception {
        var yaml = new YamlConfiguration();
        String runtime = System.getProperty("riptide.runtime.config");
        if (runtime != null) yaml.load(new java.io.File(runtime));
        else
            try (var reader =
                    new java.io.InputStreamReader(
                            getClass().getResourceAsStream("/riptiderush/map.yml"),
                            java.nio.charset.StandardCharsets.UTF_8)) {
                yaml.load(reader);
            }
        var c = RiptideTestFixtures.config();
        c.setMaximumCourseLength(650);
        c.setTimer(yaml.getInt("timer"));
        if (yaml.isList("course.pool"))
            c.setTemplates(
                    yaml.getMapList("course.pool").stream()
                            .map(RiptideLevelTemplate::parse)
                            .toList());
        else
            c.setTemplates(
                    ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig
                            .defaultPool());
        c.setPassCount(yaml.getInt("course.counts.pass"));
        c.setMathCount(yaml.getInt("course.counts.math"));
        c.setStoppedCount(yaml.getInt("course.counts.stopped"));
        c.setStoppedAllocationMode(yaml.getString("course.stopped-allocation.mode", "WEIGHTED"));
        c.setColorFloorWeight(yaml.getInt("course.stopped-allocation.weights.color-floor", 3));
        c.setDodgeWeight(yaml.getInt("course.stopped-allocation.weights.dodge", 3));
        c.setSideSweepWeight(yaml.getInt("course.stopped-allocation.weights.side-sweep", 2));
        c.setRhythmCount(yaml.getInt("course.counts.rhythm"));
        c.setMinimumOperand(yaml.getInt("math.minimum-operand"));
        c.setMaximumOperand(yaml.getInt("math.maximum-operand"));
        String before = yaml.getConfigurationSection("prepare").getValues(true).toString();
        var poolBefore = c.getTemplates();
        var challengeGroups = new HashSet<String>();
        for (int seed = 0; seed < 8; seed++) {
            var plan = RiptideCoursePlanner.plan(c, seed);
            assertTrue(plan.estimatedTicks() < c.getTimer() * 20, "seed=" + seed);
            assertEquals(
                    c.getPassCount() + c.getMathCount() + c.getRhythmCount() + c.getStoppedCount(),
                    plan.levels().stream().map(RiptideCoursePlan.Level::number).distinct().count());
            for (var type : RiptideLevelType.values())
                assertEquals(
                        RiptideCoursePlanner.quota(c, type),
                        plan.levels().stream()
                                .filter(l -> l.type() == type)
                                .map(RiptideCoursePlan.Level::number)
                                .distinct()
                                .count());
            assertEquals(
                    3, plan.levels().stream().filter(RiptideCoursePlan.Level::colorFloor).count());
            assertEquals(
                    2,
                    plan.levels().stream()
                            .filter(
                                    l ->
                                            l.type() == RiptideLevelType.COLOR_FLOOR
                                                    && l.isSideSweep())
                            .count());
            var designs = new HashSet<String>();
            var ids = new HashSet<String>();
            for (var level : plan.levels()) {
                if (level.step() >= plan.totalSteps() * .8) {
                    if (level.type() == RiptideLevelType.MATH || level.isSideSweep()) {
                        assertTrue(level.sideMath());
                        assertEquals(3, level.sideWalls().size());
                        for (int beat = 1; beat <= 3; beat++)
                            assertNotNull(RiptideSideMath.question(level, beat, 10, 99));
                    } else if (level.type() == RiptideLevelType.PASS) {
                        assertEquals("FINAL_TRIPLE", level.rhythm());
                        assertEquals(3, plan.trialLevels(level).size());
                    } else if (level.type() == RiptideLevelType.RHYTHM) {
                        var group = plan.trialLevels(level);
                        assertEquals(3, group.size());
                        assertEquals(
                                3,
                                group.stream()
                                        .map(RiptideCoursePlan.Level::variant)
                                        .distinct()
                                        .count());
                    }
                }
                if (!level.isSideSweep() && level.type() == RiptideLevelType.PASS) {
                    assertTrue(
                            ids.add(level.template().id()),
                            "Repeated wall: " + level.template().id());
                    assertTrue(
                            designs.add(level.template().designKey(level.variant())),
                            "Repeated building");
                }
                for (var wall : level.sideWalls()) {
                    assertTrue(
                            ids.add(wall.template().id()),
                            "Repeated side wall: " + wall.template().id());
                    assertTrue(
                            designs.add(wall.template().designKey(wall.variant())),
                            "Repeated side building");
                }
                for (int j = 1; j < level.sideWalls().size(); j++) {
                    var previous = level.sideWalls().get(j - 1);
                    var next = level.sideWalls().get(j);
                    for (var p : RiptideWallGroups.sidePassages(previous))
                        for (var q : RiptideWallGroups.sidePassages(next))
                            assertTrue(
                                    Math.abs(p.lateral() - q.lateral()) >= .75,
                                    "Repeated side passage");
                }
            }
            for (int i = 1; i < plan.levels().size(); i++)
                assertTrue(
                        RiptideCoursePlanner.safeTransition(
                                c,
                                c.resolveGeometry(plan),
                                plan.levels().get(i - 1),
                                plan.levels().get(i)));
            for (var l : plan.levels())
                if (l.rhythm().equals("FINAL_TRIPLE"))
                    assertEquals(
                            3,
                            plan.trialLevels(l).stream()
                                    .map(w -> w.template().designKey(w.variant()))
                                    .distinct()
                                    .count());
            assertTrue(
                    plan.levels().getLast().step() + plan.levels().getLast().extent()
                            < plan.totalSteps() - c.getRaftLength() / 2);
            for (var l : plan.levels())
                if (l.wallGroup() != 0 && !l.isSideSweep()) {
                    var group = plan.trialLevels(l);
                    int first = group.getFirst().step();
                    int count = group.size();
                    assertTrue(first >= plan.totalSteps() * (count == 3 ? .4 : .2));
                    if (l.type() != RiptideLevelType.PASS
                            && first < plan.totalSteps() * (count == 3 ? .6 : .4))
                        challengeGroups.add(l.type() + "_" + count);
                }
        }
        assertEquals(before, yaml.getConfigurationSection("prepare").getValues(true).toString());
        assertEquals(poolBefore, c.getTemplates());
        assertTrue(
                challengeGroups.containsAll(Set.of("MATH_2", "MATH_3")),
                challengeGroups.toString());
        if (c.getRhythmCount() > 0)
            assertTrue(
                    challengeGroups.containsAll(Set.of("RHYTHM_2", "RHYTHM_3")),
                    challengeGroups.toString());
    }
}
