package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Bukkit;
import org.bukkit.boss.*;
import org.bukkit.entity.Player;

import java.util.*;

/** One server-thread bar per arena. Player equality by UUID must not hide a connection change. */
public class GameTimerBar {
    private final SlotLifecycle<?> area;
    private BossBar bar;
    private int preparationDuration;
    private int lastCueSecond = -1;

    GameTimerBar(SlotLifecycle<?> area) {
        this.area = area;
    }

    void preparation(String title, int remaining) {
        preparationDuration = Math.max(Math.max(1, remaining), preparationDuration);
        show(title, remaining, preparationDuration, BarColor.BLUE);
    }

    public void show(String title, int remaining, int duration) {
        show(title, remaining, duration, defaultColor(remaining, duration));
        if (area.isDisposed()
                || area.getGameStageEnum() != GameStageEnum.PROGRESS
                || remaining == lastCueSecond) return;
        lastCueSecond = remaining;
        if (remaining > 0 && remaining <= 5) area.audience().timerNote(remaining);
    }

    static BarColor defaultColor(int remaining, int duration) {
        return remaining > 0 && remaining <= Math.min(30, Math.max(10, duration / 3))
                ? BarColor.RED
                : BarColor.YELLOW;
    }

    public void show(String title, int remaining, int duration, BarColor color) {
        render(title, duration <= 0 ? 0 : (double) remaining / duration, color);
    }

    public void show(String title, double progress) {
        render(title, progress, BarColor.YELLOW);
    }

    private void render(String title, double progress, BarColor color) {
        if (area.isDisposed()) return;
        String translated = LegacyText.translateColorCodes(title);
        if (bar == null) bar = Bukkit.createBossBar(translated, color, BarStyle.SOLID);
        else {
            if (!bar.getTitle().equals(translated)) bar.setTitle(translated);
            if (bar.getColor() != color) bar.setColor(color);
        }
        bar.setProgress(Math.clamp(progress, 0, 1));
        Set<Player> viewers = Collections.newSetFromMap(new IdentityHashMap<>());
        for (UUID id : area.audience().viewers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) viewers.add(player);
        }
        reconcile(bar, viewers);
    }

    static void reconcile(BossBar bar, Set<Player> viewers) {
        for (Player current : List.copyOf(bar.getPlayers())) {
            if (!viewers.remove(current)) bar.removePlayer(current);
        }
        viewers.forEach(bar::addPlayer);
    }

    public void remove(Player player) {
        if (bar != null && bar.getPlayers().stream().anyMatch(viewer -> viewer == player))
            bar.removePlayer(player);
    }

    public void clear() {
        preparationDuration = 0;
        lastCueSecond = -1;
        BossBar previous = bar;
        bar = null;
        if (previous != null) previous.removeAll();
    }
}
