package ink.ziip.championshipscore.games.prepare.gui;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCoursePlan;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelTemplate;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelType;
import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class RiptideCourseEditorGuiTest {
    private YamlConfiguration document;

    @BeforeEach
    void loadGui() throws Exception {
        document = BundledYaml.load("gui.yml");
        var field = GuiConfig.class.getDeclaredField("active");
        field.setAccessible(true);
        field.set(null, document);
    }

    private static int[] choiceSlots(int count) {
        var page =
                RiptideEditorPage.category(RiptideLevelType.RHYTHM)
                        .child(RiptideEditorPage.Screen.ENTRY, "example", null)
                        .child(RiptideEditorPage.Screen.CHOICE, "example", "variant");
        return RiptideEditorLayout.load(page, count).pageSlots(0, count).stream()
                .mapToInt(Integer::intValue)
                .toArray();
    }

    @Test
    void installedCourseLayoutAndDefaultsShareOneControlAtSlotTen() {
        var page = RiptideEditorPage.course();
        var installed = new YamlConfiguration();
        installed.set(
                RiptideEditorLayout.menu(page).path() + ".layout.footer.automatic-layout", 10);
        installed.setDefaults(document);
        assertEquals(List.of(), GuiConfig.validate(installed));
        assertTrue(
                document.isString(RiptideCourseEditorGui.PATH + ".items.automatic-layout.title"));
        assertEquals(10, RiptideEditorLayout.load(page, 0).control("automatic-layout"));
    }

    @Test
    void everyConcreteVariantFitsTheChooserWithoutCoveringNavigation() {
        for (var type : RiptideLevelType.values()) {
            int count =
                    (int)
                            RiptideLevelTemplate.variants(type).stream()
                                    .filter(v -> !v.equals("AUTO"))
                                    .count();
            var page =
                    RiptideEditorPage.category(type)
                            .child(RiptideEditorPage.Screen.CHOICE, "example", "variant");
            var layout = RiptideEditorLayout.load(page, count);
            var visited = new java.util.ArrayList<Integer>();
            for (int index = 0; index < layout.pageCount(count); index++) {
                var slots = layout.pageSlots(index, count);
                assertEquals(slots.size(), slots.stream().distinct().count());
                for (int slot : slots) {
                    assertFalse(layout.controls().containsValue(slot));
                    visited.add(layout.index(index, slot, count));
                }
            }
            assertEquals(java.util.stream.IntStream.range(0, count).boxed().toList(), visited);
        }
        assertArrayEquals(new int[] {12, 13, 14}, choiceSlots(3));
        assertArrayEquals(new int[] {1, 2, 3, 4, 5, 6, 11, 12, 13, 14, 15}, choiceSlots(11));
        assertArrayEquals(java.util.stream.IntStream.range(0, 26).toArray(), choiceSlots(26));
    }

    @Test
    void smallChoosersAndCategoriesVisitEveryEntryAndKeepTheOriginalOrder() {
        var page =
                RiptideEditorPage.category(RiptideLevelType.RHYTHM)
                        .child(RiptideEditorPage.Screen.ENTRY, "example", null)
                        .child(RiptideEditorPage.Screen.CHOICE, "example", "variant");
        for (var screen :
                List.of(
                        page,
                        RiptideEditorPage.category(RiptideLevelType.RHYTHM),
                        RiptideEditorPage.category(RiptideLevelType.RHYTHM)
                                .child(RiptideEditorPage.Screen.ADD, null, null),
                        RiptideEditorPage.course()
                                .child(RiptideEditorPage.Screen.PREVIEW, null, null))) {
            String path = RiptideEditorLayout.menu(screen).path();
            document.set(path + ".layout.content", List.of(16, 10));
            var layout = RiptideEditorLayout.load(screen, 26);
            var visited = new java.util.ArrayList<Integer>();
            for (int index = 0; index < layout.pageCount(27); index++)
                for (int slot : layout.pageSlots(index, 27))
                    visited.add(layout.index(index, slot, 27));
            assertEquals(java.util.stream.IntStream.range(0, 27).boxed().toList(), visited);
            assertEquals(List.of(16), layout.pageSlots(13, 27));
            document.set(path + ".layout.content", List.of(11));
            assertEquals(List.of(16, 10), layout.content());
        }
    }

    @Test
    void chooserReservesNavigationOnlyWhenPaginationIsNeeded() {
        var page =
                RiptideEditorPage.category(RiptideLevelType.RHYTHM)
                        .child(RiptideEditorPage.Screen.CHOICE, "example", "variant");
        var full = RiptideEditorLayout.load(page, 26);
        assertEquals(26, full.content().size());
        assertFalse(full.controls().containsKey("next"));
        var multiple = RiptideEditorLayout.load(page, 27);
        assertEquals(24, multiple.content().size());
        assertEquals(2, multiple.pageCount(27));
        assertEquals(20, multiple.control("next"));
        assertFalse(multiple.pageSlots(0, 27).contains(20));
    }

    @Test
    void displayedFloorTimingComesFromTheCurrentMechanicAndConfiguredSeparator() {
        document.set(RiptideCourseEditorGui.PATH + ".items.list-separator.title", " · ");
        assertEquals(
                java.util.Map.of(
                        "value",
                        "32 · 28 · 24 · 20 · 16",
                        "materials",
                        "5 · 6 · 7 · 8",
                        "rounds",
                        7),
                RiptideCourseEditorGui.floorTiming());
    }

    @Test
    void singleTrialUsesTheWholeGroupedChallengePlan() {
        var template = RiptideLevelTemplate.create("math", RiptideLevelType.MATH);
        var first =
                new RiptideCoursePlan.Level(
                        1, 100, template, "ADD", 0, false, 1, -7, 1, "MATH_DOUBLE", 0);
        var second =
                new RiptideCoursePlan.Level(
                        1, 112, template, "SUBTRACT", 0, false, 2, -7, 2, "MATH_DOUBLE", 0);
        var course = new RiptideCoursePlan(99, 1, 0, java.util.List.of(first, second), 500);
        var trial = RiptideCourseEditorGui.trialPlan(course, first);
        assertEquals(java.util.List.of(first, second), trial.levels());
    }
}
