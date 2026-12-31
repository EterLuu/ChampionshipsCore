package ink.ziip.championshipscore.platform.bukkit.player;

import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.*;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.util.*;
import java.util.function.Consumer;

/**
 * One connection's client-side membership overlay. All access is ordered on its channel. Server
 * team definitions, colors and non-projected members always pass through untouched.
 */
final class SpectatorTeams {
    private final Map<String, String> originals = new HashMap<>();
    private final Set<String> teams = new HashSet<>();
    private Set<String> projected = Set.of();
    private String virtual;

    /** Return false for an empty membership delta. Never forward a removal for the wrong team. */
    boolean observe(WrapperPlayServerTeams packet, Consumer<WrapperPlayServerTeams> send) {
        String team = packet.getTeamName();
        var mode = packet.getTeamMode();
        if (mode == TeamMode.UPDATE) return true;
        if (mode == TeamMode.CREATE || mode == TeamMode.REMOVE) {
            originals.values().removeIf(team::equals);
            if (mode == TeamMode.REMOVE) {
                teams.remove(team);
                return true;
            }
            teams.add(team);
            if (team.equals(virtual)) {
                send.accept(delta(TeamMode.REMOVE, virtual, List.of()));
                create(projected, send);
            }
        }
        var names = packet.getPlayers();
        for (String name : names) {
            if (mode == TeamMode.REMOVE_ENTITIES) originals.remove(name, team);
            else originals.put(name, team);
        }
        if (projected.isEmpty() || Collections.disjoint(projected, names)) return true;
        var remaining = names.stream().filter(name -> !projected.contains(name)).toList();
        packet.setPlayers(remaining);
        return mode == TeamMode.CREATE || !remaining.isEmpty();
    }

    void show(Set<String> names, Consumer<WrapperPlayServerTeams> send) {
        if (projected.equals(names)) return;
        var remove = new HashSet<>(projected);
        remove.removeAll(names);
        if (names.isEmpty()) {
            send.accept(delta(TeamMode.REMOVE, virtual, List.of()));
            virtual = null;
        } else if (projected.isEmpty()) {
            create(names, send);
        } else {
            if (!remove.isEmpty()) send.accept(delta(TeamMode.REMOVE_ENTITIES, virtual, remove));
            var add = new HashSet<>(names);
            add.removeAll(projected);
            if (!add.isEmpty()) send.accept(delta(TeamMode.ADD_ENTITIES, virtual, add));
        }
        projected = Set.copyOf(names);
        var restore = new HashMap<String, List<String>>();
        for (var name : remove) {
            var team = originals.get(name);
            if (team != null) restore.computeIfAbsent(team, ignored -> new ArrayList<>()).add(name);
        }
        restore.forEach(
                (team, members) -> send.accept(delta(TeamMode.ADD_ENTITIES, team, members)));
    }

    private void create(Set<String> names, Consumer<WrapperPlayServerTeams> send) {
        int i = 0;
        do virtual = "cc_view_" + i++;
        while (teams.contains(virtual));
        var info =
                new ScoreBoardTeamInfo(
                        Component.empty(),
                        Component.empty(),
                        Component.empty(),
                        NameTagVisibility.NEVER,
                        CollisionRule.NEVER,
                        NamedTextColor.GRAY,
                        OptionData.FRIENDLY_CAN_SEE_INVISIBLE);
        send.accept(new WrapperPlayServerTeams(virtual, TeamMode.CREATE, info, names));
    }

    private static WrapperPlayServerTeams delta(
            TeamMode mode, String team, Collection<String> names) {
        return new WrapperPlayServerTeams(team, mode, (ScoreBoardTeamInfo) null, names);
    }
}
