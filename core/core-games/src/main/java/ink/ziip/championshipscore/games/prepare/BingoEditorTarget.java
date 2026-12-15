package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;

/** Bingo has one area document and no editor dimension, including on remote Core servers. */
final class BingoEditorTarget implements StudioTarget {
    private final RuntimePlugin plugin;
    private final BingoConfig live, working;
    private final Path root;
    private boolean closed;

    private BingoEditorTarget(
            RuntimePlugin plugin, BingoConfig live, BingoConfig working, Path root) {
        this.plugin = plugin;
        this.live = live;
        this.working = working;
        this.root = root;
    }

    static BingoEditorTarget open(RuntimePlugin plugin, BingoConfig live) throws IOException {
        Path root =
                Files.createTempDirectory(
                        Files.createDirectories(plugin.paths().stateDir()), ".edit-bingo-");
        try {
            var working = new BingoConfig(plugin, live.getConfigName());
            Path document = root.resolve(working.getFileName()).normalize();
            if (!document.startsWith(root)
                    || !Files.isRegularFile(live.configFile(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Invalid Bingo area");
            Files.createDirectories(document.getParent());
            Files.copy(live.configFile(), document);
            if (!working.initializeConfigurationChecked(root))
                throw new IOException("Invalid Bingo document");
            var target = new BingoEditorTarget(plugin, live, working, root);
            if (!target.canSaveMap()) throw new IOException("Bingo area is busy");
            return target;
        } catch (IOException | RuntimeException failure) {
            EphemeralWorldClone.deleteTree(root);
            throw failure;
        }
    }

    @Override
    public RuntimePlugin plugin() {
        return plugin;
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.Bingo;
    }

    @Override
    public String name() {
        return live.getConfigName();
    }

    @Override
    public BingoConfig config() {
        return working;
    }

    @Override
    public String worldName() {
        return "";
    }

    @Override
    public boolean canSaveMap() {
        var manager = plugin.getGameManager().getAreaManager(gameType());
        return !closed
                && manager != null
                && manager.getMapConfig(name()) == live
                && manager.canEditMap(name());
    }

    @Override
    public CompletableFuture<Boolean> saveMap(World.Environment environment) {
        return CompletableFuture.completedFuture(canSaveMap());
    }

    @Override
    public int persist(boolean publish) throws IOException {
        if (!canSaveMap()) throw new IOException("Stale Bingo editor");
        int revision = live.getPrepareRevision() == null ? 0 : live.getPrepareRevision();
        long now = System.currentTimeMillis();
        if (!(publish ? working.saveOptions() : working.markPrepareDirty()))
            throw new IOException("Cannot save Bingo workspace");
        // Parse before the atomic replacement. Preserve the identity held by both types of manager.
        var checked = new BingoConfig(plugin, name());
        if (!checked.initializeConfigurationChecked(root))
            throw new IOException("Invalid Bingo settings");
        var previous = live.captureRuntimeConfiguration();
        try {
            live.restoreRuntimeConfiguration(checked.captureRuntimeConfiguration());
            if (publish) live.acceptPublication(revision + 1, now);
            live.saveRuntimeConfiguration();
        } catch (IOException | RuntimeException error) {
            live.restoreRuntimeConfiguration(previous);
            throw error;
        }
        if (publish) working.acceptPublication(revision + 1, now);
        return live.getPrepareRevision();
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        EphemeralWorldClone.deleteTree(root);
    }
}
