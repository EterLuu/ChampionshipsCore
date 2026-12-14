package ink.ziip.championshipscore.platform.bukkit.telemetry;

import com.google.gson.Gson;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.nio.charset.StandardCharsets;
import java.util.function.Predicate;
import java.util.logging.Level;

/** Called on the target connection's owning thread. Authorization is rechecked at delivery. */
public final class TestTelemetryChannel {
    public static final String NAME = "cc:test_telemetry";
    private static final Gson JSON = new Gson();

    private TestTelemetryChannel() {}

    public static void register(Plugin plugin) {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, NAME);
    }

    public record Frame(
            int v,
            String source,
            String game,
            String map,
            String phase,
            int round,
            String role,
            long ts) {}

    public static void send(
            Plugin plugin,
            boolean enabled,
            Player player,
            Predicate<Player> leased,
            String source,
            String game,
            String map,
            String phase,
            int round,
            boolean spectator) {
        if (!enabled || player == null || !plugin.isEnabled()) return;
        try {
            if (!player.isOnline()
                    || plugin.getServer().getPlayer(player.getUniqueId()) != player
                    || !leased.test(player)) return;
            var frame =
                    new Frame(
                            1,
                            source,
                            game,
                            map,
                            phase,
                            round,
                            spectator ? "SPECTATOR" : "PLAYER",
                            System.currentTimeMillis());
            player.sendPluginMessage(
                    plugin, NAME, JSON.toJson(frame).getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "Test telemetry delivery failed", failure);
        }
    }
}
