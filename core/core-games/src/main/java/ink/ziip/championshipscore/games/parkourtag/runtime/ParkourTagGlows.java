package ink.ziip.championshipscore.games.parkourtag.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.instance.RoundTasks;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
// import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

// import java.util.concurrent.ConcurrentHashMap;

final class ParkourTagGlows {
    private final ParkourTagArea area;
    private final RuntimePlugin plugin;

    ParkourTagGlows(ParkourTagArea area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    void syncAllParkourTagGlows() {
        ParkourTagMatch current = area.match;
        if (current == null || !area.parkourTagGlowsActive) return;

        Set<Player> allViewers = allGlowViewers(current);
        Set<Player> rightViewers = rightAreaGlowViewers(current);
        Set<Player> leftViewers = leftAreaGlowViewers(current);

        for (Player target : current.getRightAreaEscapees()) {
            syncGlowTarget(target, allViewers, rightViewers);
        }
        for (Player target : current.getLeftAreaEscapees()) {
            syncGlowTarget(target, allViewers, leftViewers);
        }

        Player rightChaser = current.getRightAreaChaserPlayer();
        if (rightChaser != null) {
            syncGlowTarget(
                    rightChaser,
                    allViewers,
                    area.temporaryChaserGlowTasks.containsKey(rightChaser.getUniqueId())
                            ? rightViewers
                            : Set.of());
        }
        Player leftChaser = current.getLeftAreaChaserPlayer();
        if (leftChaser != null) {
            syncGlowTarget(
                    leftChaser,
                    allViewers,
                    area.temporaryChaserGlowTasks.containsKey(leftChaser.getUniqueId())
                            ? leftViewers
                            : Set.of());
        }
    }

    void syncGlowForViewer(@NotNull Player viewer) {
        ParkourTagMatch current = area.match;
        if (current == null || !area.parkourTagGlowsActive) return;

        boolean spectator = area.isSpectator(viewer);
        boolean rightViewer = spectator || isRightAreaPlayer(current, viewer);
        boolean leftViewer = spectator || isLeftAreaPlayer(current, viewer);

        for (Player target : current.getRightAreaEscapees()) {
            setViewerGlow(target, viewer, rightViewer);
        }
        for (Player target : current.getLeftAreaEscapees()) {
            setViewerGlow(target, viewer, leftViewer);
        }
        Player rightChaser = current.getRightAreaChaserPlayer();
        if (rightChaser != null) {
            setViewerGlow(
                    rightChaser,
                    viewer,
                    rightViewer
                            && area.temporaryChaserGlowTasks.containsKey(
                                    rightChaser.getUniqueId()));
        }
        Player leftChaser = current.getLeftAreaChaserPlayer();
        if (leftChaser != null) {
            setViewerGlow(
                    leftChaser,
                    viewer,
                    leftViewer
                            && area.temporaryChaserGlowTasks.containsKey(leftChaser.getUniqueId()));
        }
    }

    private void syncGlowTarget(
            @NotNull Player target,
            @NotNull Set<Player> allViewers,
            @NotNull Set<Player> allowedViewers) {
        for (Player viewer : allViewers) {
            setViewerGlow(target, viewer, allowedViewers.contains(viewer));
        }
    }

    private void setViewerGlow(@NotNull Player target, @NotNull Player viewer, boolean glowing) {
        if (glowing) plugin.getGlowingEntities().setGlowing(target, viewer);
        else plugin.getGlowingEntities().unsetGlowing(target, viewer);
    }

    private Set<Player> rightAreaGlowViewers(@NotNull ParkourTagMatch current) {
        Set<Player> viewers = new LinkedHashSet<>(area.getOnlineSpectators());
        Player chaser = current.getRightAreaChaserPlayer();
        if (chaser != null) viewers.add(chaser);
        viewers.addAll(current.getRightAreaEscapees());
        return viewers;
    }

    private Set<Player> leftAreaGlowViewers(@NotNull ParkourTagMatch current) {
        Set<Player> viewers = new LinkedHashSet<>(area.getOnlineSpectators());
        Player chaser = current.getLeftAreaChaserPlayer();
        if (chaser != null) viewers.add(chaser);
        viewers.addAll(current.getLeftAreaEscapees());
        return viewers;
    }

    Set<Player> allGlowViewers(@NotNull ParkourTagMatch current) {
        Set<Player> viewers = rightAreaGlowViewers(current);
        viewers.addAll(leftAreaGlowViewers(current));
        return viewers;
    }

    private boolean isRightAreaPlayer(@NotNull ParkourTagMatch current, @NotNull Player player) {
        return player.getUniqueId().equals(current.getRightAreaChaser())
                || current.getRightAreaEscapees().contains(player);
    }

    private boolean isLeftAreaPlayer(@NotNull ParkourTagMatch current, @NotNull Player player) {
        return player.getUniqueId().equals(current.getLeftAreaChaser())
                || current.getLeftAreaEscapees().contains(player);
    }

    void revealChaser(@NotNull Player chaser) {
        UUID uuid = chaser.getUniqueId();
        RoundTasks.Handle previous = area.temporaryChaserGlowTasks.remove(uuid);
        if (previous != null) previous.cancel();

        RoundTasks.Handle task =
                area.phaseTasks()
                        .later(
                                GameStageEnum.PROGRESS,
                                60L,
                                () -> {
                                    area.temporaryChaserGlowTasks.remove(uuid);
                                    syncAllParkourTagGlows();
                                });
        area.temporaryChaserGlowTasks.put(uuid, task);
        syncAllParkourTagGlows();
    }

    void clearParkourTagGlows() {
        area.parkourTagGlowsActive = false;
        for (RoundTasks.Handle task : area.temporaryChaserGlowTasks.values()) task.cancel();
        area.temporaryChaserGlowTasks.clear();

        ParkourTagMatch current = area.match;
        if (current == null) return;
        Set<Player> viewers = allGlowViewers(current);
        Set<Player> targets = new LinkedHashSet<>();
        targets.addAll(current.getRightAreaEscapees());
        targets.addAll(current.getLeftAreaEscapees());
        Player rightChaser = current.getRightAreaChaserPlayer();
        Player leftChaser = current.getLeftAreaChaserPlayer();
        if (rightChaser != null) targets.add(rightChaser);
        if (leftChaser != null) targets.add(leftChaser);
        for (Player target : targets) {
            clearGlowTarget(target, viewers);
        }
    }

    void clearGlowTarget(@NotNull Player target, @NotNull Collection<Player> viewers) {
        for (Player viewer : viewers) {
            plugin.getGlowingEntities().unsetGlowing(target, viewer);
        }
    }
}
