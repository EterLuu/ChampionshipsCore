package ink.ziip.championshipscore.games.buildmart.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.BuildMartMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprint;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartOrderPool;
import ink.ziip.championshipscore.games.buildmart.reference.ReferenceBuilder;
import ink.ziip.championshipscore.games.buildmart.state.BuildSlot;
import ink.ziip.championshipscore.games.buildmart.state.TeamBuildState;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class BuildMartSubmission {
    private final BuildMartSession area;
    private final ink.ziip.championshipscore.core.player.PlayerManager playerManager;
    private final RuntimePlugin plugin;

    BuildMartSubmission(
            BuildMartSession area,
            ink.ziip.championshipscore.core.player.PlayerManager playerManager,
            RuntimePlugin plugin) {
        this.area = area;
        this.playerManager = playerManager;
        this.plugin = plugin;
    }

    /** Builds the round's shared, pre-shuffled normal blueprint sequence. */
    void prepareNormalBlueprintSequence() {
        BuildMartOrderPool pool =
                plugin.getGameManager().manager(GameModule.BUILD_MART).getOrderPool();
        if (pool == null) {
            area.normalBlueprintSequence = List.of();
        } else {
            Set<String> excluded =
                    area.currentGolden == null ? Set.of() : Set.of(area.currentGolden.getId());
            area.normalBlueprintSequence =
                    List.copyOf(pool.drawNormal(pool.getNormal().size(), excluded));
        }
        area.normalSequenceCursors.clear();
        for (ChampionshipTeam team : area.teamStates.keySet()) {
            area.normalSequenceCursors.put(team, 0);
        }
    }

    /**
     * Assigns the same pre-shuffled sequence to each team's three plots and pastes its reference
     * build. Called once at round start so every team sees the same initial orders.
     */
    void assignInitialNormalBlueprints() {
        for (TeamBuildState state : area.teamStates.values()) {
            ChampionshipTeam team = state.getTeam();
            for (BuildSlot slot : state.getNormalSlots()) {
                if (slot.getReferenceAnchor() == null) continue;
                BuildMartBlueprint blueprint = nextNormalBlueprint(state, slot);
                if (blueprint == null) continue;
                slot.setBlueprint(blueprint);
                ReferenceBuilder.paste(blueprint, slot.getReferenceAnchor());
                area.refreshMaterialDisplay(team, slot);
                team.sendMessageToAll(
                        BuildMartMessages.BUILD_MART_BLUEPRINT_AUTO_REFRESHED
                                .replace("%blueprint%", blueprint.getDisplayName())
                                .replace("%stars%", String.valueOf(blueprint.getStars())));
            }
        }
    }

    /**
     * Schedules the next shared-sequence normal blueprint onto {@code slot} {@link
     * #AUTO_REFRESH_SECONDS} after a completion, pasting its reference. Bails silently if the round
     * ended, the slot was reassigned, or the slot has since been filled.
     */
    private void scheduleAutoRefresh(ChampionshipTeam team, BuildSlot slot) {
        area.scheduleRefresh(
                BuildMartSession.AUTO_REFRESH_SECONDS * 20L,
                () -> {
                    TeamBuildState state = area.teamStates.get(team);
                    if (state == null || !state.getNormalSlots().contains(slot)) return;
                    if (!slot.isEmpty()) return;
                    BuildMartBlueprint next = nextNormalBlueprint(state, slot);
                    if (next == null) return;
                    slot.setBlueprint(next);
                    if (slot.getReferenceAnchor() != null)
                        ReferenceBuilder.paste(next, slot.getReferenceAnchor());
                    area.refreshMaterialDisplay(team, slot);
                    team.sendMessageToAll(
                            BuildMartMessages.BUILD_MART_BLUEPRINT_AUTO_REFRESHED
                                    .replace("%blueprint%", next.getDisplayName())
                                    .replace("%stars%", String.valueOf(next.getStars())));
                });
    }

    /**
     * Takes the next blueprint for a team's slot from the shared sequence. Each team advances
     * through the same sequence independently, so completion speed can differ without changing the
     * order of its assignments.
     */
    private BuildMartBlueprint nextNormalBlueprint(TeamBuildState state, BuildSlot target) {
        if (area.normalBlueprintSequence.isEmpty()) return null;
        int cursor = area.normalSequenceCursors.getOrDefault(state.getTeam(), 0);

        Set<String> excluded = new HashSet<>();
        if (area.currentGolden != null) excluded.add(area.currentGolden.getId());
        for (BuildSlot slot : state.getNormalSlots()) {
            if (slot == target) continue;
            BuildMartBlueprint blueprint = slot.getBlueprint();
            if (blueprint != null) excluded.add(blueprint.getId());
        }

        int size = area.normalBlueprintSequence.size();
        cursor = Math.floorMod(cursor, size);
        for (int offset = 0; offset < size; offset++) {
            int index = (cursor + offset) % size;
            BuildMartBlueprint candidate = area.normalBlueprintSequence.get(index);
            if (excluded.contains(candidate.getId())) continue;
            area.normalSequenceCursors.put(state.getTeam(), (index + 1) % size);
            return candidate;
        }
        return null;
    }

    /**
     * IDs currently assigned to normal plots, so a new golden order does not duplicate an active
     * normal order.
     */
    private Collection<String> activeNormalBlueprintIds() {
        Set<String> excluded = new HashSet<>();
        for (TeamBuildState state : area.teamStates.values()) {
            for (BuildSlot slot : state.getNormalSlots()) {
                BuildMartBlueprint blueprint = slot.getBlueprint();
                if (blueprint != null) excluded.add(blueprint.getId());
            }
        }
        return excluded;
    }

    void submitSlot(Player player, String slotId) {
        if (area.stage() != GameStageEnum.PROGRESS || player == null || slotId == null) return;
        if (!area.isGameplayParticipant(player)) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        TeamBuildState state = area.teamStates.get(team);
        if (state == null) return;

        // Last 10 seconds: no submissions accepted.
        if (area.slot().getTimer() <= 10) {
            playerManager
                    .getPlayer(player.getUniqueId())
                    .sendMessage(BuildMartMessages.BUILD_MART_SUBMIT_LOCKED);
            return;
        }

        boolean golden = slotId.equals("G");
        BuildSlot slot;
        if (golden) {
            slot = state.getGoldenSlot();
        } else if (slotId.startsWith("N")) {
            int index;
            try {
                index = Integer.parseInt(slotId.substring(1));
            } catch (NumberFormatException e) {
                return;
            }
            List<BuildSlot> normals = state.getNormalSlots();
            if (index < 0 || index >= normals.size()) return;
            slot = normals.get(index);
        } else {
            return;
        }

        BuildMartBlueprint blueprint = slot.getBlueprint();
        if (blueprint == null || slot.getBuildAnchor() == null) {
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("games.BuildMart.slot-refreshing"));
            return;
        }

        Location buildOrigin = ReferenceBuilder.buildOrigin(slot.getBuildAnchor());
        BuildMartBlueprint.Comparison comparison = blueprint.compare(buildOrigin);
        int matched = comparison.matched();
        if (matched >= blueprint.blockCount()) {
            new NearbyParticles(slot.getBuildAnchor())
                    .emit(Particle.HAPPY_VILLAGER, 1, 10, .55, .35, .55, .02);
            if (golden) {
                completeGoldenBuild(team, state, slot, blueprint);
            } else {
                completeNormalBuild(team, state, slot, blueprint);
            }
        } else if (golden) {
            // Golden incomplete submit: clear the build zone (no material return), must rebuild
            // from scratch.
            ReferenceBuilder.clearBuildArea(slot.getBuildAnchor());
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.30F, 0.75F);
            playerManager
                    .getPlayer(player.getUniqueId())
                    .sendMessage(
                            BuildMartMessages.BUILD_MART_GOLDEN_SUBMIT_FAILED.replace(
                                    "%blueprint%", blueprint.getDisplayName()));
            playerManager
                    .getPlayer(player.getUniqueId())
                    .sendMessage(
                            BuildMartMessages.BUILD_MART_SUBMIT_INCOMPLETE
                                    .replace("%blueprint%", blueprint.getDisplayName())
                                    .replace("%matched%", String.valueOf(matched))
                                    .replace("%total%", String.valueOf(blueprint.blockCount())));
            playerManager
                    .getPlayer(player.getUniqueId())
                    .sendMessage(
                            BuildMartMessages.BUILD_MART_SUBMIT_DIFFERENCES
                                    .replace("%missing%", String.valueOf(comparison.missing()))
                                    .replace(
                                            "%material%",
                                            String.valueOf(comparison.wrongMaterial()))
                                    .replace("%state%", String.valueOf(comparison.wrongState())));
        } else {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.26F, 0.8F);
            playerManager
                    .getPlayer(player.getUniqueId())
                    .sendMessage(
                            BuildMartMessages.BUILD_MART_SUBMIT_INCOMPLETE
                                    .replace("%blueprint%", blueprint.getDisplayName())
                                    .replace("%matched%", String.valueOf(matched))
                                    .replace("%total%", String.valueOf(blueprint.blockCount())));
            playerManager
                    .getPlayer(player.getUniqueId())
                    .sendMessage(
                            BuildMartMessages.BUILD_MART_SUBMIT_DIFFERENCES
                                    .replace("%missing%", String.valueOf(comparison.missing()))
                                    .replace(
                                            "%material%",
                                            String.valueOf(comparison.wrongMaterial()))
                                    .replace("%state%", String.valueOf(comparison.wrongState())));
            if (!comparison.positions().isEmpty() && buildOrigin.getWorld() != null) {
                Particle.DustOptions marker =
                        new Particle.DustOptions(Color.fromRGB(0xFF, 0x55, 0x55), 1.0F);
                for (String pos : comparison.positions()) {
                    String trimmed = pos.replace("(", "").replace(")", "");
                    String[] parts = trimmed.split(",");
                    if (parts.length == 3) {
                        try {
                            int dx = Integer.parseInt(parts[0].trim());
                            int dy = Integer.parseInt(parts[1].trim());
                            int dz = Integer.parseInt(parts[2].trim());
                            Location target =
                                    new Location(
                                            buildOrigin.getWorld(),
                                            buildOrigin.getBlockX() + dx + 0.5,
                                            buildOrigin.getBlockY() + dy + 0.5,
                                            buildOrigin.getBlockZ() + dz + 0.5);
                            for (Player member : team.getOnlinePlayers()) {
                                if (member.getWorld().equals(buildOrigin.getWorld())) {
                                    member.spawnParticle(
                                            Particle.DUST, target, 8, 0.25, 0.25, 0.25, 0, marker);
                                }
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                CoreMessages.sendActionBar(
                        player, MessageConfig.codeText("games.BuildMart.mismatch-hint"));
            }
        }
    }

    private void completeNormalBuild(
            ChampionshipTeam team,
            TeamBuildState state,
            BuildSlot slot,
            BuildMartBlueprint blueprint) {
        int points = pointsForCompletion(blueprint.getStars());
        area.slot().addPlayerPointsToAllTeamMembers(team, points);
        state.recordCompletion(blueprint.getStars());

        // Clear the player's copy and the reference; a fresh blueprint auto-appears shortly.
        if (slot.getBuildAnchor() != null) ReferenceBuilder.clearBuildArea(slot.getBuildAnchor());
        if (slot.getReferenceAnchor() != null)
            ReferenceBuilder.clear(blueprint, slot.getReferenceAnchor());
        area.materialDisplays.remove(slot);
        slot.clear();
        scheduleAutoRefresh(team, slot);

        String completion =
                BuildMartMessages.BUILD_MART_BUILD_COMPLETED
                        .replace("%team%", team.getColoredName())
                        .replace("%blueprint%", blueprint.getDisplayName())
                        .replace("%stars%", String.valueOf(blueprint.getStars()))
                        .replace("%points%", String.valueOf(points));
        area.slot().audience().message(completion);
        for (Player player : team.getOnlinePlayers()) {
            CoreMessages.sendActionBar(player, completion);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .24f, 1.25f);
        }
    }

    void rotateGoldenBlueprint() {
        rotateGoldenBlueprint(true);
    }

    void rotateGoldenBlueprint(boolean announce) {
        if (announce && area.stage() != GameStageEnum.PROGRESS) return;
        area.goldenConfirmation.clear();
        area.goldenGeneration++;
        expireCurrentGolden();

        BuildMartBlueprint next =
                plugin.getGameManager()
                        .manager(GameModule.BUILD_MART)
                        .getOrderPool()
                        .randomGolden(activeNormalBlueprintIds());
        if (next == null) return;
        area.currentGolden = next;

        for (TeamBuildState state : area.teamStates.values()) {
            state.getGoldenSlot().setBlueprint(next);
        }
        Location display = area.slot().getGameConfig().getGoldenDisplayPoint();
        if (display != null) {
            ReferenceBuilder.paste(next, display);
        }
        if (announce) {
            area.slot().audience().message(BuildMartMessages.BUILD_MART_GOLDEN_REFRESHED);
            area.slot().audience().actionBar(BuildMartMessages.BUILD_MART_GOLDEN_REFRESHED);
            area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_BELL, .24f, 1.16f);
        }
    }

    /**
     * Penalises unfinished golden builds: clears their zones, the team slots, and the hub display.
     */
    private void expireCurrentGolden() {
        if (area.currentGolden == null) return;
        boolean anyUnfinished = false;
        for (TeamBuildState state : area.teamStates.values()) {
            BuildSlot golden = state.getGoldenSlot();
            if (golden.getBlueprint() != null) {
                if (golden.getBuildAnchor() != null) {
                    ReferenceBuilder.clearBuildArea(golden.getBuildAnchor());
                }
                golden.clear();
                anyUnfinished = true;
            }
        }
        Location display = area.slot().getGameConfig().getGoldenDisplayPoint();
        if (display != null) {
            ReferenceBuilder.clear(area.currentGolden, display);
        }
        if (anyUnfinished) {
            area.slot().audience().message(BuildMartMessages.BUILD_MART_GOLDEN_EXPIRED);
            area.slot().audience().actionBar(BuildMartMessages.BUILD_MART_GOLDEN_EXPIRED);
        }
        area.currentGolden = null;
    }

    private void completeGoldenBuild(
            ChampionshipTeam team,
            TeamBuildState state,
            BuildSlot slot,
            BuildMartBlueprint blueprint) {
        int points =
                pointsForCompletion(
                        area.slot()
                                .getGameConfig()
                                .games()
                                .buildMart()
                                .scoring()
                                .goldenScoreStars());
        area.slot().addPlayerPointsToAllTeamMembers(team, points);
        state.recordCompletion(
                area.slot().getGameConfig().games().buildMart().scoring().goldenScoreStars());

        if (slot.getBuildAnchor() != null) ReferenceBuilder.clearBuildArea(slot.getBuildAnchor());
        // Clear only this team's golden slot so they can't re-score; other teams keep building it.
        slot.clear();

        String completion =
                BuildMartMessages.BUILD_MART_GOLDEN_BUILD_COMPLETED
                        .replace("%team%", team.getColoredName())
                        .replace("%blueprint%", blueprint.getDisplayName())
                        .replace("%points%", String.valueOf(points));
        area.slot().audience().message(completion);
        for (Player player : team.getOnlinePlayers()) {
            CoreMessages.sendActionBar(player, completion);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .28f, 1.35f);
        }
    }

    int pointsForCompletion(int stars) {
        return stars * area.pointsPerStar(area.elapsedMinutes());
    }
}
