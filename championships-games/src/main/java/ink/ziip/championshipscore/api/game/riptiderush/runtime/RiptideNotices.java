package ink.ziip.championshipscore.api.game.riptiderush.runtime;

import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideMathRun;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideQuestionDisplay;
import ink.ziip.championshipscore.configuration.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class RiptideNotices {
    private int shieldExpiryNoticeUntil;
    private final Map<UUID, Integer> shieldNoticeUntil = new ConcurrentHashMap<>();
    private final Map<UUID, RiptideMathRun.Gate> mathTitles = new ConcurrentHashMap<>();
    private int presentationTicks;

    void reset() {
        clearMathTitle();
        shieldNoticeUntil.clear();
        presentationTicks = 0;
        shieldExpiryNoticeUntil = 0;
    }

    void advance() {
        presentationTicks++;
        if (!shieldNoticeUntil.isEmpty())
            shieldNoticeUntil.values().removeIf(until -> until <= presentationTicks);
    }

    int ticks() {
        return presentationTicks;
    }

    boolean hasQuestion() {
        return !mathTitles.isEmpty();
    }

    boolean teamShieldNotice() {
        return presentationTicks < shieldExpiryNoticeUntil;
    }

    boolean personalShieldNotice(UUID id) {
        return shieldNoticeUntil.getOrDefault(id, 0) > presentationTicks;
    }

    void expireTeamShields() {
        shieldExpiryNoticeUntil = presentationTicks + 40;
    }

    void showShields(java.util.function.Consumer<String> broadcast) {
        if (teamShieldNotice()) {
            broadcast.accept(RiptideRushMessages.RIPTIDE_RUSH_SPEED_SHIELD_BREAK);
            return;
        }
        for (var id : shieldNoticeUntil.keySet()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null)
                CoreMessages.sendActionBar(player, RiptideRushMessages.RIPTIDE_RUSH_SHIELD_BROKEN);
        }
    }

    void retainTitles(java.util.function.Predicate<UUID> keep) {
        for (var id : List.copyOf(mathTitles.keySet())) if (!keep.test(id)) clearMathTitle(id);
    }

    void updateMathTitle(Player player, RiptideMathRun.Gate preview) {
        UUID uuid = player.getUniqueId();
        if (preview == null) {
            clearMathTitle(uuid);
            return;
        }
        if (preview.equals(mathTitles.get(uuid)) && presentationTicks % 10 != 0) return;
        mathTitles.put(uuid, preview);
        var display = RiptideQuestionDisplay.of(preview.question(), preview.level());
        player.sendTitle(display.title(), display.subtitle(), 0, 11, 0);
    }

    void clearMathTitle() {
        for (UUID uuid : List.copyOf(mathTitles.keySet())) clearMathTitle(uuid);
    }

    void clearMathTitle(UUID uuid) {
        if (mathTitles.remove(uuid) == null) return;
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) player.resetTitle();
    }

    void announceShieldBroken(Player player) {
        shieldNoticeUntil.put(player.getUniqueId(), presentationTicks + 40);
        player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_BREAK, 1F, 1F);
        CoreMessages.sendActionBar(player, RiptideRushMessages.RIPTIDE_RUSH_SHIELD_BROKEN);
    }
}
