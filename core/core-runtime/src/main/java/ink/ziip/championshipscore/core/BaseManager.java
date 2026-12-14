package ink.ziip.championshipscore.core;

public abstract class BaseManager {
    protected final RuntimePlugin plugin;

    public BaseManager(RuntimePlugin championshipsCore) {
        this.plugin = championshipsCore;
    }

    public abstract void load();

    public abstract void unload();
}
