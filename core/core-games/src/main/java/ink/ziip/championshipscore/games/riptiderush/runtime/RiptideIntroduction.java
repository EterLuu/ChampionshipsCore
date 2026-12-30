package ink.ziip.championshipscore.games.riptiderush.runtime;

import static ink.ziip.championshipscore.spi.world.MapTemplateId.RIPTIDE_INTRODUCTION;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.core.world.template.GridCellBinding;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideIntroductionConfig;

import org.bukkit.World;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;

public final class RiptideIntroduction implements MapTemplateStore.Activation, AutoCloseable {
    private final RuntimePlugin plugin;
    private RiptideIntroductionConfig config;
    private RiptideIntroductionSession shared;
    private World mounted;
    private int users;

    public RiptideIntroduction(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    public void loadPublished() {
        config = null;
        var store = plugin.getWorldManager().templates();
        var id = RIPTIDE_INTRODUCTION;
        String name = id.gameSlug() + "/" + id.map();
        try {
            if (!store.hasPublishedRevision(id)) {
                plugin.getLogger()
                        .info(
                                MessageConfig.logText(
                                        "logs.games.RiptideRush.introduction.missing", name));
                return;
            }
            config =
                    new RiptideIntroductionConfig(
                            plugin,
                            store.activeConfigFile(id),
                            plugin.getWorldManager().getMainWorld());
        } catch (IOException | RuntimeException error) {
            plugin.getLogger()
                    .severe(
                            MessageConfig.logText(
                                    "logs.games.RiptideRush.introduction.invalid",
                                    name,
                                    error.getMessage()));
        }
    }

    public void validate(Path file, World world) throws IOException {
        try {
            new RiptideIntroductionConfig(plugin, file, world);
        } catch (IOException invalid) {
            throw new IOException(
                    MessageConfig.codeText(
                            "admin.command.map-install.invalid", invalid.getMessage()),
                    invalid);
        }
    }

    public boolean enabled() {
        return config != null && config.isEnabled();
    }

    public boolean idle() {
        return users == 0
                && !plugin.getWorldManager().templateRuntime().inUse(RIPTIDE_INTRODUCTION);
    }

    private RiptideIntroductionConfig revision(int revision) throws IOException {
        var worlds = plugin.getWorldManager();
        return new RiptideIntroductionConfig(
                plugin,
                worlds.templates().revisionConfigFile(RIPTIDE_INTRODUCTION, revision),
                worlds.getMainWorld());
    }

    @Override
    public boolean canRollbackTo(int revision) {
        try {
            return revision(revision).isEnabled();
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    @Override
    public void apply(MapTemplateManifest manifest) throws IOException {
        var next = revision(manifest.currentRevision());
        var worlds = plugin.getWorldManager();
        var runtime = worlds.templateRuntime();
        runtime.applyPublishedRevision(
                RIPTIDE_INTRODUCTION, manifest.currentRevision(), () -> config = next);
    }

    RiptideIntroductionSession shared() {
        return shared;
    }

    RiptideIntroductionSession embedded(World world, GridCellBinding cell) {
        return new RiptideIntroductionSession(plugin, config, world, cell);
    }

    ArenaLease acquire(Consumer<String> bind) {
        try {
            var lease =
                    plugin.getWorldManager()
                            .templateRuntime()
                            .acquireNonConsumable(RIPTIDE_INTRODUCTION);
            bind.accept(lease.worldName());
            users++;
            var ready =
                    lease.readyWorldName()
                            .thenCompose(
                                    name -> {
                                        if (users == 0)
                                            throw new IllegalStateException("Lesson retired");
                                        var world =
                                                Objects.requireNonNull(
                                                        plugin.getServer().getWorld(name));
                                        if (mounted != world) {
                                            shared =
                                                    new RiptideIntroductionSession(
                                                            plugin, config, world, null);
                                            mounted = world;
                                        }
                                        return shared.readiness();
                                    });
            return new ArenaLease(
                    ready,
                    () -> {
                        try {
                            if (--users == 0) close();
                        } finally {
                            lease.close();
                        }
                    });
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public boolean protectsWorld(String name) {
        return mounted != null && mounted.getName().equals(name) && shared.busy();
    }

    @Override
    public void close() {
        if (shared != null) shared.close();
        shared = null;
        mounted = null;
    }
}
