package ink.ziip.championshipscore.api.game.hotycodydusky.runtime;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.hotycodydusky.mechanics.CodyWave;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.configuration.config.message.HotyCodyDuskyMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.boss.BarColor;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

import java.util.*;

final class CodyWaveDisplay {
    private final HotyCodyDuskyTeamArea area;
    private final CorePlugin plugin;
    private final ink.ziip.championshipscore.api.game.instance.GameTimerBar timerBar;

    CodyWaveDisplay(
            HotyCodyDuskyTeamArea area,
            CorePlugin plugin,
            ink.ziip.championshipscore.api.game.instance.GameTimerBar timerBar) {
        this.area = area;
        this.plugin = plugin;
        this.timerBar = timerBar;
    }

    private static final int HUNTER_PULSE_DURATION_TICKS = 35;

    private static final int SMALL_ARENA_PULSE_THRESHOLD = 4;

    void showBoundary(Player viewer, Location at, int layer) {
        int sent = 0;
        for (var face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
            for (int along : List.of(0, -2, 2)) {
                int dx = 3 * face.getModX() + along * face.getModZ();
                int dz = 3 * face.getModZ() + along * face.getModX();
                if (at.getWorld()
                                .getBlockAt(at.getBlockX() + dx, layer, at.getBlockZ() + dz)
                                .getType()
                        == Material.GREEN_TERRACOTTA) continue;
                viewer.spawnParticle(
                        Particle.DUST,
                        at.clone().add(dx, 1.5, dz),
                        4,
                        0.3,
                        1.4,
                        0.3,
                        0,
                        BasinParticles.SPRAY);
                if (++sent == 4) return;
                break;
            }
        }
    }

    void tickHunterSense(Map<Integer, List<UUID>> groups) {
        if (area.items == null) return;
        int sec = area.runTicks / 20;
        boolean frenzyPulse = area.wave.isFrenzy() && sec % 4 == 0;
        boolean smallArenaPulse = sec % 6 == 0;
        if (!frenzyPulse && !smallArenaPulse) return;
        for (var group : groups.values()) {
            if (group.size() < 2) continue;
            if (!frenzyPulse && group.size() > SMALL_ARENA_PULSE_THRESHOLD) continue;
            List<Player> arenaHolders = new ArrayList<>();
            List<Player> arenaRunners = new ArrayList<>();
            for (UUID id : group) {
                Player p = Bukkit.getPlayer(id);
                if (p == null || area.deathPlayer.contains(id) || !area.isGameplayParticipant(p))
                    continue;
                if (area.holdsFish(p)) arenaHolders.add(p);
                else if (!p.hasPotionEffect(PotionEffectType.INVISIBILITY)) arenaRunners.add(p);
            }
            if (arenaHolders.isEmpty() || arenaRunners.isEmpty()) continue;
            for (Player holder : arenaHolders) {
                for (Player runner : arenaRunners) {
                    area.items.tools.revealForViewer(holder, runner, HUNTER_PULSE_DURATION_TICKS);
                }
            }
        }
    }

    String getSidebarPhaseKey() {
        GameStageEnum stage = area.getGameStageEnum();
        if (stage == GameStageEnum.END || stage == GameStageEnum.STOPPING) return "ended";
        if (stage != GameStageEnum.PROGRESS) return "waiting";
        if (area.wave.scattering()) return "scatter";
        if (area.wave.intermission()) return "intermission";
        if (area.wave.isImmune()) return "immunity";
        if (area.wave.frozenRemaining() > 0) return "frozen";
        if (area.wave.isFrenzy()) return "frenzy";
        return "chase";
    }

    String getSidebarStateKey(UUID viewer, boolean spectator) {
        if (spectator) return "spectator";
        GameStageEnum stage = area.getGameStageEnum();
        if (stage == GameStageEnum.END || stage == GameStageEnum.STOPPING) return "ended";
        if (stage != GameStageEnum.PROGRESS) return "waiting";
        if (area.deathPlayer.contains(viewer)) return "eliminated";
        if (area.wave.scattering()) return "scatter";
        if (area.wave.intermission()) return "intermission";
        if (area.wave.holds(viewer)) return area.wave.isFrenzy() ? "holder-frenzy" : "holder";
        return area.hasActiveProtection(viewer) ? "runner-protected" : "runner";
    }

    String getSidebarSkillDisplay(UUID viewer, boolean spectator) {
        if (spectator
                || area.getGameStageEnum() != GameStageEnum.PROGRESS
                || area.deathPlayer.contains(viewer)
                || area.terrain == null) {
            return "&#bababa-";
        }
        PurpleArenaRun.Ability ability = area.terrain.selected(viewer);
        return MessageConfig.codeText(
                area.terrain.isSkillReady(viewer)
                        ? "hoty-items.skill-ready"
                        : "hoty-items.skill-cooldown",
                ability.title());
    }

    void displayClock() {
        String template;
        BarColor color;
        int duration;
        if (area.wave.scattering()) {
            template =
                    HotyCodyDuskyMessages.SCATTER != null
                            ? HotyCodyDuskyMessages.SCATTER
                            : HotyCodyDuskyMessages.INTERMISSION;
            color = BarColor.GREEN;
            duration = CodyWave.SCATTER;
        } else if (area.wave.intermission()) {
            template = HotyCodyDuskyMessages.INTERMISSION;
            color = BarColor.BLUE;
            duration = CodyWave.INTERMISSION;
        } else if (area.wave.isImmune()) {
            template =
                    HotyCodyDuskyMessages.IMMUNITY != null
                            ? HotyCodyDuskyMessages.IMMUNITY
                            : HotyCodyDuskyMessages.HOTY_CODY_DUSKY_ACTION_BAR_COUNT_DOWN;
            color = BarColor.PURPLE;
            duration = CodyWave.duration(area.wave.number());
        } else {
            template = HotyCodyDuskyMessages.HOTY_CODY_DUSKY_ACTION_BAR_COUNT_DOWN;
            duration = CodyWave.duration(area.wave.number());
            if (area.wave.frozenRemaining() > 0) color = BarColor.BLUE;
            else if (area.wave.isFrenzy()) color = BarColor.RED;
            else color = BarColor.YELLOW;
        }
        String title =
                template.replace("%wave%", String.valueOf(area.wave.number()))
                        .replace("%time%", CoreMessages.bossBarTime(area.wave.remaining()))
                        .replace(
                                "%immunity%",
                                CoreMessages.bossBarTime(area.wave.immunityRemaining()));
        if (area.wave.active() && area.wave.frozenRemaining() > 0) {
            title +=
                    MessageConfig.codeText(
                            "hoty-items.bossbar-frozen",
                            CoreMessages.bossBarTime(area.wave.frozenRemaining()));
        } else if (area.wave.isFrenzy()) {
            title += MessageConfig.codeText("hoty-items.bossbar-frenzy");
        }
        if (title.contains("%holder%")) {
            title =
                    title.replace(
                            "%holder%",
                            area.wave.holders().stream()
                                    .map(
                                            identity ->
                                                    CoreMessages.formatPlayerName(plugin, identity))
                                    .collect(java.util.stream.Collectors.joining("、")));
        }
        timerBar.show(title, area.wave.remaining(), duration, color);
        if (area.wave.scattering() && area.wave.remaining() <= 3 && area.wave.remaining() > 0) {
            float pitch =
                    switch (area.wave.remaining()) {
                        case 3 -> 1.2f;
                        case 2 -> 1.4f;
                        default -> 1.6f;
                    };
            for (UUID id : area.getGamePlayers()) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) player.playSound(player, Sound.UI_BUTTON_CLICK, 0.8f, pitch);
            }
        } else if (area.wave.active()
                && area.wave.frozenRemaining() == 0
                && area.wave.remaining() <= 3) {
            float pitch =
                    switch (area.wave.remaining()) {
                        case 3 -> 2.0f;
                        case 2 -> 1.75f;
                        default -> 1.5f;
                    };
            for (UUID id : area.getGamePlayers()) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) player.playSound(player, Sound.UI_BUTTON_CLICK, 1, pitch);
            }
        }
    }

    void showSkill(Player player, PurpleArenaRun.Ability skill) {
        if (area.appearance != null) area.appearance.hotbar.show(player, skill);
    }

    void contributeSidebar(SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        boolean spectator = sidebar.spectator();
        String phaseKey = getSidebarPhaseKey();
        sidebar.put(
                "hoty.phase",
                sidebar.value("hoty.phase." + phaseKey, "-")
                        .replace("{wave}", Integer.toString(area.getWaveNumber())));
        String stateKey = getSidebarStateKey(viewer, spectator);
        sidebar.put("hoty.state", sidebar.value("hoty.state." + stateKey, "-"));
        sidebar.put("hoty.skill", getSidebarSkillDisplay(viewer, spectator));
        sidebar.put("hoty.holder-count", Integer.toString(area.getCodyHolders(viewer).size()));
        sidebar.put("hoty.alive-players", Integer.toString(area.getSurvivedPlayerNums()));
        sidebar.put("hoty.alive-teams", Integer.toString(area.getSurvivedTeamNums()));
        if (!sidebar.hasSlot("{hoty.holders}")) return;
        sidebar.holders(
                area.getCodyHolders(viewer),
                id -> {
                    var team = plugin.getTeamManager().getTeamByPlayer(id);
                    return "  "
                            + (team == null ? "&#ededed" : team.getColorCode())
                            + plugin.getPlayerManager().getPlayerName(id);
                });
    }
}
