package ink.ziip.championshipscore.worker.world;

import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldService;

import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.*;
import java.util.function.BooleanSupplier;

/** Restart only as a last resort, after both slots and the entire holding world have drained. */
public record WorkerWorldResetCoordinator(
        Plugin plugin, ManagedWorldService worlds, BooleanSupplier idle) {
    public void poll() {
        if (!worlds.needsRestart()
                || !idle.getAsBoolean()
                || !plugin.getServer().getOnlinePlayers().isEmpty()) return;
        if (!"1".equals(System.getenv("CC_WORLD_SUPERVISED"))) return;
        try {
            Files.writeString(
                    Path.of(".cc-world-restart"), "dual-idle\n", StandardOpenOption.CREATE_NEW);
            plugin.getServer().shutdown();
        } catch (IOException error) {
            plugin.getLogger().warning("Supervisor restart refused: " + error);
        }
    }
}
