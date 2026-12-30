package ink.ziip.championshipscore.games.craftingfeast.config;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.craftingfeast.FeastTestServer;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastOrderSequence;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

class CraftingFeastConfigTest {
    @Test
    void offlineCoordinatesValidateAndResolveTheReplacementWorld() throws Exception {
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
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
        VectorConfig.writeList(yaml, "resources.OAK_LOG", List.of(new Vector(8, 64, 4)));
        yaml.set("requests.planks.material", "OAK_PLANKS");
        yaml.set("requests.planks.points", 15);
        yaml.set("trash-bins", null);
        try (var server =
                new FeastTestServer(
                        FeastTestServer.recipe(
                                ShapedRecipe.class, Material.OAK_LOG, Material.OAK_PLANKS))) {
            server.block(Material.CRAFTING_TABLE);
            server.block(Material.OAK_LOG);
            server.item(Material.OAK_PLANKS);
            config.loadFromConfiguration(yaml);
            assertTrue(config.trashBinLocations().isEmpty());
            assertEquals(List.of(), config.getRejectedSettings());
            VectorConfig.writeList(
                    yaml, "trash-bins", List.of(new Vector(5, 64, 4), new Vector(32, 64, 4)));
            yaml.set("queue", List.of(yaml.get("spawn")));
            yaml.set("arrival-seconds", 1);
            server.nonBlock(Material.BREAD);
            server.item(Material.BREAD);
            yaml.set("requests.bread.material", "BREAD");
            yaml.set("requests.bread.points", 10);
            VectorConfig.writeList(yaml, "resources.BREAD", List.of(new Vector(7, 64, 4)));
            config.loadFromConfiguration(yaml);
            assertEquals(
                    Set.of(
                            "trash-bins[0]",
                            "trash-bins[1]",
                            "queue[0]",
                            "arrival-seconds",
                            "resources.BREAD",
                            "requests.bread"),
                    Set.copyOf(config.getRejectedSettings()));
            assertEquals(Set.of(Material.OAK_LOG), config.resourcePoints().keySet());
            yaml.set("resources.BREAD", null);
            yaml.set("requests.bread", null);
            yaml.set("queue", List.of());
            yaml.set("arrival-seconds", 14);
            VectorConfig.writeList(yaml, "trash-bins", List.of(new Vector(6, 64, 4)));
            config.loadFromConfiguration(yaml);
            assertEquals(List.of(), config.getRejectedSettings());
            assertEquals(Set.of(Material.CRAFTING_TABLE), config.workstationPoints().keySet());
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
            assertEquals(30, yaml.getInt("delivery-first-seconds"));
            assertEquals(90, yaml.getInt("delivery-wait-seconds"));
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
        }
    }

    @Test
    void defaultDeliveryOpensAfterHalfAMinuteForNinetySeconds() throws Exception {
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
        var config = new CraftingFeastConfig(plugin, "timing");
        try (var stream = getClass().getResourceAsStream("/craftingfeast/map.yml")) {
            config.loadFromConfiguration(
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(stream, StandardCharsets.UTF_8)));
        }
        assertEquals(18, config.pace().interval(0));
        assertEquals(9, config.pace().interval(config.pace().peakStart()));
        assertEquals(new FeastDelivery.Timing(30, 90, 20), config.deliveryTiming());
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
        var settings = new MapSettings(yaml);
        var menu = FeastMenu.read(settings, 50);
        assertEquals(List.of(), settings.rejectedKeys());
        assertEquals(3, menu.orders().size());
        assertEquals(1, menu.vips().size());
        assertEquals(
                Set.of("FOX"),
                menu.specials().stream().map(g -> g.entity()).collect(Collectors.toSet()));
        assertEquals(
                menu.allRequests().size(),
                menu.allRequests().stream().map(r -> r.id()).distinct().count());
        var cookie =
                menu.orders().stream()
                        .filter(r -> r.id().equals("cookie"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(Material.COOKIE, cookie.material());
        assertEquals(4, cookie.amount());
        var drink = menu.orders().stream().filter(r -> r.clue()).findFirst().orElseThrow();
        assertEquals("喝了能解毒", drink.name());
        assertNull(drink.material());
        assertEquals(Set.of(Material.MILK_BUCKET, Material.HONEY_BOTTLE), drink.answers());

        var sequence = new FeastOrderSequence(menu.orders(), 410, 0);
        var tables = new HashSet<String>();
        var deliveries = new HashSet<String>();
        for (int i = 0; i < 3; i++) {
            tables.add(sequence.guest(i).request().id());
            deliveries.add(sequence.delivery(i).id());
        }
        assertEquals(Set.of("bread", "cookie", "clue_009"), tables);
        assertEquals(Set.of("bread", "cookie"), deliveries);

        yaml.set("requests.clue_009.answers", List.of("MILK_BUCKET", "NOT_AN_ITEM"));
        yaml.set("requests.clue_009.material", "MILK_BUCKET");
        yaml.set("requests.bread.amount", 0);
        yaml.set("special-guests.fox.entity", "VILLAGER");
        var invalid = new MapSettings(yaml);
        FeastMenu.read(invalid, 50);
        assertTrue(
                invalid.rejectedKeys()
                        .containsAll(
                                List.of(
                                        "requests.clue_009.answers[1]",
                                        "requests.clue_009.material",
                                        "requests.bread.amount",
                                        "special-guests.fox.entity")));
    }
}
