package ink.ziip.championshipscore.core.database.event;

import ink.ziip.championshipscore.core.event.EventStateStore.ActiveEvent;

import org.jetbrains.annotations.Nullable;

public interface ActiveEventDao {
    @Nullable
    ActiveEvent load();

    void save(ActiveEvent event);

    boolean insertIfAbsent(ActiveEvent event);

    boolean markArchived(String eventId);
}
