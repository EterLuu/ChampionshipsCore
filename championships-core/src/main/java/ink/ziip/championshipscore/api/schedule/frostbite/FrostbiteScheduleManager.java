package ink.ziip.championshipscore.api.schedule.frostbite;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.BaseSingleGameSchedule;
import ink.ziip.championshipscore.api.schedule.FormalEventMapResolver;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import java.util.List;

public final class FrostbiteScheduleManager extends BaseSingleGameSchedule {
    private List<String> roundMaps = List.of();

    @Override
    public boolean startGame() {
        if (!enabled) {
            roundMaps =
                    FormalEventMapResolver.cycle(
                            FormalEventMapResolver.maps(plugin, gameTypeEnum), getTotalRounds());
            if (roundMaps.isEmpty()) {
                plugin.getLogger()
                        .warning(MessageConfig.codeText("frostbite-schedule-manager.start-game-1"));
                return false;
            }
        }
        return super.startGame();
    }

    public FrostbiteScheduleManager(ChampionshipsCore plugin, FrostbiteScheduleHandler handler) {
        super(plugin, handler, GameTypeEnum.FrostbiteFrenzy);
        handler.setScheduleManager(this);
    }

    @Override
    public String getArea() {
        return subRound >= 1 && subRound <= roundMaps.size() ? roundMaps.get(subRound - 1) : "";
    }

    @Override
    public int getTotalRounds() {
        return 3;
    }
}
