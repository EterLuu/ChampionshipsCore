package ink.ziip.championshipscore.games.craftingfeast.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.instance.RoundTasks;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Drives the rule-introduction lesson of one Crafting Feast game: the restaurant clock and the
 * admission of every (re)connected cook into their own lesson kitchen. The shared introduction
 * keeps the tutorial timer, the recovery and the cancellation; this object only lives inside it.
 */
final class FeastLesson implements AutoCloseable {
    private final RuntimePlugin plugin;
    private final CraftingFeastSession area;
    private final long generation;

    /** Entity id per admitted connection; a new id means a reconnect that needs a fresh kitchen. */
    private final Map<UUID, Integer> connections = new HashMap<>();

    private RoundTasks.Handle task;
    private int ticks;
    private boolean closed;

    FeastLesson(RuntimePlugin plugin, CraftingFeastSession area) {
        this.plugin = plugin;
        this.area = area;
        generation = area.slot().captureGameGeneration();
    }

    void start(RoundTasks tasks) {
        task =
                tasks.repeat(
                        GameStageEnum.PREPARATION,
                        5L,
                        5L,
                        () -> {
                            if (!current()) {
                                close();
                                return;
                            }
                            try {
                                tick();
                            } catch (RuntimeException error) {
                                plugin.getLogger()
                                        .log(
                                                Level.SEVERE,
                                                MessageConfig.logText(
                                                        "logs.games.CraftingFeast.tutorial-failed"),
                                                error);
                                area.failLesson(error);
                            }
                        });
    }

    private boolean current() {
        return !closed
                && plugin.isLoaded()
                && generation == area.slot().captureGameGeneration()
                && area.lessonRunning();
    }

    private void tick() {
        ticks += 5;
        boolean second = ticks % 20 == 0;
        for (UUID id : area.participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !admissible(player)) {
                connections.remove(id);
                continue;
            }
            if (!Integer.valueOf(player.getEntityId()).equals(connections.get(id))) admit(player);
        }
        area.forEachRestaurant(restaurant -> restaurant.tick(second));
    }

    private boolean admissible(Player player) {
        return player.isOnline()
                && Bukkit.getPlayer(player.getUniqueId()) == player
                && area.isGameplayParticipant(player)
                && plugin.getGameManager().getBasePlayerArea(player.getUniqueId()) == area.slot();
    }

    /**
     * Gives a cook a clean lesson kitchen: survival for harvesting, empty inventory plus the normal
     * tools, and a place at their own team's kitchen spawn.
     */
    boolean admit(Player player) {
        if (!current()
                || !admissible(player)
                || !area.spawn(player)
                || !current()
                || !admissible(player)) return false;
        connections.put(player.getUniqueId(), player.getEntityId());
        player.setFlying(false);
        player.setAllowFlight(false);
        player.setFireTicks(0);
        player.setFallDistance(0F);
        player.setFoodLevel(20);
        player.getInventory().clear();
        for (var effect : player.getActivePotionEffects())
            player.removePotionEffect(effect.getType());
        // After the teleport: leaving a world can restore the game mode its protection imposed.
        player.setGameMode(GameMode.SURVIVAL);
        area.equip(player);
        return true;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (task != null) task.cancel();
        task = null;
        for (UUID id : connections.keySet()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null
                    && Integer.valueOf(player.getEntityId()).equals(connections.get(id))
                    && plugin.getGameManager().getBasePlayerArea(id) == area.slot()) {
                player.closeInventory();
                player.resetTitle();
                player.sendActionBar(Component.empty());
            }
        }
        connections.clear();
    }
}
