package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.util.Vector;

import java.util.List;

public record EntryTrack(
        BlockBox area,
        BlockBox startGate,
        List<Checkpoint> checkpoints,
        BlockBox finish,
        ConfiguredLocation finishSpawn) {
    public record Checkpoint(BlockBox trigger, ConfiguredLocation spawn) {}

    public static final int COUNT = GameTypeEnum.ROBOT_TRACKS;
    public static final int CHECKPOINT_COUNT = 4;

    public EntryTrack {
        checkpoints = List.copyOf(checkpoints);
    }

    static List<EntryTrack> read(CourseReader reader, MapSettings settings) {
        var tracks = settings.distinctRows("tracks", COUNT, row -> readTrack(reader, row));
        if (!settings.valid()) return List.of();
        for (int i = 0; i < tracks.size(); i++)
            for (int j = 0; j < i; j++)
                if (tracks.get(i).area.overlaps(tracks.get(j).area))
                    settings.reject("tracks[" + i + "].area");
        return tracks;
    }

    private static EntryTrack readTrack(CourseReader reader, MapSettings row) {
        var area = reader.box(row, "area");
        var gate = reader.gate(row, "start-gate");
        var checkpoints =
                row.distinctRows(
                        "checkpoints",
                        CHECKPOINT_COUNT,
                        child -> {
                            var trigger = reader.floorArea(child, "trigger");
                            var spawn = reader.spawn(child, "spawn", trigger);
                            if (child.valid() && area != null && !area.contains(trigger))
                                child.reject("trigger");
                            return new Checkpoint(trigger, spawn);
                        });
        var finish = reader.floorArea(row, "finish");
        var spawn = reader.spawn(row, "finish-spawn", finish);
        if (!row.valid()) return null;
        int z = checkpoints.getFirst().trigger.maxBlockZ();
        if (!area.contains(gate)
                || z >= gate.minBlockZ()
                || gate.maxBlockZ() >= checkpoints.get(1).trigger.minBlockZ())
            row.reject("start-gate");
        for (int i = 1; i < checkpoints.size(); i++) {
            var trigger = checkpoints.get(i).trigger;
            if (trigger.minBlockZ() <= z) row.reject("checkpoints[" + i + "].trigger");
            z = trigger.maxBlockZ();
        }
        if (!area.contains(finish) || finish.minBlockZ() <= z) row.reject("finish");
        return new EntryTrack(area, gate, checkpoints, finish, spawn);
    }

    public ConfiguredLocation checkpointSpawn(int stage) {
        return checkpoints.get(Math.clamp(stage, 0, CHECKPOINT_COUNT - 1)).spawn();
    }

    public int checkpointAt(Vector position) {
        for (int i = 0; i < checkpoints.size(); i++)
            if (checkpoints.get(i).trigger.contains(position)) return i;
        return -1;
    }
}
