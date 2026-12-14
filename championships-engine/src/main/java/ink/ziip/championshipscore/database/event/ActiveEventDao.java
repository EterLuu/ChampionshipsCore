package ink.ziip.championshipscore.database.event;

import ink.ziip.championshipscore.api.event.EventStateStore.ActiveEvent;

import org.jetbrains.annotations.Nullable;

public interface ActiveEventDao {
    @Nullable
    ActiveEvent load();

    void save(ActiveEvent event);

    boolean insertIfAbsent(ActiveEvent event);

    boolean markArchived(String eventId);
}
