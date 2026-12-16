package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.*;

class PluginLayoutMigratorTest {
    @TempDir Path root;

    @ParameterizedTest
    @CsvSource({
        "config.yml,27",
        "config/games.yml,1",
        "config/gui.yml,65",
        "config/message.yml,77",
        "config/rules.yml,2",
        "config/scoreboards.yml,2",
        "games/bingo/areas/sample.yml,1",
        "games/riptiderush/introduction.yml,1",
        "templates/acerace/test/draft/map.yml,1"
    })
    void gatesWritableDocumentsWithoutRewritingCustomValues(String name, int baseline)
            throws Exception {
        Path file = root.resolve(name);
        Files.createDirectories(file.getParent());
        String original = "# local\ndont-edit-this: {version: " + baseline + "}\ncustom: '001'\n";
        Files.writeString(file, original);
        PluginLayoutMigrator.migrate(root);
        assertEquals(original, Files.readString(file));
        for (String header :
                java.util.List.of(
                        "",
                        "version: 1",
                        "dont-edit-this: {version: " + (baseline - 1) + "}",
                        "dont-edit-this: {version: " + (baseline + 1) + "}")) {
            Files.writeString(file, header);
            var error = assertThrows(IOException.class, () -> PluginLayoutMigrator.migrate(root));
            assertTrue(error.getMessage().contains("Unsupported"));
            assertEquals(header, Files.readString(file));
        }
    }

    @Test
    void leavesPublishedRevisionsUntouched() throws Exception {
        Path file = root.resolve("templates/acerace/test/revisions/rev_1/map.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "custom: 42");
        PluginLayoutMigrator.migrate(root);
        assertEquals("custom: 42", Files.readString(file));
    }
}
