package ink.ziip.championshipscore.core.database.chat;

import ink.ziip.championshipscore.core.chat.PublicChatMute;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

public interface PublicChatMuteDao {
    Map<UUID, PublicChatMute> load();

    void save(PublicChatMute mute);

    boolean delete(UUID id);

    boolean importIfEmpty(Collection<PublicChatMute> mutes);
}
