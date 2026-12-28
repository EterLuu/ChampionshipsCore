package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.player.ChampionshipPlayer;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Consumer;

/** Resolve the current connections for the admitted roster, plus the arena's external viewers. */
public class GameAudience {
    private final SlotLifecycle<?> area;

    private record ScorePill(int tick, String category, double base, Component text) {}

    private ScorePill lastPill;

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

    public void toast(String category, Component pill) {
        for (UUID id : viewers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) CoreMessages.pushToast(player, category, pill);
        }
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

    void score(Player online, double points, double multiplier, boolean teamAward, String reason) {
        UUID uuid = online.getUniqueId();
        String category =
                (teamAward ? "team:" : "personal:")
                        + multiplier
                        + ":"
                        + Objects.toString(reason, "");
        CoreMessages.pushScoreToast(
                online,
                category,
                points,
                base -> {
                    // A mass award often produces the same accumulated toast for every recipient.
                    int tick = Bukkit.getCurrentTick();
                    if (lastPill == null
                            || lastPill.tick() != tick
                            || lastPill.base() != base
                            || !lastPill.category().equals(category)) {
                        lastPill =
                                new ScorePill(
                                        tick,
                                        category,
                                        base,
                                        SlotLifecycle.scorePill(
                                                base, multiplier, teamAward, reason));
                    }
                    return lastPill.text();
                });
        var notes = CoreMessages.scoreCues(uuid, points, teamAward);
        if (!notes.isEmpty()) notes.getFirst().play(online);
        if (notes.size() > 1)
            area.roundTasks()
                    .later(
                            area.getGameStageEnum(),
                            3,
                            () -> {
                                if (Bukkit.getPlayer(uuid) == online) notes.getLast().play(online);
                            });
    }

    /** One steady tick, shared by every closing-seconds clock. */
    public void timerNote() {
        var cue = SoundCueProfile.timer();
        arenaSound(cue.sound(), cue.volume(), cue.pitch());
    }

    /** Racing-style start cue: a beep per second, then the high one on zero. */
    public void countdownNote(int seconds) {
        if (Bukkit.getOnlinePlayers().isEmpty()) return;
        var cue = SoundCueProfile.countdown(seconds);
        arenaSound(cue.sound(), cue.volume(), cue.pitch());
    }

    public void arenaSound(Sound sound, float participantVolume, float pitch) {
        arenaSound(sound, participantVolume, pitch, 0f);
    }

    public void arenaSound(Sound sound, float participantVolume, float pitch, float minimumVolume) {
        float spectatorVolume =
                Math.max(minimumVolume, participantVolume * SoundCueProfile.SPECTATOR_SCALE);
        Set<UUID> spectators = new HashSet<>();
        for (Player player : area.getOnlineSpectators()) {
            spectators.add(player.getUniqueId());
            player.playSound(player.getLocation(), sound, spectatorVolume, pitch);
        }
        for (UUID id : area.getParticipantUniqueIds()) {
            if (spectators.contains(id)) continue;
            Player player = Bukkit.getPlayer(id);
            if (player != null)
                player.playSound(
                        player.getLocation(),
                        sound,
                        area.plugin.getGameManager().presence().isSpectating(id)
                                ? spectatorVolume
                                : participantVolume,
                        pitch);
        }
    }

    /**
     * Gameplay sounds are for roster members still in play. Anyone eliminated or waiting to respawn
     * watches like an outside viewer and only hears {@link #arenaSound}.
     */
    public void participantSound(Sound sound, float volume, float pitch) {
        for (UUID id : area.getParticipantUniqueIds()) {
            if (area.plugin.getGameManager().presence().isSpectating(id)) continue;
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }
}
