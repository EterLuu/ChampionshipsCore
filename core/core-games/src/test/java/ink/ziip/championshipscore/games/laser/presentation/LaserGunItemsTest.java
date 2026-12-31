package ink.ziip.championshipscore.games.laser.presentation;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class LaserGunItemsTest {
    @Test
    void weaponTextInheritsBundledLanguageAndPreservesExplicitEmptyOverrides() throws Exception {
        var bundled = BundledYaml.load("message.yml");
        var config = new MessageConfig(allocate(TestPlugin.class));
        config.loadFromConfiguration(bundled);
        set(config, "bundledDefaults", bundled);
        var overrides = new YamlConfiguration();
        overrides.set("games.LaserBox.guns.sniper.name", "");
        overrides.set("games.LaserBox.guns.rifle.name", "&aCustom %ammo% $\\");
        config.loadFromConfiguration(overrides);
        assertEquals("", LaserGunItems.gunName(LaserGun.SNIPER));
        assertEquals(
                "Custom %ammo% $\\", LegacyText.plainText(LaserGunItems.gunName(LaserGun.RIFLE)));
        assertEquals(
                LegacyText.plainText(bundled.getString("games.LaserBox.guns.smg.name")),
                LegacyText.plainText(LaserGunItems.gunName(LaserGun.SMG)));
        overrides.set("games.LaserBox.guns.sniper.name", null);
        config.loadFromConfiguration(overrides);
        assertEquals(
                LegacyText.plainText(bundled.getString("games.LaserBox.guns.sniper.name")),
                LegacyText.plainText(LaserGunItems.gunName(LaserGun.SNIPER)));
        for (LaserGun gun : LaserGun.values()) {
            var values = LaserGunItems.presentation(gun);
            assertFalse(values.get("description").isBlank());
            assertFalse(values.get("controls").isBlank());
            assertTrue(values.get("magazine-summary").contains(Integer.toString(gun.magazine())));
            assertFalse(values.get("magazine-summary").contains("%seconds%"));
            assertFalse(values.get("fire-rate-summary").contains("%rate%"));
        }
    }

    @Test
    void bundledGunsUseThePlainWeaponClassAsTheirWholeName() {
        var bundled = BundledYaml.load("message.yml");
        for (var name :
                java.util.Map.of(
                                "sniper", "狙击枪",
                                "rifle", "步枪",
                                "smg", "冲锋枪",
                                "machine", "机枪",
                                "shotgun", "霰弹枪")
                        .entrySet())
            assertEquals(
                    name.getValue(),
                    LegacyText.plainText(
                            LegacyText.serialize(
                                    LegacyText.component(
                                            bundled.getString(
                                                    "games.LaserBox.guns."
                                                            + name.getKey()
                                                            + ".name")))));
    }

    @Test
    void bothGamesRequireTheirOwnWeaponMarkerEvenOnGunMaterials() {
        var box = new org.bukkit.NamespacedKey("test", "laserbox-item");
        var showdown = new org.bukkit.NamespacedKey("test", "lasershowdown-item");
        var item = mock(ItemStack.class, RETURNS_DEEP_STUBS);
        when(item.getType()).thenReturn(Material.COPPER_HOE);
        when(item.hasItemMeta()).thenReturn(true);
        var data = item.getItemMeta().getPersistentDataContainer();
        when(data.get(box, org.bukkit.persistence.PersistentDataType.STRING))
                .thenReturn("gun:rifle");
        assertEquals(LaserGun.RIFLE, LaserGunItems.gun(item, box));
        assertNull(LaserGunItems.gun(item, showdown));
    }

    @Test
    void secondSlotCountsRoundsAsPoppiesAndMarksAnEmptyMagazineWithOneWitherRose() {
        var key = new org.bukkit.NamespacedKey("test", "item");
        var player = mock(Player.class);
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        List<List<?>> made = new ArrayList<>();
        try (var stacks =
                mockConstruction(
                        ItemStack.class,
                        (item, context) -> {
                            made.add(context.arguments());
                            when(item.getType()).thenReturn((Material) context.arguments().get(0));
                        })) {
            LaserGunItems.syncAmmo(player, key, 12);
            LaserGunItems.syncAmmo(player, key, 0);
            assertEquals(
                    List.of(List.of(Material.POPPY, 12), List.of(Material.WITHER_ROSE, 1)), made);
            verify(inventory).setItem(1, stacks.constructed().get(0));
            verify(inventory).setItem(1, stacks.constructed().get(1));
        }
    }

    @Test
    void ammoAndSwordUseUprightNamesAndTheSwordIgnoresOldLore() throws Exception {
        var gui = BundledYaml.load("gui.yml");
        assertTrue(gui.getStringList("laser.equipment.melee.lore").isEmpty());
        gui.set("laser.equipment.melee.lore", List.of("Old instructions"));
        field(GuiConfig.class, "active").set(null, gui);
        ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var key = new org.bukkit.NamespacedKey("test", "item");
        var player = mock(Player.class);
        when(player.getInventory()).thenReturn(mock(org.bukkit.inventory.PlayerInventory.class));
        try (var stacks =
                mockConstruction(
                        ItemStack.class,
                        (item, context) -> {
                            var meta =
                                    mock(
                                            org.bukkit.inventory.meta.ItemMeta.class,
                                            RETURNS_DEEP_STUBS);
                            when(item.getItemMeta()).thenReturn(meta);
                        })) {
            LaserGunItems.syncAmmo(player, key, 25);
            LaserGunItems.syncAmmo(player, key, 0);
            var sword = LaserGunItems.meleeItem(key);
            verify(sword.getItemMeta(), never()).lore(anyList());
            assertEquals(3, stacks.constructed().size());
            for (var stack : stacks.constructed()) {
                verify(stack.getItemMeta())
                        .displayName(
                                argThat(
                                        name ->
                                                name.decoration(TextDecoration.ITALIC)
                                                        == TextDecoration.State.FALSE));
            }
        }
    }

    @Test
    void countingDownReusesTheSamePoppyStack() {
        var key = new org.bukkit.NamespacedKey("test", "item");
        var player = mock(Player.class);
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var meta = mock(org.bukkit.inventory.meta.ItemMeta.class);
        var data = mock(org.bukkit.persistence.PersistentDataContainer.class);
        var poppies = mock(ItemStack.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItem(1)).thenReturn(poppies);
        when(poppies.getType()).thenReturn(Material.POPPY);
        when(poppies.getAmount()).thenReturn(12);
        when(poppies.hasItemMeta()).thenReturn(true);
        when(poppies.getItemMeta()).thenReturn(meta);
        when(meta.getPersistentDataContainer()).thenReturn(data);
        when(data.get(key, org.bukkit.persistence.PersistentDataType.STRING)).thenReturn("ammo");
        LaserGunItems.syncAmmo(player, key, 12);
        verify(poppies, never()).setAmount(anyInt());
        LaserGunItems.syncAmmo(player, key, 11);
        verify(poppies).setAmount(11);
        verify(inventory, never()).setItem(anyInt(), any());
    }

    @Test
    void combatHudDoesNotInterpretTokensInsideConfiguredWeaponNames() {
        LaserBoxMessages.LASER_BOX_GUN_RIFLE_NAME = "Rifle %ammo% $\\";
        LaserBoxMessages.LASER_BOX_AMMO = "%gun% [%ammo%/%magazine%]";
        LaserBoxMessages.LASER_BOX_RELOAD = "%gun% [%seconds%]";
        List<String> sent = new ArrayList<>();
        var id = java.util.UUID.randomUUID();
        Player player =
                proxy(
                        Player.class,
                        (p, m, a) -> {
                            if (m.getName().equals("getUniqueId")) return id;
                            if (!m.getName().equals("sendActionBar"))
                                throw new AssertionError(m.getName());
                            sent.add(LegacyText.plainText(LegacyText.serialize((Component) a[0])));
                            return null;
                        });
        LaserGunItems.showCombatStatus(player, LaserGun.RIFLE, 7, 0, 0);
        LaserGunItems.showCombatStatus(player, LaserGun.RIFLE, 7, 30, 0);
        LaserGunItems.showCombatStatus(player, null, 0, 0, 0);
        assertEquals(List.of("Rifle %ammo% $\\ [7/12]", "Rifle %ammo% $\\ [1.5]"), sent);
    }
}
