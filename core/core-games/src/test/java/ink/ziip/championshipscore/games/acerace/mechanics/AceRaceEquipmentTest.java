package ink.ziip.championshipscore.games.acerace.mechanics;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ConfigurationStateExtension.class)
class AceRaceEquipmentTest {

    @Test
    void parsesSegmentEquipment() {
        assertEquals(
                AceRaceEquipment.DOLPHINS_GRACE, AceRaceEquipment.fromConfig("dolphins_grace"));
        assertEquals("海豚的恩惠", AceRaceEquipment.DOLPHINS_GRACE.displayName());
    }

    @Test
    void labelsFollowReloadWithoutChangingThePersistedEquipmentValue() throws Exception {
        AceRaceEquipment.ELYTRA.displayName();

        var core = allocate(TestPlugin.class);
        var config = new MessageConfig(core);
        var document = BundledYaml.load("message.yml");
        document.set("games.AceRace.equipment.elytra", "Reloaded equipment");
        config.loadFromConfiguration(document);
        assertEquals("Reloaded equipment", AceRaceEquipment.ELYTRA.displayName());
        assertEquals("elytra", AceRaceEquipment.ELYTRA.configValue());
        document.set("games.AceRace.equipment.elytra", null);
        config.loadFromConfiguration(document);
        assertEquals("鞘翅", AceRaceEquipment.ELYTRA.displayName());
    }
}
