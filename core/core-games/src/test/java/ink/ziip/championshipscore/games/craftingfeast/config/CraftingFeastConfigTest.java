package ink.ziip.championshipscore.games.craftingfeast.config;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastOrderSequence;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

class CraftingFeastConfigTest {
    @Test
    void offlineCoordinatesValidateAndResolveTheReplacementWorld() throws Exception {
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        var live = new java.util.concurrent.atomic.AtomicReference<org.bukkit.World>();
        var lookups = new java.util.concurrent.atomic.AtomicInteger();
        set(
                plugin,
                "server",
                proxy(
                        org.bukkit.Server.class,
                        (p, m, a) -> {
                            if (!m.getName().equals("getWorld"))
                                throw new AssertionError(m.getName());
                            lookups.incrementAndGet();
                            assertEquals("feast", a[0]);
                            return live.get();
                        }));
        var config = new CraftingFeastConfig(plugin, "offline");
        var yaml =
                YamlConfiguration.loadConfiguration(
                        new InputStreamReader(
                                getClass().getResourceAsStream("/craftingfeast/map.yml"),
                                StandardCharsets.UTF_8));
        set(config, "configuration", yaml);
        config.bindActiveRuntimeWorld("feast");
        VectorConfig.write(yaml, "replication.origin", new Vector(0, 60, 0));
        VectorConfig.write(yaml, "replication.size", new Vector(32, 20, 32));
        for (String key :
                List.of(
                        "spawn",
                        "entrance",
                        "aisle",
                        "order-counter",
                        "order-board",
                        "spawns.spectator",
                        "spawns.introduction")) {
            yaml.set(key, java.util.Map.of("x", 2, "y", 64, "z", 2, "yaw", 90, "pitch", 0));
        }
        yaml.set("seats", List.of(java.util.Map.of("x", 3, "y", 64, "z", 4, "yaw", 0, "pitch", 0)));
        yaml.set("workstations.CRAFTING_TABLE", List.of(java.util.Map.of("x", 5, "y", 64, "z", 4)));
        yaml.set("requests.bread.material", "BREAD");
        yaml.set("requests.bread.points", 15);
        yaml.set("prepare.published", true);
        yaml.set("trash-bins", null);
        config.loadFromConfiguration(yaml);
        assertTrue(config.trashBinLocations().isEmpty());
        // Material predicates delegate to Paper's registry even on a server with no worlds.
        var block = field(Material.class, "blockType");
        var item = field(Material.class, "itemType");
        var oldBlock = block.get(Material.CRAFTING_TABLE);
        var oldItem = item.get(Material.BREAD);
        try {
            block.set(
                    Material.CRAFTING_TABLE,
                    (java.util.function.Supplier<org.bukkit.block.BlockType>)
                            () -> proxy(org.bukkit.block.BlockType.class, (p, m, a) -> false));
            item.set(
                    Material.BREAD,
                    (java.util.function.Supplier<org.bukkit.inventory.ItemType>)
                            () -> proxy(org.bukkit.inventory.ItemType.class, (p, m, a) -> 64));
            config.validate();
            config.setTrashBins(List.of(new Vector(5, 64, 4)));
            assertTrue(
                    assertThrows(IllegalArgumentException.class, config::validate)
                            .getMessage()
                            .contains("Overlapping workspace"));
            config.setTrashBins(List.of(new Vector(32, 64, 4)));
            assertTrue(
                    assertThrows(IllegalArgumentException.class, config::validate)
                            .getMessage()
                            .contains("outside restaurant"));
            VectorConfig.writeList(yaml, "trash-bins", List.of(new Vector(6, 64, 4)));
            config.loadFromConfiguration(yaml);
            config.validate();
            assertEquals(Set.of(Material.CRAFTING_TABLE), config.workstationPoints().keySet());
            config.setSeats(List.of(new ConfiguredLocation("outside", 3, 64, 4, 0f, 0f)));
            assertThrows(IllegalArgumentException.class, config::validate);
            config.setSeats(List.of(new ConfiguredLocation(null, 3, 64, 4, 0f, 0f)));
        } finally {
            block.set(Material.CRAFTING_TABLE, oldBlock);
            item.set(Material.BREAD, oldItem);
        }
        assertEquals(0, lookups.get());
        var original = proxy(org.bukkit.World.class, (p, m, a) -> "feast");
        var replacement = proxy(org.bukkit.World.class, (p, m, a) -> "feast");
        assertNull(config.getSpawn().getWorld());
        live.set(original);
        var first = config.getSpawn();
        assertSame(original, first.getWorld());
        first.setX(99);
        live.set(null);
        assertNull(config.getSpawn().getWorld());
        live.set(replacement);
        assertSame(replacement, config.getSpawn().getWorld());
        assertEquals(2, config.getSpawn().getX());
        assertSame(replacement, config.getIntroductionSpawnPoint().getWorld());
        assertSame(replacement, config.seatLocations().getFirst().getWorld());
        var view = (CraftingFeastConfig) config.runtimeView("feast", 100, 200);
        assertEquals(
                new Vector(170, 64, 204),
                view.at(view.trashBinLocations().getFirst(), 1).toVector());
    }

    @Test
    void bundledTemplateIsAnEmptyUnpublishedDraft() throws Exception {
        try (var stream = getClass().getResourceAsStream("/craftingfeast/map.yml")) {
            assertNotNull(stream);
            var yaml =
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(stream, StandardCharsets.UTF_8));
            var config = allocate(CraftingFeastConfig.class);
            assertEquals(CraftingFeastConfig.LATEST_VERSION, yaml.getInt("dont-edit-this.version"));
            assertEquals(CraftingFeastConfig.LATEST_VERSION, config.getLatestVersion());
            assertFalse(yaml.contains("world-name"));
            assertFalse(yaml.getBoolean("prepare.published"));
            assertTrue(yaml.getBoolean("prepare.dirty"));
            assertFalse(yaml.getBoolean("prepare.world-built"));
            assertEquals(5, yaml.getInt("vip-every"));
            assertEquals(80, yaml.getInt("arrival-start-percent"));
            assertEquals(150, yaml.getInt("arrival-peak-percent"));
            assertEquals(120, yaml.getInt("arrival-peak-seconds"));
            assertEquals(14, yaml.getInt("arrival-seconds"));
            assertEquals(24, yaml.getInt("delivery-order-seconds"));
            assertEquals(60, yaml.getInt("delivery-wait-seconds"));
            assertEquals(List.of(), yaml.getList("trash-bins"));
            assertTrue(yaml.getStringList("seats").isEmpty());
            assertTrue(yaml.getStringList("private-seats").isEmpty());
            assertTrue(yaml.getStringList("queue").isEmpty());
            assertTrue(yaml.getStringList("delivery-slots").isEmpty());
            assertTrue(yaml.getStringList("delivery-route").isEmpty());
            assertTrue(yaml.getConfigurationSection("resources").getKeys(false).isEmpty());
            assertTrue(yaml.getConfigurationSection("supplies").getKeys(false).isEmpty());
            assertTrue(yaml.getConfigurationSection("workstations").getKeys(false).isEmpty());
            assertTrue(yaml.getConfigurationSection("requests").getKeys(false).isEmpty());
            assertNull(config.getAreaPos1());
            assertNull(config.getAreaPos2());
            assertFalse(config.isPrepareReady());
            assertThrows(IllegalArgumentException.class, config::validate);
        }
    }

    @Test
    void defaultDeliveryIssuesFourOrdersBeforeArrivalAndWaitsOneMinute() throws Exception {
        var config =
                new CraftingFeastConfig(
                        allocate(ink.ziip.championshipscore.support.TestPlugin.class), "timing");
        try (var stream = getClass().getResourceAsStream("/craftingfeast/map.yml")) {
            config.loadFromConfiguration(
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(stream, StandardCharsets.UTF_8)));
        }
        assertEquals(18, config.pace().interval(0));
        assertEquals(9, config.pace().interval(config.pace().peakStart()));
        var delivery = new FeastDelivery(config.deliveryTiming(), 5);
        var bread = new FeastRequest("bread", "Bread", Material.BREAD, 1, 15);
        var issued = new ArrayList<Integer>();
        for (int second = 1; second <= 120; second++) {
            var tick = delivery.tick(index -> bread);
            if (tick.event() == FeastDelivery.Event.DISPATCHED
                    || tick.event() == FeastDelivery.Event.ORDER) issued.add(second);
            if (second == 120) assertEquals(FeastDelivery.Event.ARRIVED, tick.event());
        }
        assertEquals(List.of(45, 69, 93, 117), issued);
        assertEquals(4, delivery.orders().size());
        assertEquals(60, delivery.countdown());
        for (int second = 1; second < 60; second++)
            assertEquals(FeastDelivery.Event.NONE, delivery.tick(index -> bread).event());
        assertEquals(FeastDelivery.Event.EXPIRED, delivery.tick(index -> bread).event());
    }

    @Test
    void parsesMenuCluesGuestProfilesAndRejectsMalformedRequests() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(
                """
                requests:
                  bread:
                    name: 面包
                    material: BREAD
                    amount: 1
                    points: 40
                    profession: farmer
                    biome: plains
                  cookie:
                    name: 曲奇
                    material: COOKIE
                    amount: 4
                    points: 45
                    profession: farmer
                    biome: jungle
                  clue_009:
                    name: 喝了能解毒
                    answers: [MILK_BUCKET, HONEY_BOTTLE]
                    amount: 1
                    points: 100
                vip-guests:
                  royal_chef:
                    name: 御宴主厨
                    requests:
                      royal_chef_cake:
                        name: 蛋糕
                        material: CAKE
                        amount: 1
                        points: 190
                        profession: farmer
                        biome: plains
                special-guests:
                  fox:
                    name: 森林旅狐
                    entity: FOX
                    bonus-percent: 30
                    requests:
                      fox_cooked_rabbit:
                        name: 烤兔肉
                        material: COOKED_RABBIT
                        amount: 1
                        points: 120
                """);
        var config = allocate(CraftingFeastConfig.class);
        set(config, "requests", yaml.getConfigurationSection("requests"));
        set(config, "vipGuests", yaml.getConfigurationSection("vip-guests"));
        set(config, "specialGuests", yaml.getConfigurationSection("special-guests"));
        set(config, "vipBonusPercent", 50);

        assertEquals(3, config.menu().size());
        assertEquals(1, config.vipGuestList().size());
        assertEquals(
                Set.of("FOX"),
                config.specialGuestList().stream()
                        .map(g -> g.entity())
                        .collect(Collectors.toSet()));
        assertEquals(
                config.allRequests().size(),
                config.allRequests().stream().map(r -> r.id()).distinct().count());
        var cookie =
                config.menu().stream()
                        .filter(r -> r.id().equals("cookie"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(Material.COOKIE, cookie.material());
        assertEquals(4, cookie.amount());
        var drink = config.menu().stream().filter(r -> r.clue()).findFirst().orElseThrow();
        assertEquals("喝了能解毒", drink.name());
        assertNull(drink.material());
        assertEquals(Set.of(Material.MILK_BUCKET, Material.HONEY_BOTTLE), drink.answers());

        var sequence = new FeastOrderSequence(config.menu(), 410, 0);
        var tables = new HashSet<String>();
        var deliveries = new HashSet<String>();
        for (int i = 0; i < 3; i++) {
            tables.add(sequence.guest(i).request().id());
            deliveries.add(sequence.delivery(i).id());
        }
        assertEquals(Set.of("bread", "cookie", "clue_009"), tables);
        assertEquals(Set.of("bread", "cookie"), deliveries);

        yaml.set("requests.clue_009.answers", List.of("MILK_BUCKET", "NOT_AN_ITEM"));
        assertThrows(IllegalArgumentException.class, config::menu);
        yaml.set("requests.clue_009.answers", List.of("MILK_BUCKET"));
        yaml.set("requests.clue_009.material", "MILK_BUCKET");
        assertThrows(IllegalArgumentException.class, config::menu);
        yaml.set("requests.clue_009.material", null);
        yaml.set("requests.bread.amount", 0);
        assertThrows(IllegalArgumentException.class, config::menu);
    }
}
