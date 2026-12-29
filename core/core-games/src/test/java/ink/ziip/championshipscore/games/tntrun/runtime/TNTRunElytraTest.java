package ink.ziip.championshipscore.games.tntrun.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.TNTRunMessages;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.InvocationHandler;
import java.util.*;

@ExtendWith(ConfigurationStateExtension.class)
class TNTRunElytraTest {
    @ParameterizedTest
    @ValueSource(ints = {180, 240})
    void warnsAtThirtyCountsDownLastTenAndRemovesAtSixty(int duration) throws Exception {
        try (var f = new Fixture(duration)) {
            Person player = f.addPlayer(true);
            f.start();
            f.advance(29);
            assertTrue(f.area.messages.isEmpty());
            assertEquals(0, player.inventoryReads);
            f.advance(1);
            assertEquals(List.of("30:chat:warning 30"), f.area.messages);
            // A mutable map configuration cannot move the deadline of an already running round.
            f.area.slot().getGameConfig().setTimer(duration + 60);
            f.advance(29);
            assertEquals(Material.ELYTRA, player.items[38].getType());
            assertTrue(player.gliding);
            List<String> expected = new ArrayList<>(List.of("30:chat:warning 30"));
            expected.addAll(
                    List.of(
                            "50:bar:countdown 10",
                            "51:bar:countdown 9",
                            "52:bar:countdown 8",
                            "53:bar:countdown 7",
                            "54:bar:countdown 6",
                            "55:bar:countdown 5",
                            "56:bar:countdown 4",
                            "57:tick",
                            "57:bar:countdown 3",
                            "58:tick",
                            "58:bar:countdown 2",
                            "59:tick",
                            "59:bar:countdown 1"));
            assertEquals(expected, f.area.messages);
            f.advance(1);
            for (int slot : List.of(0, 12, 38, 40)) assertNull(player.items[slot], "slot " + slot);
            assertNull(player.crafting[1]);
            assertEquals(Material.AIR, player.cursor.getType());
            assertEquals(Material.LEATHER_BOOTS, player.items[36].getType());
            assertFalse(player.gliding);
            expected.add("60:bar:removed");
            f.advance(10);
            assertEquals(expected, f.area.messages);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {30, 59})
    void roundsEndingBeforeSixtySecondsDoNotAnnounceAnUnreachableRemoval(int duration)
            throws Exception {
        try (var f = new Fixture(duration)) {
            Person player = f.addPlayer(true);
            f.start();
            f.advance(duration);
            assertTrue(f.area.messages.isEmpty());
            assertEquals(0, player.inventoryReads);
            assertEquals(1, f.area.ends);
        }
    }

    @Test
    void usesCurrentParticipantsAndLeavesSpectatorsEliminatedAndUnrelatedPlayersAlone()
            throws Exception {
        try (var f = new Fixture(180)) {
            Person first = f.addPlayer(true);
            Person second = f.addPlayer(true);
            Person spectator = f.addPlayer(true);
            spectator.mode = GameMode.SPECTATOR;
            Person eliminated = f.addPlayer(true);
            f.area.getDeathPlayer().add(eliminated.id);
            Person unrelated = f.addPlayer(false);
            Person offline = f.addPlayer(true);
            f.online.remove(offline.id);
            f.start();
            f.advance(59);
            Person replacement = new Person(first.id);
            f.online.put(first.id, replacement.player);
            f.advance(1);
            assertNull(replacement.items[38]);
            assertNull(second.items[38]);
            for (Person excluded : List.of(first, spectator, eliminated, unrelated, offline)) {
                assertEquals(0, excluded.inventoryReads);
                assertEquals(Material.ELYTRA, excluded.items[38].getType());
                assertTrue(excluded.gliding);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"end", "disposed", "generation", "cancel"})
    void staleClockCannotRemoveEquipmentBroadcastOrEndAnotherRound(String state) throws Exception {
        try (var f = new Fixture(180)) {
            Person player = f.addPlayer(true);
            f.start();
            f.advance(59);
            f.area.messages.clear();
            switch (state) {
                case "end" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.END);
                case "disposed" -> set(f.area.slot(), "disposed", true);
                case "generation" -> set(f.area.slot(), "startGeneration", 1L);
                case "cancel" -> f.invoke("cancelTerrainTasks");
            }
            // Deliberately execute the cancelled callback, including its final onEnd.
            f.advance(121);
            assertTrue(f.area.messages.isEmpty());
            assertEquals(0, player.inventoryReads);
            assertEquals(0, f.area.ends);
        }
    }

    @Test
    void replacementRoundGetsItsOwnFullSixtySeconds() throws Exception {
        try (var f = new Fixture(180)) {
            Person player = f.addPlayer(true);
            f.start();
            f.advance(59);
            Runnable oldClock = f.clock;
            f.invoke("cancelTerrainTasks");
            f.area.second = 0;
            f.area.messages.clear();
            f.start();
            oldClock.run();
            assertEquals(180, f.area.remainingSeconds());
            assertTrue(f.area.messages.isEmpty());
            f.advance(59);
            assertEquals(0, player.inventoryReads);
            f.advance(1);
            assertNull(player.items[38]);
            assertEquals("60:bar:removed", f.area.messages.getLast());
        }
    }

    private static final class Area extends TNTRunSession {
        List<String> messages;
        int second;
        int ends;

        Area() {
            super(null);
        }

        @Override
        protected void beforeSettlement() {
            ends++;
            try {
                set(slot, "activeSession", null);
            } catch (ReflectiveOperationException ex) {
                throw new AssertionError(ex);
            }
        }
    }

    @Test
    void rainWarnsExactlyOnceThreeSecondsBeforeEachWave() throws Exception {
        try (var f = new Fixture(180)) {
            Person player = f.addPlayer(true);
            f.start();
            f.advance(159);
            assertEquals(List.of(42, 87, 127, 157), f.rainWarnings);
            assertEquals(4, Collections.frequency(player.sounds, Sound.BLOCK_NOTE_BLOCK_BELL));
        }
    }

    private static final class Fixture implements AutoCloseable {
        final List<Integer> rainWarnings = new ArrayList<>();
        final Object previous = field(Bukkit.class, "server").get(null);
        final Area area = InstanceFixture.isolated(Area.class);
        final Map<UUID, Player> online = new HashMap<>();
        Runnable clock;

        Fixture(int duration) throws Exception {
            BukkitTask task = proxy(BukkitTask.class, (p, m, a) -> null);
            BukkitScheduler scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (!m.getName().equals("runTaskTimer"))
                                    throw new AssertionError(m.getName());
                                if ((long) a[3] == 20L) {
                                    assertEquals(20L, a[2]);
                                    clock = (Runnable) a[1];
                                }
                                return task;
                            });
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getScheduler" -> scheduler;
                                        case "getPlayer" -> online.get(a[0]);
                                        default -> throw new AssertionError(m.getName());
                                    });
            field(Bukkit.class, "server").set(null, server);
            var plugin = allocate(TestPlugin.class);
            set(plugin, "server", server);
            var manager = allocate(GameManager.class);
            set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
            set(plugin, "gameManager", manager);
            var config = allocate(TNTRunConfig.class);
            set(config, "configuration", new YamlConfiguration());
            config.setTimer(duration);
            config.setCopies(1);
            config.setCopySize(new org.bukkit.util.Vector(10, 10, 10));
            ink.ziip.championshipscore.core.game.instance.InstanceFixture.silenceTimer(area.slot());
            set(area, "timerBar", area.slot().sessionResources().timer());
            InstanceFixture.plugin(area, plugin);
            set(
                    area.slot(),
                    "audience",
                    org.mockito.Mockito.mock(
                            ink.ziip.championshipscore.core.game.instance.GameAudience.class));
            set(area.slot(), "scheduler", scheduler);
            InstanceFixture.configure(area, config);
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
            InstanceFixture.roster(area, new ArrayList<UUID>());
            set(area, "deathPlayer", new ArrayList<UUID>());
            set(area, "nonStarters", new java.util.HashSet<UUID>());
            set(area, "playerSpawnLocations", new HashMap<UUID, Location>());
            area.messages = new ArrayList<>();
            set(
                    area,
                    "audience",
                    new ink.ziip.championshipscore.core.game.instance.GameAudience(area.slot()) {
                        @Override
                        public void message(String message) {
                            area.messages.add(area.second + ":chat:" + message);
                        }

                        @Override
                        public void toast(String category, Component pill) {
                            assertEquals("rain", category);
                            assertEquals(
                                    "TNT 雨将在 3秒 后开始",
                                    PlainTextComponentSerializer.plainText().serialize(pill));
                            rainWarnings.add(area.second);
                        }

                        @Override
                        public void timerNote() {
                            area.messages.add(area.second + ":tick");
                        }

                        @Override
                        public void actionBar(String message) {
                            if (!message.startsWith("rain"))
                                area.messages.add(area.second + ":bar:" + message);
                        }
                    });
            TNTRunMessages.TNT_RUN_BOSS_BAR = "%time%";
            TNTRunMessages.TNT_RUN_BOSS_BAR_TNT_RAIN = "%time% %rain-time%";
            TNTRunMessages.TNT_RUN_TNT_RAIN = "rain";
            TNTRunMessages.TNT_RUN_ELYTRA_REMOVAL_WARNING = "warning %time%";
            TNTRunMessages.TNT_RUN_ELYTRA_REMOVAL_COUNT_DOWN = "countdown %time%";
            TNTRunMessages.TNT_RUN_ELYTRA_REMOVED = "removed";
        }

        Person addPlayer(boolean participant) {
            Person person = new Person(UUID.randomUUID());
            online.put(person.id, person.player);
            if (participant) {
                var ids = new ArrayList<>(area.participants());
                ids.add(person.id);
                try {
                    InstanceFixture.roster(area, ids);
                } catch (ReflectiveOperationException ex) {
                    throw new AssertionError(ex);
                }
            }
            return person;
        }

        void start() throws Exception {
            invoke("beginGameProgress");
        }

        void advance(int seconds) {
            for (int i = 0; i < seconds; i++) {
                area.second++;
                clock.run();
            }
        }

        void invoke(String name) throws Exception {
            var method = TNTRunSession.class.getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(area);
        }

        @Override
        public void close() throws Exception {
            try {
                invoke("cancelTerrainTasks");
            } finally {
                field(Bukkit.class, "server").set(null, previous);
            }
        }
    }

    private static final class Person {
        final UUID id;
        final Player player;
        final List<Sound> sounds = new ArrayList<>();
        final ItemStack[] items = new ItemStack[41], crafting = new ItemStack[5];
        ItemStack cursor = new Stack(Material.ELYTRA);
        GameMode mode = GameMode.ADVENTURE;
        boolean gliding = true;
        int inventoryReads;

        Person(UUID id) {
            this.id = id;
            for (int slot : List.of(0, 12, 38, 40)) items[slot] = new Stack(Material.ELYTRA);
            items[36] = new Stack(Material.LEATHER_BOOTS);
            crafting[1] = new Stack(Material.ELYTRA);
            PlayerInventory inventory = proxy(PlayerInventory.class, inventory(items));
            Inventory top = proxy(CraftingInventory.class, inventory(crafting));
            InventoryView view =
                    proxy(
                            InventoryView.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getTopInventory" -> top;
                                        default -> throw new AssertionError(m.getName());
                                    });
            player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getGameMode" -> mode;
                                        case "isDead" -> false;
                                        case "getLocation" -> new Location(null, 0, 64, 0);
                                        case "playSound" -> {
                                            sounds.add((Sound) a[1]);
                                            yield null;
                                        }
                                        case "getInventory" -> {
                                            inventoryReads++;
                                            yield inventory;
                                        }
                                        case "getOpenInventory" -> view;
                                        case "getItemOnCursor" -> cursor;
                                        case "setItemOnCursor" -> {
                                            cursor =
                                                    a[0] == null
                                                            ? new Stack(Material.AIR)
                                                            : (ItemStack) a[0];
                                            yield null;
                                        }
                                        case "isGliding" -> gliding;
                                        case "setGliding" -> {
                                            gliding = (boolean) a[0];
                                            yield null;
                                        }
                                        default -> throw new AssertionError(m.getName());
                                    });
        }

        private InvocationHandler inventory(ItemStack[] contents) {
            return (p, m, a) ->
                    switch (m.getName()) {
                        case "getSize" -> contents.length;
                        case "getItem" -> contents[(int) a[0]];
                        case "setItem" -> {
                            contents[(int) a[0]] = (ItemStack) a[1];
                            yield null;
                        }
                        default -> throw new AssertionError(m.getName());
                    };
        }
    }

    private static final class Stack extends ItemStack {
        final Material material;

        Stack(Material material) {
            this.material = material;
        }

        @Override
        public Material getType() {
            return material;
        }
    }
}
