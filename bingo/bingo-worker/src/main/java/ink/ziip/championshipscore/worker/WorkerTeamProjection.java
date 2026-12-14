package ink.ziip.championshipscore.worker;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

/** Folia has no writable scoreboard. Each connection owns just its view of this match's teams. */
final class WorkerTeamProjection {
    private static final AtomicInteger NEXT =
            new AtomicInteger(java.util.concurrent.ThreadLocalRandom.current().nextInt());
    private final String prefix = "cb" + Integer.toUnsignedString(NEXT.incrementAndGet(), 36) + "_";
    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final Map<Integer, TeamSnapshot> teams;
    private final Map<UUID, Viewer> viewers = new HashMap<>();
    private final Sender sender;
    private boolean closed;
    private Map<Integer, Set<String>> snapshot;

    interface Sender {
        void send(Player player, String id, TeamSnapshot team, TeamMode mode, Set<String> names);
    }

    WorkerTeamProjection(Plugin plugin, MatchManifest manifest) {
        this(plugin, manifest.teamsById(), WorkerTeamProjection::send);
    }

    WorkerTeamProjection(Plugin plugin, Map<Integer, TeamSnapshot> teams, Sender sender) {
        this.plugin = plugin;
        scheduler = new PlatformScheduler(plugin);
        this.teams = teams;
        this.sender = sender;
    }

    synchronized void connected(Player player, PlayerSnapshot role) {
        if (closed || plugin.getServer().getPlayer(role.uuid()) != player) return;
        var viewer = viewers.get(role.uuid());
        if (viewer == null || viewer.player != player) {
            viewer = new Viewer(player, role.uuid(), player.getName());
            viewers.put(role.uuid(), viewer);
        }
        viewer.active = true;
        viewer.team = role.teamId();
        refresh(scheduler);
    }

    synchronized void disconnected(Player player) {
        Viewer viewer = viewers.get(player.getUniqueId());
        if (viewer != null && viewer.player == player) {
            viewers.remove(viewer.id);
            refresh(scheduler);
        }
    }

    synchronized void remove(UUID id) {
        var viewer = viewers.get(id);
        if (viewer == null) return;
        viewer.active = false;
        refresh(scheduler);
    }

    synchronized void clear(PlatformScheduler cleanup) {
        closed = true;
        viewers.values()
                .forEach(
                        v -> {
                            v.active = false;
                            v.pending = false;
                        });
        refresh(cleanup);
    }

    private void refresh(PlatformScheduler executor) {
        snapshot = null;
        for (Viewer viewer : java.util.List.copyOf(viewers.values())) {
            if (viewer.pending) continue;
            viewer.pending = true;
            try {
                if (!executor.runEntity(viewer.player, viewer::render, viewer::retired))
                    viewer.retired();
            } catch (RuntimeException failure) {
                viewer.retired();
                plugin.getLogger()
                        .log(Level.WARNING, "Unable to schedule Bingo team update", failure);
            }
        }
    }

    private Map<Integer, Set<String>> membership() {
        Map<Integer, Set<String>> result = new HashMap<>();
        if (snapshot != null) return snapshot;
        for (var viewer : viewers.values()) {
            if (viewer.active && viewer.team != null)
                result.computeIfAbsent(viewer.team, ignored -> new LinkedHashSet<>())
                        .add(viewer.name);
        }
        snapshot = result;
        return result;
    }

    private final class Viewer {
        private final Player player;
        private final UUID id;
        private final String name;
        private final Map<Integer, Set<String>> shown = new HashMap<>();
        private Integer team;
        private boolean pending;
        private boolean active;

        Viewer(Player player, UUID id, String name) {
            this.player = player;
            this.id = id;
            this.name = name;
        }

        void retired() {
            synchronized (WorkerTeamProjection.this) {
                if (viewers.remove(id, this)) snapshot = null;
            }
        }

        void render() {
            Map<Integer, Set<String>> target;
            synchronized (WorkerTeamProjection.this) {
                pending = false;
                if (viewers.get(id) != this) return;
                if (!player.isOnline() || plugin.getServer().getPlayer(id) != player) {
                    retired();
                    return;
                }
                target = active ? membership() : Map.of();
                if (!active) retired();
            }
            // Only the viewer's entity thread touches shown or sends packets.
            for (int key : Set.copyOf(shown.keySet())) {
                if (!shown.get(key).equals(target.get(key))) {
                    sender.send(player, teamId(key), teams.get(key), TeamMode.REMOVE, Set.of());
                    shown.remove(key);
                }
            }
            target.forEach(
                    (key, names) -> {
                        if (!shown.containsKey(key)) {
                            sender.send(
                                    player,
                                    teamId(key),
                                    teams.get(key),
                                    TeamMode.CREATE,
                                    Set.copyOf(names));
                            shown.put(key, names);
                        }
                    });
        }
    }

    String teamId(int id) {
        if (id < 0) throw new IllegalArgumentException("teamId must be non-negative");
        return prefix + Integer.toString(id, 36);
    }

    private static void send(
            Player player, String id, TeamSnapshot team, TeamMode mode, Set<String> names) {
        ScoreBoardTeamInfo info = null;
        if (mode == TeamMode.CREATE) {
            var color = NativeTeamService.resolveNamedColor(team.colorName(), team.colorCode());
            info =
                    new ScoreBoardTeamInfo(
                            LegacyText.component(team.name(), color),
                            Component.empty(),
                            Component.empty(),
                            NameTagVisibility.ALWAYS,
                            CollisionRule.ALWAYS,
                            color,
                            OptionData.FRIENDLY_FIRE);
        }
        PacketEvents.getAPI()
                .getPlayerManager()
                .sendPacket(player, new WrapperPlayServerTeams(id, mode, info, names));
    }
}
