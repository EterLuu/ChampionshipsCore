package ink.ziip.championshipscore.games.frosthunter.runtime;

import ink.ziip.championshipscore.core.presentation.display.DisplayAudience;
import ink.ziip.championshipscore.games.frosthunter.presentation.HuntItems;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;

import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.joml.Matrix4f;

import java.util.*;

/** Owns the temporary replacement inventory, movement locks and ice shell for one freeze. */
final class FrozenPlayers implements AutoCloseable {
    static final NamespacedKey LOCK = new NamespacedKey("championshipscore", "frosthunter_frozen");
    private final Plugin plugin;
    private final Map<UUID, Freeze> frozen = new HashMap<>();
    private final Set<UUID> remains = new HashSet<>();

    static final class Freeze {
        final ItemStack[] contents;
        final int held;
        UUID shell;

        Freeze(Player player) {
            var inventory = player.getInventory();
            held = inventory.getHeldItemSlot();
            contents =
                    Arrays.stream(inventory.getContents())
                            .map(item -> item == null ? null : item.clone())
                            .toArray(ItemStack[]::new);
        }

        void restore(Player player, int cooldown, boolean overtime) {
            if (overtime)
                for (int i = 0; i < contents.length; i++)
                    if (HuntItems.pick(contents[i])) contents[i] = null;
            var inv = player.getInventory();
            inv.setContents(contents);
            inv.setHeldItemSlot(held);
            player.setCooldown(Material.DIAMOND_PICKAXE, overtime ? 0 : cooldown);
        }
    }

    FrozenPlayers(Plugin plugin) {
        this.plugin = plugin;
    }

    private static void lock(Player player, Attribute attribute, boolean enabled) {
        var instance = player.getAttribute(attribute);
        if (instance == null) return;
        instance.removeModifier(LOCK);
        if (enabled)
            instance.addTransientModifier(
                    new AttributeModifier(LOCK, -1, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    private static BlockDisplay ice(Location at, Material type, float width, float height) {
        return at.getWorld()
                .spawn(
                        at,
                        BlockDisplay.class,
                        e -> {
                            e.setPersistent(false);
                            e.setGravity(false);
                            e.setBlock(type.createBlockData());
                            e.setTransformationMatrix(
                                    new Matrix4f()
                                            .translation(-width / 2, 0, -width / 2)
                                            .scale(width, height, width));
                        });
    }

    void freeze(Player player) {
        var id = player.getUniqueId();
        if (frozen.containsKey(id)) return;
        var state = new Freeze(player);
        frozen.put(id, state);
        player.clearActiveItem();
        player.setSprinting(false);
        lock(player, Attribute.MOVEMENT_SPEED, true);
        lock(player, Attribute.JUMP_STRENGTH, true);
        var inv = player.getInventory();
        // Team armour stays on, so onlookers can still tell friend from prey inside the ice.
        for (int i = 0; i < 36; i++) inv.setItem(i, new ItemStack(Material.ICE));
        inv.setItemInOffHand(null);
        var body = ice(player.getLocation(), Material.ICE, 1.04f, 1.98f);
        state.shell = body.getUniqueId();
        DisplayAudience.hide(plugin, player, body);
        player.getWorld()
                .spawnParticle(
                        Particle.SNOWFLAKE,
                        player.getLocation().add(0, 1, 0),
                        20,
                        .4,
                        .75,
                        .4,
                        .02);
        player.playSound(player.getLocation(), Sound.BLOCK_GLASS_PLACE, .7f, .7f);
    }

    void follow(Player player) {
        var state = frozen.get(player.getUniqueId());
        if (state == null || state.shell == null) return;
        if (Bukkit.getEntity(state.shell) instanceof BlockDisplay body) {
            var at = player.getLocation();
            if (body.getWorld() != at.getWorld() || body.getLocation().distanceSquared(at) > .0001)
                body.teleport(at);
        }
    }

    void remains(Player player) {
        var at = player.getLocation();
        for (int i = 0; i < 3; i++) {
            var piece =
                    ice(
                            at.clone().add((i - 1) * .32, 0, i == 1 ? .2 : -.15),
                            Material.BLUE_ICE,
                            .3f,
                            i == 1 ? .38f : .21f);
            remains.add(piece.getUniqueId());
        }
        at.getWorld()
                .spawnParticle(
                        Particle.BLOCK,
                        at.clone().add(0, .7, 0),
                        18,
                        .35,
                        .5,
                        .35,
                        Material.BLUE_ICE.createBlockData());
        player.playSound(at, Sound.BLOCK_GLASS_BREAK, .65f, .9f);
    }

    void thaw(Player player, int cooldown, boolean overtime) {
        var state = frozen.get(player.getUniqueId());
        if (state == null) return;
        clear(player);
        state.restore(player, cooldown, overtime);
        player.getWorld()
                .spawnParticle(
                        Particle.FLAME, player.getLocation().add(0, 1, 0), 18, .3, .6, .3, .02);
        player.playSound(player.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, .55f, 1.5f);
    }

    void clear(Player player) {
        var state = frozen.remove(player.getUniqueId());
        if (state == null) return;
        ResourceCleanup.run(
                () -> lock(player, Attribute.MOVEMENT_SPEED, false),
                () -> lock(player, Attribute.JUMP_STRENGTH, false),
                () -> player.getInventory().clear(),
                () -> {
                    if (state.shell != null
                            && Bukkit.getEntity(state.shell) instanceof BlockDisplay body) {
                        try {
                            DisplayAudience.show(plugin, player, body);
                        } finally {
                            body.remove();
                        }
                    }
                });
    }

    void forget(UUID id) {
        var state = frozen.remove(id);
        if (state != null && state.shell != null) remove(state.shell);
    }

    private static void remove(UUID id) {
        if (Bukkit.getEntity(id) instanceof BlockDisplay display) display.remove();
    }

    @Override
    public void close() {
        List<Runnable> cleanup = new ArrayList<>();
        for (var id : frozen.keySet())
            cleanup.add(
                    () -> {
                        var p = Bukkit.getPlayer(id);
                        if (p != null) clear(p);
                        else forget(id);
                    });
        for (var id : remains) cleanup.add(() -> remove(id));
        remains.clear();
        ResourceCleanup.run(cleanup.toArray(Runnable[]::new));
    }
}
