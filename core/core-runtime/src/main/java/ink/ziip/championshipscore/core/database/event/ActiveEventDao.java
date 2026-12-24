package ink.ziip.championshipscore.core.database.event;

import ink.ziip.championshipscore.core.event.EventStateStore.ActiveEvent;
import ink.ziip.championshipscore.core.finale.FinaleOutcome;

import org.jetbrains.annotations.Nullable;

public interface ActiveEventDao {
    @Nullable
    ActiveEvent load();

    void save(ActiveEvent event);

    boolean insertIfAbsent(ActiveEvent event);

    boolean updateFinale(String eventId, @Nullable FinaleOutcome outcome);

    boolean markArchived(String eventId);
}
