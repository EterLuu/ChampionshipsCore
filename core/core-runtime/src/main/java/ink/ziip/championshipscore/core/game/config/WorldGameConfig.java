package ink.ziip.championshipscore.core.game.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldSlot;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.nio.file.Path;

/** A published catalog entry. Its world identity follows the local generation, if any. */
public abstract class WorldGameConfig extends BaseGameConfig {
    private final ManagedWorldSlot worlds;

    protected WorldGameConfig(RuntimePlugin plugin, String preset, ManagedWorldSlot worlds) {
        super(plugin, preset);
        this.worlds = worlds;
        areaName = preset;
        preparePublished = true;
        prepareRevision = 1;
        prepareDirty = false;
        prepareWorldBuilt = false;
    }

    public final ManagedWorldSlot worlds() {
        return worlds;
    }

    public final WorldTriad triad() {
        return worlds == null ? null : worlds.active();
    }

    public abstract WorldBorderSpec worldBorder();

    @Override
    public final String getResourceName() {
        return "games.yml";
    }

    @Override
    public final String getFolderName() {
        return PluginPaths.RELATIVE.configDir() + "/";
    }

    @Override
    public final String getFileName() {
        return PluginPaths.RELATIVE.gamesFile().toString();
    }

    @Override
    public final boolean reloadConfigurationChecked(Path folder) {
        if (worlds != null) worlds.configure(worldBorder());
        return true;
    }

    @Override
    public final boolean initializeConfigurationChecked(Path folder) {
        return reloadConfigurationChecked(folder);
    }

    @Override
    public final boolean exists() {
        return true;
    }

    @Override
    public final boolean saveOptions() {
        return false;
    }

    @Override
    public final int getLatestVersion() {
        return 2;
    }

    @Override
    public final Vector getAreaPos1() {
        return null;
    }

    @Override
    public final Vector getAreaPos2() {
        return null;
    }

    @Override
    public final Location getSpectatorSpawnPoint() {
        var current = triad();
        return current == null ? null : current.overworld().getSpawnLocation();
    }

    @Override
    public final void setSpectatorSpawnPoint(Location ignored) {
        throw new UnsupportedOperationException("Spawn follows generation");
    }
}
