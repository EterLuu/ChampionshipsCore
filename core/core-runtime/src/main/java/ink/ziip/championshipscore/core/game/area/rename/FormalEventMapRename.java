package ink.ziip.championshipscore.core.game.area.rename;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Renames formal-event configuration entries with a full in-memory image for rollback. */
final class FormalEventMapRename {
    record State(@NotNull String configuration, boolean changed) {}

    private FormalEventMapRename() {}

    static @NotNull State rename(
            @NotNull GamesConfig config,
            @NotNull GameTypeEnum game,
            @NotNull String oldName,
            @NotNull String newName)
            throws Exception {
        String snapshot = config.captureRuntimeConfiguration();
        if (snapshot == null)
            throw new IllegalStateException(
                    MessageConfig.codeText("studio.formal-event-map-rename.rename-1"));

        var candidate = copy(snapshot);
        boolean changed = replaceRegistrations(candidate, game, oldName, newName);
        if (changed) config.replace(candidate);
        return new State(snapshot, changed);
    }

    private static YamlConfiguration copy(String snapshot) throws InvalidConfigurationException {
        var document = new YamlConfiguration();
        document.loadFromString(snapshot);
        return document;
    }

    static boolean replaceRegistrations(
            @NotNull YamlConfiguration configuration,
            @NotNull GameTypeEnum game,
            @NotNull String oldName,
            @NotNull String newName) {
        String path = GamesConfig.formalMapsPath(game);
        List<String> maps = new ArrayList<>(configuration.getStringList(path));
        boolean changed = false;
        for (int index = 0; index < maps.size(); index++) {
            if (!maps.get(index).strip().equalsIgnoreCase(oldName)) continue;
            maps.set(index, newName);
            changed = true;
        }
        if (changed) configuration.set(path, maps);
        return changed;
    }

    static void rollback(@NotNull GamesConfig config, @NotNull State state) throws Exception {
        if (!state.changed()) return;
        config.replace(copy(state.configuration()));
    }
}
