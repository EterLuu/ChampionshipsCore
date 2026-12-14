package ink.ziip.championshipscore.spi.game;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

public interface FinaleGameAdapter<T> {

    void announceFinalists(
            CommandSender requester,
            String area,
            T right,
            T left,
            T higherSeed,
            boolean tied,
            boolean forcePartialRoster);

    List<String> finaleIntroduction();

    List<String> finaleRules();

    String finaleStartFailure(boolean forced);

    default boolean requiresSeed() {
        return false;
    }

    default void prepareSeed(T higherSeed) {}

    boolean tryStartGame(T right, T left);

    default boolean startFinalists(T right, T left, Set<UUID> partialRoster) {
        return tryStartGame(right, left);
    }

    boolean forceChampion(T team);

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
