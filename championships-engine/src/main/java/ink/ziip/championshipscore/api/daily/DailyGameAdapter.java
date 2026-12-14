package ink.ziip.championshipscore.api.daily;

import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.concurrent.CompletionStage;

/** Small game-specific boundary; queueing, parties, teams, persistence and UI stay reusable. */
public interface DailyGameAdapter {
    @NotNull
    GameTypeEnum game();

    /** Number of runtime slots that can accept a new session right now. */
    int availableSlots();

    @NotNull
    CompletionStage<StartResult> start(@NotNull Attempt attempt);

    /**
     * One queue selection. An async vote or map fallback loses admission as soon as it is retired.
     */
    final class Attempt {
        private final List<ChampionshipTeam> teams;
        private volatile boolean active = true;

        public Attempt(List<ChampionshipTeam> teams) {
            this.teams = List.copyOf(teams);
        }

        public List<ChampionshipTeam> teams() {
            return teams;
        }

        public boolean active() {
            return active;
        }

        void retire() {
            active = false;
        }
    }

    record StartResult(String map, BaseGameInstance instance) {}
}
