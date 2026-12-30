package ink.ziip.championshipscore.games.iamnotarobot;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.RobotSession;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.SliderMaps;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class RobotManager extends ArenaSlotManager<RobotConfig, ArenaSlot<RobotConfig>> {
    private final SliderMaps sliderMaps;

    public RobotManager(RuntimePlugin plugin) {
        super(plugin);
        sliderMaps = new SliderMaps(plugin);
    }

    @Override
    public synchronized void clearAreas() {
        super.clearAreas();
        sliderMaps.unload();
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GameTypeEnum.IAmNotARobot, this::loadDefinition);
    }

    private void loadDefinition(String name) {
        RobotConfig config = new RobotConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.IAmNotARobot);
        registerMapInstances(name, List.of(createSlot(config)));
    }

    @Override
    protected boolean createAreaDraft(String name) {
        RobotConfig config = new RobotConfig(plugin, name);
        if (!createTemplateDraft(config)) return false;
        registerMapInstances(name, List.of(createSlot(config)));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String world) {
        if (areas.containsKey(name)) return false;
        try {
            loadDefinition(name);
            return true;
        } catch (UncheckedIOException invalid) {
            return false;
        }
    }

    private static TeamLaneVenue layout(RobotConfig config) {
        // Lane numbers belong to the roster even while their physical bounds are incomplete.
        var lanes = new ArrayList<SingleArenaVenue>();
        var course = config.getCourse();
        int count = config.getLanes();
        if (count > VerificationCourse.MAX_LANES) return new TeamLaneVenue(List.of());
        for (int lane = 0; lane < count; lane++) {
            var box = course == null ? null : config.laneBounds(lane);
            lanes.add(
                    new SingleArenaVenue(
                            List.of(),
                            null,
                            at ->
                                    box != null
                                            && at.getWorld() != null
                                            && at.getWorld()
                                                    .getName()
                                                    .equals(config.runtimeWorldName())
                                            && box.contains(at.getX(), at.getY(), at.getZ())));
        }
        return new TeamLaneVenue(lanes);
    }

    public ArenaSlot<RobotConfig> createSlot(RobotConfig config) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.IAmNotARobot,
                config,
                0,
                RobotManager::layout,
                request -> new RobotSession(request, sliderMaps)) {
            @Override
            public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> players) {
                return getGameConfig().isPrepareReady()
                        && teams != null
                        && teams.stream().noneMatch(Objects::isNull)
                        && players != null
                        && teams.stream()
                                .allMatch(
                                        t -> {
                                            long active =
                                                    t.getMembers().stream()
                                                            .filter(players::contains)
                                                            .count();
                                            return active >= 1 && active <= EntryTrack.COUNT;
                                        })
                        && super.tryStartGame(teams, players);
            }

            @Override
            protected Location resolveParticipantIntroductionSpawn(Player player) {
                if (activeSession() instanceof RobotSession session) {
                    var point = session.entrySpawn(player);
                    if (point != null) return point;
                }
                return super.resolveParticipantIntroductionSpawn(player);
            }

            @Override
            protected void teleportIntroductionParticipants(Location spawn) {
                if (activeSession() instanceof RobotSession session
                        && getGameConfig().getIntroductionSpawnPoint() == null)
                    session.teleportToEntries();
                else super.teleportIntroductionParticipants(spawn);
            }
        };
    }
}
