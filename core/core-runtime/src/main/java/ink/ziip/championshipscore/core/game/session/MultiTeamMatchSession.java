package ink.ziip.championshipscore.core.game.session;

import ink.ziip.championshipscore.core.event.SingleGameEndEvent;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.flow.*;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.*;

public class MultiTeamMatchSession<C extends BaseGameConfig> extends MatchSession<C> {
    public MultiTeamMatchSession(SessionContext<C> request) {
        this(request, new SingleBoutFlow());
    }

    protected MultiTeamMatchSession(SessionContext<C> request, BoutFlow flow) {
        super(request, flow);
    }

    @Override
    protected SingleGameEndEvent result() {
        return new SingleGameEndEvent(this);
    }

    /** Revoke the entire group before invoking any player callbacks. */
    public final void removeRuntimePlayers(Set<UUID> leaving) {
        if (!current()) return;
        var removed = participants().stream().filter(leaving::contains).toList();
        revoke(leaving);
        for (var id : removed) {
            if (!current()) return;
            var player = Bukkit.getPlayer(id);
            try {
                onRuntimePlayerRemoved(id, player);
            } catch (RuntimeException failure) {
                plugin.getLogger()
                        .log(java.util.logging.Level.SEVERE, "Participant cleanup failed", failure);
            }
            if (player != null && current() && Bukkit.getPlayer(id) == player) {
                timerBar.remove(player);
                recovery.returnToLobby(player);
            }
        }
        if (current() && !removed.isEmpty() && !participants().isEmpty()) checkCompletion();
    }

    protected void onRuntimePlayerRemoved(UUID id, Player player) {}

    protected void checkCompletion() {}
}
