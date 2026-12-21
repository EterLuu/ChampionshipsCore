package ink.ziip.championshipscore.shared.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

class PlayerTextFormatTest {
    @Test
    void absentFieldsUseLegacyResourcesWithoutMutatingOldManifest() {
        var old = new WorldMatchPresentation(Map.of("game.name", "Bingo"));
        assertEquals(PlayerTextFormat.legacy(), PlayerTextFormat.from(old.messages()));
        assertEquals(Map.of("game.name", "Bingo"), old.messages());
        assertEquals("&#bababa[%label%&#bababa]&r ", PlayerTextFormat.legacy().prefix());
        assertEquals("&#ff6b26管理员", PlayerTextFormat.legacy().adminLabel());
        assertTrue(PlayerTextFormat.legacy().chat().contains("«%label%&#bababa»"));
    }

    @Test
    void frozenFormatsRetainEmptyValuesAndRejectPartialOrUnknownSchemas() {
        var empty = new PlayerTextFormat("", "", "", "", "", "");
        var values = new HashMap<>(empty.attributes());
        assertEquals(empty, PlayerTextFormat.from(values));
        values.remove(PlayerTextFormat.PREFIX + "chat");
        assertThrows(IllegalArgumentException.class, () -> PlayerTextFormat.from(values));
        values.put(PlayerTextFormat.PREFIX + "chat", "custom");
        values.put(PlayerTextFormat.PREFIX + "version", "2");
        assertThrows(IllegalArgumentException.class, () -> PlayerTextFormat.from(values));
        assertThrows(UnsupportedOperationException.class, () -> empty.attributes().clear());
    }
}
