package ink.ziip.championshipscore.core.player.entry;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.util.UUID;

@Getter
@Builder
@AllArgsConstructor
public class PlayerEntry {
    private int id;
    private String name;
    private UUID uuid;
}
