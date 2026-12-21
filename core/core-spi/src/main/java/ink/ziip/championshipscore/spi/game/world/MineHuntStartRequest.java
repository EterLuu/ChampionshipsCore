package ink.ziip.championshipscore.spi.game.world;

import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;

public record MineHuntStartRequest<T>(UUID matchId, List<T> teams) implements WorldStartRequest<T> {
    public MineHuntStartRequest {
        Objects.requireNonNull(matchId);
        teams = List.copyOf(teams);
        if (!teams.isEmpty() && teams.size() != 2)
            throw new IllegalArgumentException("Expected two factions");
    }

    public GameTypeEnum game() {
        return GameTypeEnum.MineHunt;
    }

    public String area() {
        return "minehunt";
    }

    public GameRunMode runMode() {
        return GameRunMode.DAILY;
    }
}
