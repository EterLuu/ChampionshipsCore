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
    public static final String BOT_STATE_CHANNEL = "cc:bot_state";
    private static final Gson JSON = new Gson();

    private TestTelemetryChannel() {}

    public static void register(Plugin plugin) {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, NAME);
    }

    public static void registerBotState(Plugin plugin) {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, BOT_STATE_CHANNEL);
    }

    public record Frame(
            int v,
            String source,
            String game,
            String map,
            String phase,
            int round,
            String role,
            long ts,
            String stage,
            Integer totalRounds,
            Integer timerRemaining,
            Long serverTick,
            Boolean movementFrozen,
            Boolean ruleIntroduction,
            Boolean finale,
            Boolean participant) {
        public Frame(
                int v,
                String source,
                String game,
                String map,
                String phase,
                int round,
                String role,
                long ts,
                String stage,
                Integer totalRounds,
                Integer timerRemaining,
                Long serverTick,
                Boolean movementFrozen,
                Boolean ruleIntroduction) {
            this(
                    v,
                    source,
                    game,
                    map,
                    phase,
                    round,
                    role,
                    ts,
                    stage,
                    totalRounds,
                    timerRemaining,
                    serverTick,
                    movementFrozen,
                    ruleIntroduction,
                    null,
                    null);
        }

        public Frame(
                int v,
                String source,
                String game,
                String map,
                String phase,
                int round,
                String role,
                long ts,
                String stage,
                Integer totalRounds,
                Integer timerRemaining,
                Long serverTick,
                Boolean movementFrozen) {
            this(
                    v,
                    source,
                    game,
                    map,
                    phase,
                    round,
                    role,
                    ts,
                    stage,
                    totalRounds,
                    timerRemaining,
                    serverTick,
                    movementFrozen,
                    null);
        }

        public Frame(
                int v,
                String source,
                String game,
                String map,
                String phase,
                int round,
                String role,
                long ts) {
            this(v, source, game, map, phase, round, role, ts, null, null, null, null, null);
        }
    }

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
        send(
                plugin, enabled, player, leased, source, game, map, phase, round, spectator, null,
                null, null, null, null);
    }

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
            boolean spectator,
            String stage,
            Integer totalRounds,
            Integer timerRemaining,
            Long serverTick,
            Boolean movementFrozen) {
        send(
                plugin,
                enabled,
                player,
                leased,
                source,
                game,
                map,
                phase,
                round,
                spectator,
                stage,
                totalRounds,
                timerRemaining,
                serverTick,
                movementFrozen,
                null);
    }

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
            boolean spectator,
            String stage,
            Integer totalRounds,
            Integer timerRemaining,
            Long serverTick,
            Boolean movementFrozen,
            Boolean ruleIntroduction) {
        sendToChannel(
                NAME,
                plugin,
                enabled,
                player,
                leased,
                source,
                game,
                map,
                phase,
                round,
                spectator,
                stage,
                totalRounds,
                timerRemaining,
                serverTick,
                movementFrozen,
                ruleIntroduction,
                null,
                null);
    }

    public static void sendBotState(
            Plugin plugin,
            Player player,
            Predicate<Player> authorized,
            String source,
            String game,
            String map,
            String phase,
            int round,
            boolean spectator,
            String stage,
            Integer totalRounds,
            Integer timerRemaining,
            Long serverTick,
            Boolean movementFrozen,
            Boolean ruleIntroduction) {
        sendBotState(
                plugin,
                player,
                authorized,
                source,
                game,
                map,
                phase,
                round,
                spectator,
                stage,
                totalRounds,
                timerRemaining,
                serverTick,
                movementFrozen,
                ruleIntroduction,
                null,
                null);
    }

    public static void sendBotState(
            Plugin plugin,
            Player player,
            Predicate<Player> authorized,
            String source,
            String game,
            String map,
            String phase,
            int round,
            boolean spectator,
            String stage,
            Integer totalRounds,
            Integer timerRemaining,
            Long serverTick,
            Boolean movementFrozen,
            Boolean ruleIntroduction,
            Boolean finale,
            Boolean participant) {
        sendToChannel(
                BOT_STATE_CHANNEL,
                plugin,
                true,
                player,
                authorized,
                source,
                game,
                map,
                phase,
                round,
                spectator,
                stage,
                totalRounds,
                timerRemaining,
                serverTick,
                movementFrozen,
                ruleIntroduction,
                finale,
                participant);
    }

    private static void sendToChannel(
            String channel,
            Plugin plugin,
            boolean enabled,
            Player player,
            Predicate<Player> authorized,
            String source,
            String game,
            String map,
            String phase,
            int round,
            boolean spectator,
            String stage,
            Integer totalRounds,
            Integer timerRemaining,
            Long serverTick,
            Boolean movementFrozen,
            Boolean ruleIntroduction,
            Boolean finale,
            Boolean participant) {
        if (!enabled || player == null || !plugin.isEnabled()) return;
        try {
            if (!player.isOnline()
                    || plugin.getServer().getPlayer(player.getUniqueId()) != player
                    || !authorized.test(player)) return;
            var frame =
                    new Frame(
                            1,
                            source,
                            game,
                            map,
                            phase,
                            round,
                            spectator ? "SPECTATOR" : "PLAYER",
                            System.currentTimeMillis(),
                            stage,
                            totalRounds,
                            timerRemaining,
                            serverTick,
                            movementFrozen,
                            ruleIntroduction,
                            finale,
                            participant);
            var payload = JSON.toJsonTree(frame).getAsJsonObject();
            // Report only the recipient's own server state. Managed spectators see
            // Adventure on the wire, so the client cannot infer these flags itself.
            if (BOT_STATE_CHANNEL.equals(channel)) {
                var state = new com.google.gson.JsonObject();
                state.addProperty("mode", player.getGameMode().name());
                state.addProperty("dead", player.isDead());
                state.addProperty(
                        "invulnerable",
                        ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService
                                .markedInvulnerable(player));
                state.addProperty("genericProtection", player.isInvulnerable());
                state.addProperty("flight", player.getAllowFlight());
                state.addProperty("noPhysics", player.hasNoPhysics());
                state.addProperty("collidable", player.isCollidable());
                state.addProperty(
                        "nightVision",
                        player.getActivePotionEffects().stream()
                                .anyMatch(
                                        effect ->
                                                effect.getType()
                                                        .equals(
                                                                org.bukkit.potion.PotionEffectType
                                                                        .NIGHT_VISION)));
                state.addProperty("empty", player.getInventory().isEmpty());
                state.addProperty("invisible", player.isInvisible());
                payload.add("playerState", state);
            }
            player.sendPluginMessage(
                    plugin, channel, JSON.toJson(payload).getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(Level.WARNING, "Telemetry delivery failed on " + channel, failure);
        }
    }
}
