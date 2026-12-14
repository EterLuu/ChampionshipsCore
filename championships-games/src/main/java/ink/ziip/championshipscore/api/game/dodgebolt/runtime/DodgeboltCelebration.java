package ink.ziip.championshipscore.api.game.dodgebolt.runtime;

import ink.ziip.championshipscore.api.game.instance.RoundTasks;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.DodgeboltMessages;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.*;
import org.bukkit.entity.Firework;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Result effects share the END phase and release any still-live fireworks on reset. */
final class DodgeboltCelebration implements AutoCloseable {
    private final List<Firework> fireworks = new ArrayList<>();
    private RoundTasks.Handle championFireworksTask;

    void show(
            DodgeboltArea area,
            RoundTasks tasks,
            ChampionshipTeam champion,
            int rightWins,
            int leftWins) {
        String score = rightWins + " - " + leftWins;
        CoreMessages.sendMessageToAllPlayers(
                DodgeboltMessages.DODGEBOLT_CHAMPION
                        .replace("%team%", champion.getColoredName())
                        .replace("%score%", score));
        CoreMessages.sendTitleToAllPlayers(
                DodgeboltMessages.DODGEBOLT_CHAMPION_TITLE,
                DodgeboltMessages.DODGEBOLT_CHAMPION_SUBTITLE
                        .replace("%team%", champion.getColoredName())
                        .replace("%score%", score),
                100);
        launchChampionFireworks(champion, area, tasks);
    }

    private void launchChampionFireworks(
            ChampionshipTeam team, DodgeboltArea area, RoundTasks tasks) {
        if (championFireworksTask != null) championFireworksTask.cancel();
        championFireworksTask = null;
        Location origin = area.getSpectatorSpawnLocation();
        Vector areaMin = area.getGameConfig().getSpectatorAreaPos1();
        Vector areaMax = area.getGameConfig().getSpectatorAreaPos2();
        if (origin == null || origin.getWorld() == null || areaMin == null || areaMax == null)
            return;
        Color color;
        try {
            color = TeamColors.fromHex(team.getColorCode());
        } catch (Exception ignored) {
            color = Color.YELLOW;
        }
        Color finalColor = color;
        Vector min = Vector.getMinimum(areaMin, areaMax);
        Vector max = Vector.getMaximum(areaMin, areaMax);
        final int[] elapsed = {0};
        championFireworksTask =
                tasks.repeat(
                        GameStageEnum.END,
                        0L,
                        10L,
                        () -> {
                            if (elapsed[0] > 200 || origin.getWorld() == null) {
                                if (championFireworksTask != null) championFireworksTask.cancel();
                                championFireworksTask = null;
                                return;
                            }
                            ThreadLocalRandom random = ThreadLocalRandom.current();
                            Location location =
                                    new Location(
                                            origin.getWorld(),
                                            randomCoordinate(random, min.getX(), max.getX() + 1),
                                            randomCoordinate(
                                                    random, min.getY() + 1, max.getY() + 1),
                                            randomCoordinate(random, min.getZ(), max.getZ() + 1));
                            Firework firework = origin.getWorld().spawn(location, Firework.class);
                            fireworks.add(firework);
                            FireworkMeta meta = firework.getFireworkMeta();
                            meta.addEffect(
                                    FireworkEffect.builder()
                                            .withColor(finalColor)
                                            .withFade(Color.WHITE)
                                            .with(FireworkEffect.Type.BALL_LARGE)
                                            .trail(true)
                                            .flicker(true)
                                            .build());
                            meta.setPower(1);
                            firework.setFireworkMeta(meta);
                            elapsed[0] += 10;
                        });
    }

    private static double randomCoordinate(
            @NotNull ThreadLocalRandom random, double min, double max) {
        return min + random.nextDouble() * Math.max(0.01D, max - min);
    }

    @Override
    public void close() {
        if (championFireworksTask != null) championFireworksTask.cancel();
        championFireworksTask = null;
        for (var firework : fireworks) if (firework.isValid()) firework.remove();
        fireworks.clear();
    }
}
