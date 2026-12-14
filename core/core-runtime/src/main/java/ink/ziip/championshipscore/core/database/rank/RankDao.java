package ink.ziip.championshipscore.core.database.rank;

import ink.ziip.championshipscore.core.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RankDao {

    /** One authoritative snapshot used by the periodic ranking rebuild. */
    Optional<List<PlayerPointEntry>> getAllValidPlayerPoints();

    boolean addPlayerPoint(PlayerPointEntry playerPointEntry);

    /**
     * Commits one settlement atomically; duplicate transaction ids remain successful/idempotent.
     */
    boolean addPlayerPoints(List<PlayerPointEntry> playerPointEntries);

    /** Empty means the query failed; a present empty list is a valid event with zero rounds. */
    Optional<List<GameStatusEntry>> getGameStatusList();

    void addGameStatus(GameStatusEntry gameStatusEntry);

    /** Resets supported games in one statement; throws if the write fails. */
    void resetGameStatus();

    /** Deletes status and invalidates points in one transaction; throws if it cannot commit. */
    void undoGame(GameStatusEntry target, List<PlayerPointEntry> pending);

    void deletePlayerPoints(UUID uuid, GameTypeEnum gameTypeEnum);

    void deleteTeamPoints(int teamId, GameTypeEnum gameTypeEnum);
}
