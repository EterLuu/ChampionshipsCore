package ink.ziip.championshipscore.api.game.parkourwarrior.model;

import ink.ziip.championshipscore.api.game.parkourwarrior.config.ParkourWarriorConfig;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import org.bukkit.Location;

import java.util.List;

@Getter
@Builder
@AllArgsConstructor
public class PKWCheckpoint {
    private String name;
    private String originName;
    private PKWCheckPointTypeEnum type;
    private List<CCSelection> subCheckpoints;
    private CCSelection enter;
    private Location spawn;
    private PKWFinalCheckPointTypeEnum finalCheckPointType;

    public double getPointMultiplier(ParkourWarriorConfig parkourWarriorConfig) {
        return switch (finalCheckPointType) {
            case easy -> parkourWarriorConfig.getFinalPointsEasy();
            case normal -> parkourWarriorConfig.getFinalPointsNormal();
            case hard -> parkourWarriorConfig.getFinalPointsHard();
            case none -> 0d;
            case null -> 0d;
        };
    }
}
