package ink.ziip.championshipscore.games.laser.presentation;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import net.kyori.adventure.text.Component;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class LaserCombatMessagesTest {
    private static MessageConfig config() throws Exception {
        var config = new MessageConfig(allocate(TestPlugin.class));
        var defaults = BundledYaml.load("message.yml");
        set(config, "bundledDefaults", defaults);
        config.loadFromConfiguration(defaults);
        return config;
    }

    @Test
    void combatParametersAreInsertedOnceAndReloadUsesCurrentLanguage() throws Exception {
        var config = config();
        var override = new YamlConfiguration();
        override.set("games.LaserBox.hit", "%attacker% -> %victim% [%gun%]");
        override.set("games.LaserBox.headshot", "HEAD %attacker% -> %victim% [%gun%]");
        override.set("games.LaserBox.reload-complete", "Reload %gun%");
        override.set("games.LaserBox.guns.rifle.name", "Rifle %gun% $\\");
        config.loadFromConfiguration(override);
        String expected = "A %victim% -> V %gun% [G %attacker% $\\]";
        assertEquals(
                expected,
                LaserCombatMessages.elimination(
                        LaserGun.HitRegion.BODY, "A %victim%", "V %gun%", "G %attacker% $\\"));
        assertEquals(
                "HEAD " + expected,
                LaserCombatMessages.elimination(
                        LaserGun.HitRegion.HEAD, "A %victim%", "V %gun%", "G %attacker% $\\"));
        var sent = new ArrayList<String>();
        var id = java.util.UUID.randomUUID();
        Player player =
                proxy(
                        Player.class,
                        (p, m, a) -> {
                            if (m.getName().equals("getUniqueId")) return id;
                            assertEquals("sendActionBar", m.getName());
                            sent.add(LegacyText.plainText(LegacyText.serialize((Component) a[0])));
                            return null;
                        });
        LaserCombatMessages.showReloadComplete(player, LaserGun.RIFLE);
        override.set("games.LaserBox.reload-complete", "Changed %gun%");
        config.loadFromConfiguration(override);
        LaserCombatMessages.showReloadComplete(player, LaserGun.RIFLE);
        assertEquals(List.of("Reload Rifle %gun% $\\", "Changed Rifle %gun% $\\"), sent);
    }

    @Test
    void missingLanguageInheritsBundledValuesWhileEmptyLanguageStaysEmpty() throws Exception {
        var config = config();
        var overrides = new YamlConfiguration();
        String defaultHit = LaserCombatMessages.elimination(LaserGun.HitRegion.BODY, "A", "B", "G");
        Component defaultHint =
                LaserCombatMessages.itemHint("strike", Component.text("定点爆破 · 右键打击敌人"));
        assertFalse(defaultHit.isBlank());
        assertEquals("定点爆破 · 右键打击敌人", LegacyText.plainText(LegacyText.serialize(defaultHint)));
        assertEquals(
                net.kyori.adventure.text.format.TextColor.color(0xFFF566), defaultHint.color());
        overrides.set("games.LaserBox.hit", "");
        overrides.set("games.LaserBox.headshot", "");
        overrides.set("games.LaserBox.item-strike", "");
        config.loadFromConfiguration(overrides);
        for (LaserGun.HitRegion region : List.of(LaserGun.HitRegion.BODY, LaserGun.HitRegion.HEAD))
            assertEquals("", LaserCombatMessages.elimination(region, "A", "B", "G"));
        assertEquals(
                "",
                LegacyText.serialize(
                        LaserCombatMessages.itemHint("strike", Component.text("定点爆破 · 右键打击敌人"))));
        config.loadFromConfiguration(new YamlConfiguration());
        assertEquals(
                defaultHit,
                LaserCombatMessages.elimination(LaserGun.HitRegion.BODY, "A", "B", "G"));
        assertEquals(
                defaultHint,
                LaserCombatMessages.itemHint("strike", Component.text("定点爆破 · 右键打击敌人")));
        overrides.set("games.LaserBox.item-strike", "Uncoloured");
        config.loadFromConfiguration(overrides);
        assertNull(LaserCombatMessages.itemHint("strike", Component.text("定点爆破 · 右键打击敌人")).color());
    }

    @Test
    void respawnFeedbackPreservesTickRoundingAndTitleDuration() throws Exception {
        config();
        LaserBoxMessages.LASER_BOX_RESPAWN_TITLE = "&eWait";
        LaserBoxMessages.LASER_BOX_RESPAWN_SUBTITLE = "&a%seconds% / %seconds%";
        var sent = new ArrayList<List<Object>>();
        Player player =
                proxy(
                        Player.class,
                        (p, m, a) -> {
                            assertEquals("sendTitle", m.getName());
                            sent.add(List.of(a));
                            return null;
                        });
        for (int ticks : List.of(1, 20, 21, 80)) LaserCombatMessages.showRespawn(player, ticks);
        assertEquals(4, sent.size());
        for (int i = 0; i < sent.size(); i++) {
            int seconds = List.of(1, 1, 2, 4).get(i);
            assertEquals(
                    List.of(
                            LegacyText.translateColorCodes("&eWait"),
                            LegacyText.translateColorCodes("&a" + seconds + " / " + seconds),
                            0,
                            25,
                            0),
                    sent.get(i));
        }
    }

    @Test
    void deathBeatAndRespawnedTitlesRenderDistinctKillerHeadshotAndEnvironmentFeedback()
            throws Exception {
        config();
        var sent = new ArrayList<List<Object>>();
        Player player =
                proxy(
                        Player.class,
                        (p, m, a) -> {
                            assertEquals("sendTitle", m.getName());
                            sent.add(List.of(a));
                            return null;
                        });
        LaserCombatMessages.showDeathBeat(player, "Alice", false, 80);
        LaserCombatMessages.showDeathBeat(player, "Bob", true, 61);
        LaserCombatMessages.showDeathBeat(player, null, false, 40);
        LaserCombatMessages.showRespawned(player);
        assertEquals(4, sent.size());
        assertTrue(LegacyText.plainText((String) sent.get(0).get(0)).contains("已阵亡"));
        assertTrue(LegacyText.plainText((String) sent.get(0).get(1)).contains("Alice"));
        assertTrue(LegacyText.plainText((String) sent.get(0).get(1)).contains("4 秒"));
        assertTrue(LegacyText.plainText((String) sent.get(1).get(1)).contains("爆头击败"));
        assertTrue(LegacyText.plainText((String) sent.get(1).get(1)).contains("Bob"));
        assertTrue(LegacyText.plainText((String) sent.get(2).get(1)).contains("意外倒下"));
        assertTrue(LegacyText.plainText((String) sent.get(2).get(1)).contains("2 秒"));
        assertTrue(LegacyText.plainText((String) sent.get(3).get(0)).contains("重新出发"));
    }
}
