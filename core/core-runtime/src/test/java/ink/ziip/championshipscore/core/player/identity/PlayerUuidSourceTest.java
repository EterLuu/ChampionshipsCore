package ink.ziip.championshipscore.core.player.identity;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class PlayerUuidSourceTest {
    @Test
    void parsingUsesOfflineByDefaultAcceptsCurrentModesAndRejectsRemovedModes() {
        assertEquals(PlayerUuidSource.OFFLINE, PlayerUuidSource.parse(null));
        assertEquals(PlayerUuidSource.OFFLINE, PlayerUuidSource.parse("offline"));
        assertEquals(PlayerUuidSource.PROFILE_UUID, PlayerUuidSource.parse("PROFILE_UUID"));
        for (String removed : new String[] {"SERVER_UUID", "CUSTOM_UUID", "ONLINE"}) {
            assertThrows(
                    IllegalArgumentException.class, () -> PlayerUuidSource.parse(removed), removed);
        }
    }

    @Test
    void profileUuidRequiresAUsableProfileApiBaseUrl() {
        assertDoesNotThrow(
                () ->
                        PlayerUuidSource.PROFILE_UUID.validateConfiguration(
                                "http://cc-web:3000/api/yggdrasil"));
        assertDoesNotThrow(() -> PlayerUuidSource.OFFLINE.validateConfiguration(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> PlayerUuidSource.PROFILE_UUID.validateConfiguration(""));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        PlayerUuidSource.PROFILE_UUID.validateConfiguration(
                                "ftp://profiles.example.test"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        PlayerUuidSource.PROFILE_UUID.validateConfiguration(
                                "https://profiles.example.test?unexpected=true"));
    }
}
