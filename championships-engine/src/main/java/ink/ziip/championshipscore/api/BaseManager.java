package ink.ziip.championshipscore.api;

import ink.ziip.championshipscore.CorePlugin;

public abstract class BaseManager {
    protected final CorePlugin plugin;

    public BaseManager(CorePlugin championshipsCore) {
        this.plugin = championshipsCore;
    }

    public abstract void load();

    public abstract void unload();
}
