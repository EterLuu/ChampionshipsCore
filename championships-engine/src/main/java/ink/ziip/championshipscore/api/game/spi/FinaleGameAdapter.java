package ink.ziip.championshipscore.api.game.spi;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

public interface FinaleGameAdapter {

    void announceFinalists(
            CommandSender requester,
            String area,
            ChampionshipTeam right,
            ChampionshipTeam left,
            ChampionshipTeam higherSeed,
            boolean tied,
            boolean forcePartialRoster);

    List<String> finaleIntroduction();

    List<String> finaleRules();

    String finaleStartFailure(boolean forced);

    default boolean requiresSeed() {
        return false;
    }

    default void prepareSeed(ChampionshipTeam higherSeed) {}

    boolean tryStartGame(ChampionshipTeam right, ChampionshipTeam left);

    default boolean startFinalists(
            ChampionshipTeam right, ChampionshipTeam left, Set<UUID> partialRoster) {
        return tryStartGame(right, left);
    }

    boolean forceChampion(ChampionshipTeam team);

    void endGame();

    default boolean pauseMatch() {
        return false;
    }

    default boolean resumeMatch() {
        return false;
    }

    default boolean restartCurrentRound() {
        return false;
    }

    default boolean stopMatch() {
        endGame();
        return true;
    }

    default boolean eliminate(Player player, boolean arrowHit) {
        return false;
    }
}
