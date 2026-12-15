package ink.ziip.championshipscore.games.acerace.config;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.acerace.geometry.AceRaceRespawnBindings;
import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceEquipment;
import ink.ziip.championshipscore.games.acerace.model.AceRaceCourse;
import ink.ziip.championshipscore.games.acerace.model.AceRaceCourse.RespawnMarker;
import ink.ziip.championshipscore.games.acerace.model.AceRaceLine;
import ink.ziip.championshipscore.games.acerace.model.AceRaceProgressPoint;
import ink.ziip.championshipscore.games.acerace.model.AceRaceRespawnPoint;

import org.bukkit.Server;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;

/** Builds a complete replacement before the area publishes it to gameplay and editor preview. */
public final class AceRaceCourseLoader {
    private AceRaceCourseLoader() {}

    public static AceRaceCourse load(
            AceRaceConfig config,
            String worldName,
            Server server,
            BiConsumer<String, String> warning) {
        return load(config, worldName, -64, warning);
    }

    public static AceRaceCourse load(
            AceRaceConfig config,
            String worldName,
            int defaultFallY,
            BiConsumer<String, String> warning) {
        List<AceRaceProgressPoint> progressPoints =
                loadProgressPoints(config.getProgressPoints(), defaultFallY, warning);
        List<RespawnMarker> loaded = loadRespawns(config.getRespawnPoints(), worldName, warning);
        if (loaded.isEmpty()) return new AceRaceCourse(progressPoints, loaded);

        AceRaceLine finish =
                config.hasFinishLine()
                        ? new AceRaceLine(config.getFinishLinePos1(), config.getFinishLinePos2())
                        : null;
        List<Integer> inferred =
                AceRaceRespawnBindings.bindVectors(
                        progressPoints,
                        loaded.stream().map(RespawnMarker::point).toList(),
                        config.startVector(),
                        finish == null ? null : finish.center());
        List<RespawnMarker> bound = new ArrayList<>();
        for (int index = 0; index < loaded.size(); index++) {
            RespawnMarker marker = loaded.get(index);
            Integer configured =
                    config.getRespawnProgressPointBinding(
                            marker.configIndex(), progressPoints.size());
            int binding =
                    configured != null ? configured : inferred.isEmpty() ? -1 : inferred.get(index);
            bound.add(new RespawnMarker(marker.point(), marker.configIndex(), binding));
        }
        return new AceRaceCourse(progressPoints, bound);
    }

    private static List<AceRaceProgressPoint> loadProgressPoints(
            ConfigurationSection root, int defaultFallY, BiConsumer<String, String> warning) {
        List<AceRaceProgressPoint> points = new ArrayList<>();
        if (root == null) return points;
        for (String key : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(key);
            if (section == null) continue;
            Vector pos1 = VectorConfig.read(section.get("pos1"));
            Vector pos2 = VectorConfig.read(section.get("pos2"));
            if (pos1 == null || pos2 == null) {
                warning.accept(
                        MessageConfig.codeText("ace-race-area.load-course-points-1"),
                        MessageConfig.codeText("ace-race-area.load-course-points-2", key));
                continue;
            }
            points.add(
                    new AceRaceProgressPoint(
                            section.getInt("order", points.size() + 1),
                            pos1,
                            pos2,
                            section.getInt("fall-y", defaultFallY),
                            AceRaceEquipment.fromConfig(section.getString("equipment"))));
        }
        points.sort(Comparator.comparingInt(AceRaceProgressPoint::order));
        return points;
    }

    private static List<RespawnMarker> loadRespawns(
            List<String> configured, String worldName, BiConsumer<String, String> warning) {
        List<RespawnMarker> loaded = new ArrayList<>();
        if (configured == null) return loaded;
        for (int configIndex = 0; configIndex < configured.size(); configIndex++) {
            String serialized = configured.get(configIndex);
            ConfiguredLocation location;
            try {
                location = ConfiguredLocation.read(serialized);
            } catch (IllegalArgumentException exception) {
                warning.accept(
                        MessageConfig.codeText("ace-race-area.load-course-points-3"),
                        MessageConfig.codeText("ace-race-area.load-course-points-4", serialized));
                continue;
            }
            if (location == null) {
                warning.accept(
                        MessageConfig.codeText("ace-race-area.load-course-points-3"),
                        MessageConfig.codeText("ace-race-area.load-course-points-4", serialized));
                continue;
            }
            if (location.world() != null
                    && worldName != null
                    && !worldName.isBlank()
                    && !worldName.equals(location.world())) {
                warning.accept(
                        MessageConfig.codeText("ace-race-area.load-course-points-3"),
                        MessageConfig.codeText("ace-race-area.load-course-points-5", serialized));
                continue;
            }
            loaded.add(new RespawnMarker(new AceRaceRespawnPoint(location), configIndex, -1));
        }
        return loaded;
    }
}
