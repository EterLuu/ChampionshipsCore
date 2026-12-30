package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.games.iamnotarobot.model.SliderArt;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderMapIds;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderPuzzle;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderStationId;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;
import ink.ziip.championshipscore.platform.bukkit.map.*;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.*;

/**
 * Fixed virtual IDs per plugin. Overlapping arenas lease the same edition of the eight postcards.
 */
public final class SliderMaps {
    private final Plugin plugin;
    private final ItemStack[] items = new ItemStack[SliderMapIds.COUNT];
    final SliderWork work;
    final JointWork jointWork;
    private Edition current;

    public SliderMaps(ink.ziip.championshipscore.core.RuntimePlugin plugin) {
        this.plugin = plugin;
        work = new SliderWork(plugin);
        jointWork = new JointWork(plugin);
    }

    static final class Edition {
        final long seed = ThreadLocalRandom.current().nextLong();
        CompletableFuture<byte[][]> artwork;
        int retryAt;
        final Set<SliderAudience> halls = new LinkedHashSet<>();
        final Map<World, Integer> worlds = new HashMap<>();
        final SliderBandwidth bandwidth = new SliderBandwidth();
        final SliderDelivery delivery = new SliderDelivery();
        org.bukkit.scheduler.BukkitTask stream;
        final SliderMapPackets packets = new SliderMapPackets();
        boolean published;
        final byte[][] tiles = new byte[SliderMapIds.COUNT][];
        byte[][] screens;
    }

    Edition acquire(World world) {
        if (current == null) {
            if (items[0] == null)
                for (int i = items.length - 1; i >= 0; i--) {
                    var item = new ItemStack(Material.FILLED_MAP);
                    VirtualMaps.bindMapId(item, SliderMapIds.id(i));
                    items[i] = item;
                }
            Edition edition = new Edition();
            try {
                plugin.getLogger().info("Preparing slider postcards " + edition.seed);
                generate(edition);
                edition.stream =
                        Bukkit.getScheduler().runTaskTimer(plugin, () -> prefetch(edition), 1, 1);
                current = edition;
            } catch (RuntimeException failure) {
                if (edition.artwork != null) edition.artwork.cancel(false);
                edition.packets.close();
                throw failure;
            }
        }
        current.worlds.merge(world, 1, Integer::sum);
        return current;
    }

    private void prefetch(Edition edition) {
        if (current != edition) return;
        long now = System.nanoTime();
        edition.bandwidth.observe(now, edition.packets.drainBytes());
        publishIfReady(edition);
        if (!edition.published) return;
        boolean pending = false;
        for (var world : edition.worlds.keySet()) {
            for (var viewer : world.getPlayers()) {
                var viewerId = viewer.getUniqueId();
                edition.delivery.enter(viewerId);
                if (!edition.delivery.needsPixels(viewerId)) continue;
                pending = true;
                var location = viewer.getLocation();
                for (var hall : edition.halls) hall.prioritize(viewer, location);
            }
        }
        if (pending)
            edition.delivery.slice(
                    now,
                    edition.bandwidth,
                    (id, slot) -> {
                        var p = Bukkit.getPlayer(id);
                        return p != null
                                && edition.worlds.containsKey(p.getWorld())
                                && push(edition, p, slot);
                    });
    }

    private ExecutorService artists;

    private void stopArtists() {
        if (artists != null) {
            artists.shutdownNow();
            artists = null;
        }
    }

    private void generate(Edition edition) {
        if (artists == null)
            artists =
                    Executors.newFixedThreadPool(
                            Math.min(4, Runtime.getRuntime().availableProcessors()),
                            Thread.ofPlatform().daemon().name("slider-art-", 0).factory());
        byte[][] screens = new byte[SliderStationId.values().length * 2][];
        var tasks = new CompletableFuture<?>[screens.length];
        var result = new CompletableFuture<byte[][]>();
        edition.artwork = result;
        for (var hall : SliderStationId.values())
            for (int round = 1; round <= 2; round++) {
                int slot = hall.ordinal() * 2 + round - 1;
                int number = round;
                tasks[slot] =
                        CompletableFuture.runAsync(
                                () -> {
                                    if (result.isCancelled()) return;
                                    var card = SliderArt.postcard(edition.seed, hall, number);
                                    screens[slot] = SliderArt.mapPixels(card.draw());
                                },
                                artists);
            }
        CompletableFuture.allOf(tasks)
                .whenComplete(
                        (ignored, error) -> {
                            if (error != null) result.completeExceptionally(error);
                            else result.complete(screens);
                        });
    }

    /** Only invoked by a generation-checked match clock on the game thread. */
    void publishIfReady(Edition edition) {
        if (edition == null || edition != current || edition.published) return;
        if (edition.artwork == null) {
            if (Bukkit.getCurrentTick() - edition.retryAt >= 0) generate(edition);
            return;
        }
        if (!edition.artwork.isDone()) return;
        byte[][] screens;
        try {
            screens = edition.artwork.join();
        } catch (CompletionException failure) {
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.WARNING,
                            "Retrying slider postcards in five seconds",
                            failure.getCause());
            edition.artwork = null;
            edition.retryAt = Bukkit.getCurrentTick() + 100;
            return;
        }
        edition.screens = screens;
        edition.published = true;
        plugin.getLogger().info("Published slider postcards " + edition.seed);
    }

    void release(Edition edition, World world) {
        if (edition == null || edition != current) return;
        edition.worlds.computeIfPresent(world, (w, n) -> n == 1 ? null : n - 1);
        if (!edition.worlds.containsKey(world) && world != null)
            for (var p : world.getPlayers()) forget(p);
        if (!edition.worlds.isEmpty()) return;
        closeEdition(edition);
    }

    private void closeEdition(Edition edition) {
        current = null;
        edition.stream.cancel();
        if (edition.artwork != null) edition.artwork.cancel(false);
        if (!edition.published)
            plugin.getLogger().info("Discarded slider postcards " + edition.seed);
        edition.packets.close();
    }

    boolean ready(Edition edition) {
        return edition == current && edition.published;
    }

    static byte[] tile(byte[] screen, int index) {
        int offset =
                index / SliderPuzzle.MAP_COLUMNS * 128 * SliderArt.WIDTH
                        + index % SliderPuzzle.MAP_COLUMNS * 128;
        byte[] pixels = new byte[16384];
        for (int y = 0; y < 128; y++)
            System.arraycopy(screen, offset + y * SliderArt.WIDTH, pixels, y * 128, 128);
        return pixels;
    }

    ItemStack item(SliderStationId hall, int round, int tile) {
        return items[SliderMapIds.index(hall, round, tile)];
    }

    boolean push(Edition edition, Player viewer, int slot) {
        if (edition != current || !edition.published) return false;
        if (edition.tiles[slot] == null)
            edition.tiles[slot] =
                    tile(edition.screens[slot / SliderMapIds.TILES], slot % SliderMapIds.TILES);
        return edition.packets.push(viewer, SliderMapIds.id(slot), edition.tiles[slot]);
    }

    void forget(Player viewer) {
        if (current != null) current.delivery.forget(viewer.getUniqueId());
    }

    public void unload() {
        ResourceCleanup.run(
                () -> {
                    if (current != null) closeEdition(current);
                },
                this::stopArtists,
                work::unload,
                jointWork::unload);
    }
}
