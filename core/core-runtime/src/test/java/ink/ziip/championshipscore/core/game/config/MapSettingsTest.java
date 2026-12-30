package ink.ziip.championshipscore.core.game.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.template.TemplateConfigNormalizer;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

class MapSettingsTest {
    @Test
    void readsSectionsAndNestedListsAndAccumulatesIndexedKeys() {
        var yaml = new YamlConfiguration();
        yaml.set("course.height", 12.25);
        yaml.set("course.count", 3);
        yaml.set("course.label", "42");
        yaml.set("course.points", List.of(false, Map.of("spawns", List.of(Map.of()))));
        var settings = new MapSettings(yaml);
        assertEquals(12.25, settings.number("course.height"));
        assertEquals(3, settings.integer("course.count"));
        assertNull(settings.integer("course.height"));
        assertNull(settings.number("course.label"));
        var row = settings.rows("course.points").getFirst();
        assertNull(row.rows("spawns").getFirst().point());
        assertNull(row.box("bounds"));
        row.reject("bounds.min");
        row.reject();
        assertEquals(
                List.of(
                        "course.height",
                        "course.label",
                        "course.points[0]",
                        "course.points[1].spawns[0]",
                        "course.points[1].bounds",
                        "course.points[1]"),
                settings.rejectedKeys());
    }

    @Test
    void missingSectionsStopAtTheFirstAbsentKeyAndPreserveSiblingErrors() {
        var yaml = new YamlConfiguration();
        yaml.set("works.bridges", List.of(Map.of("min", false)));
        yaml.set("works.gangways", false);
        var settings = new MapSettings(yaml);
        var course = settings.section("course");
        var entry = course.section("entry");
        assertTrue(entry.rows("tracks").isEmpty());
        assertFalse(entry.valid());
        assertNull(course.section("warehouse").box("area"));
        assertNull(settings.integer("course.layout.minimum-length"));
        var works = settings.section("works");
        assertTrue(works.valid());
        assertNull(works.rows("bridges").getFirst().box());
        assertNull(works.section("gangways").number("length"));
        assertEquals(
                List.of("course", "works.bridges[0].min", "works.bridges[0].max", "works.gangways"),
                settings.rejectedKeys());
    }

    @Test
    void nonFiniteCoordinatesFailNormalizationWithTheirFullPath() {
        var yaml = new YamlConfiguration();
        yaml.set("dont-edit-this.version", 2);
        yaml.set(
                "works.bridges",
                List.of(
                        Map.of(),
                        Map.of(),
                        Map.of("min", Map.of("x", Double.NaN, "y", 0, "z", 0))));
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> TemplateConfigNormalizer.normalizeMapYaml(yaml));
        assertTrue(failure.getMessage().contains("works.bridges[2].min"));
    }

    @Test
    void boundedIntegersIncludeEndpointsAndOnlyInvalidateTheirOwnSection() {
        var yaml = new YamlConfiguration();
        yaml.set("a.count", 0);
        yaml.set("b.min", 1);
        yaml.set("b.max", 3);
        var settings = new MapSettings(yaml);
        var a = settings.section("a");
        var b = settings.section("b");
        assertNull(a.integer("count", 1, 3));
        assertEquals(1, b.integer("min", 1, 3));
        assertEquals(3, b.integer("max", 1, 3));
        assertFalse(a.valid());
        assertTrue(b.valid());
        assertEquals(List.of("a.count"), settings.rejectedKeys());
    }
}
