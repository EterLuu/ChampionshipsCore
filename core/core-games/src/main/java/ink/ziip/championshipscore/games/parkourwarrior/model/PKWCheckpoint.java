package ink.ziip.championshipscore.games.parkourwarrior.model;

import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;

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
            case easy ->
                    parkourWarriorConfig
                            .games()
                            .parkourWarrior()
                            .scoring()
                            .finalMultipliers()
                            .easy();
            case normal ->
                    parkourWarriorConfig
                            .games()
                            .parkourWarrior()
                            .scoring()
                            .finalMultipliers()
                            .normal();
            case hard ->
                    parkourWarriorConfig
                            .games()
                            .parkourWarrior()
                            .scoring()
                            .finalMultipliers()
                            .hard();
            case none -> 0d;
            case null -> 0d;
        };
    }
}
