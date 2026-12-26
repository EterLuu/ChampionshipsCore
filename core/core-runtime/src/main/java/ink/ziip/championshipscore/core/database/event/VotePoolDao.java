package ink.ziip.championshipscore.core.database.event;

import ink.ziip.championshipscore.core.vote.VotePoolOverride;

import org.jetbrains.annotations.Nullable;

public interface VotePoolDao {
    @Nullable
    VotePoolOverride load();

    void save(VotePoolOverride pool);

    void clear();
}
