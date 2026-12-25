package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Retain ownership through vetoed unloads and deferred disconnect cleanup. */
final class StudioRetirement {
    private final RuntimePlugin plugin;
    private final Set<TemplateEditorTarget> pending = ConcurrentHashMap.newKeySet();

    StudioRetirement(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    boolean uses(String world) {
        return pending.stream().anyMatch(target -> target.worldName().equals(world));
    }

    void drain() {
        List.copyOf(pending).forEach(this::close);
    }

    void retire(TemplateEditorTarget target, boolean defer) {
        if (!pending.add(target)) return;
        if (defer) {
            try {
                plugin.getServer().getScheduler().runTask(plugin, () -> close(target));
                return;
            } catch (RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Cannot defer studio retirement", failure);
            }
        }
        close(target);
    }

    private void close(TemplateEditorTarget target) {
        if (!pending.contains(target)) return;
        try {
            target.close();
            pending.remove(target);
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger()
                    .log(Level.WARNING, "Cannot retire sandbox " + target.worldName(), failure);
            if (plugin.isEnabled())
                try {
                    plugin.getServer()
                            .getScheduler()
                            .runTaskLater(plugin, () -> close(target), 20L);
                } catch (RuntimeException stopped) {
                    plugin.getLogger().log(Level.WARNING, "Studio cleanup retry rejected", stopped);
                }
        }
    }
}
