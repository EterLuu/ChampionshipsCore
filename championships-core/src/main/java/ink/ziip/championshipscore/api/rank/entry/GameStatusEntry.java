package ink.ziip.championshipscore.api.rank.entry;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Getter
@Builder
@AllArgsConstructor
public class GameStatusEntry {
    private int id;
    private UUID runId;

    /** Shared by the one-time schema and write-ahead log migrations. New runs use random ids. */
    public static UUID legacyRunId(String game) {
        return UUID.nameUUIDFromBytes(
                ("cc:legacy-game-status:" + game).getBytes(StandardCharsets.UTF_8));
    }

    private String time;
    private GameTypeEnum game;
    private int order;
}
