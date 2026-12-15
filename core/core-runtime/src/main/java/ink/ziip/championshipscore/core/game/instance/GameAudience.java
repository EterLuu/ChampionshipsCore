package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.player.ChampionshipPlayer;

import org.bukkit.*;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Consumer;

/** Resolve the current connections for the admitted roster, plus the arena's external viewers. */
public class GameAudience {
    private final SlotLifecycle<?> area;

    protected GameAudience(SlotLifecycle<?> area) {
        this.area = area;
    }

    Set<UUID> viewers() {
        Set<UUID> ids = new LinkedHashSet<>(area.getParticipantUniqueIds());
        ids.addAll(area.getSpectatorUniqueIds());
        return ids;
    }

    private void present(Collection<UUID> ids, Consumer<ChampionshipPlayer> send) {
        for (UUID id : ids) {
            if (Bukkit.getPlayer(id) == null) continue;
            ChampionshipPlayer player = area.playerManager.getPlayer(id);
            if (player != null) send.accept(player);
        }
    }

    public void preparation(String message) {
        area.announceGamePreparation(message);
    }

    public void preparation(String message, String title, String subtitle) {
        area.announceGamePreparation(message, title, subtitle);
    }

    public void end(String title, String subtitle) {
        area.announceGameEnd(title, subtitle);
    }

    public void preparationCountdown(int seconds) {
        area.showPreparationCountdown(seconds);
    }

    public void introduce() {
        var rules = area.getIntroductionRules();
        if (rules != null && !rules.isEmpty()) area.broadcastRuleSection(rules.getFirst());
    }

    public void message(String message) {
        present(viewers(), viewer -> viewer.sendMessage(message));
    }

    public void participantActionBar(String message) {
        present(
                area.getParticipantUniqueIds().stream()
                        .filter(area::isGameplayParticipant)
                        .toList(),
                player -> player.sendActionBar(message));
    }

    public void actionBar(String message) {
        present(viewers(), viewer -> viewer.sendActionBar(message));
    }

    public void title(String title, String subtitle) {
        present(viewers(), viewer -> viewer.sendTitle(title, subtitle));
    }

    public void title(String title, String subtitle, int ticks) {
        present(viewers(), viewer -> viewer.sendTitle(title, subtitle, ticks));
    }

    public void spectatorMessage(String message) {
        for (Player spectator : area.getOnlineSpectators()) spectator.sendMessage(message);
    }

    public void spectatorActionBar(String message) {
        present(area.getSpectatorUniqueIds(), viewer -> viewer.sendActionBar(message));
    }

    void resetLevels() {
        for (UUID id : viewers()) {
            var player = Bukkit.getPlayer(id);
            if (player != null) player.setLevel(0);
        }
    }

    void countdownNote(Note note) {
        for (UUID id : viewers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.playNote(player.getLocation(), Instrument.BIT, note);
        }
    }

    /** Gameplay sounds are for roster members only. */
    public void participantSound(Sound sound, float volume, float pitch) {
        for (UUID id : area.getParticipantUniqueIds()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }
}
