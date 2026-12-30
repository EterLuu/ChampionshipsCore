package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore.DraftOrigin;
import ink.ziip.championshipscore.core.world.template.TemplateGeometry;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideIntroduction;
import ink.ziip.championshipscore.spi.world.MapInstallRequest;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;

/** The caller holds the map lock through registration, verification and activation. */
final class MapInstall {
    private final PrepareSessionManager studio;
    private final RuntimePlugin plugin;
    private final MapTemplateStore store;
    private final MapInstallRequest request;
    private final MapTemplateId id;

    MapInstall(PrepareSessionManager studio, MapInstallRequest request) {
        this.studio = studio;
        plugin = studio.getPlugin();
        store = plugin.getWorldManager().templates();
        this.request = request;
        id = request.id();
    }

    void run(ArenaSlotManager<?, ?> manager, Optional<RiptideIntroduction> system)
            throws IOException {
        if (system.isPresent() && !request.publish())
            throw new IOException(
                    MessageConfig.codeText("admin.command.map-install.publish-required"));
        if (!request.replaceDraft()) {
            var draft = store.draftMetadata(id).orElse(null);
            if (draft != null && draft.origin() == DraftOrigin.HUMAN)
                throw new IOException(
                        MessageConfig.codeText(
                                "admin.command.map-install.human-draft",
                                draft.basedOnRevision(),
                                Instant.ofEpochMilli(draft.savedAt())));
        }
        var source = TemplateSource.incoming(plugin.paths().incomingDir(), request);
        boolean create = system.isEmpty() && manager.getMapConfig(id.map()) == null;
        if (create && (!PrepareSessionManager.validName(id.map()) || store.exists(id)))
            throw new IOException("Invalid or occupied map " + id);
        boolean rollback;
        try {
            if (create && !manager.addArea(id.map(), ""))
                throw new IOException("Cannot register map " + id);
            try (var work = TemplateWorkspace.open(plugin, id, source)) {
                if (system.isPresent()) {
                    var lesson = system.get();
                    rollback =
                            install(
                                    work,
                                    lesson,
                                    TemplateConsumptionMode.NON_CONSUMABLE,
                                    () -> lesson.validate(work.document, work.world));
                } else {
                    var game = new GameActivation(plugin, id, manager.getMapConfig(id.map()));
                    rollback =
                            install(
                                    work,
                                    game,
                                    TemplateConsumptionMode.defaultFor(id.game()),
                                    () -> validate(work, game));
                    if (work.base == 0) {
                        game.live().initializeActiveTemplate(id.game());
                        manager.refreshMapInstances(id.map());
                    }
                }
            }
        } catch (IOException | RuntimeException failure) {
            if (create) {
                try {
                    if (!store.hasPublishedRevision(id)) {
                        if (manager.getMapConfig(id.map()) == null) store.deleteTemplate(id);
                        else if (!manager.deleteArea(id.map()))
                            throw new IOException("Cannot remove new map " + id);
                    }
                } catch (IOException | RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
        plugin.getLogger().info("[MapInstall] DONE " + id + " rollback=" + rollback);
    }

    private void validate(TemplateWorkspace work, GameActivation game) throws IOException {
        game.checkCurrent();
        var flow = studio.flow(id.game());
        if (flow == null) throw new IOException("Missing map preparation flow");
        var editor = TemplateEditorTarget.prepare(work, game);
        var session = new PrepareSession(plugin, id.game(), id.map(), editor, flow);
        try {
            var errors = new ArrayList<>(flow.validate(session));
            if (session.replicasOutdated())
                errors.add(MessageConfig.codeText("admin.command.map-install.replicas"));
            if (!errors.isEmpty())
                throw new IOException(
                        MessageConfig.codeText("admin.command.map-install.invalid", errors));
        } finally {
            flow.onSessionExit(session);
        }
    }

    private interface Validation {
        void check() throws IOException;
    }

    private boolean install(
            TemplateWorkspace work,
            MapTemplateStore.Activation activation,
            TemplateConsumptionMode mode,
            Validation validation)
            throws IOException {
        validation.check();
        var environment = work.world.getEnvironment();
        var worlds = plugin.getWorldManager();
        var clones = worlds.clones();
        Path sealed = clones.flushEditor(work.name, work.world);
        work.world = clones.mount(work.name, environment);
        try {
            work.world.setAutoSave(false);
            TemplateGeometry.regions(sealed);
            validation.check();
        } finally {
            if (!worlds.unloadWorld(work.name, false))
                throw new IOException("Cannot close verification world");
        }
        plugin.getLogger().info("[MapInstall] VERIFIED " + id);
        work.saveDraft(sealed, DraftOrigin.AGENT);
        plugin.getLogger().info("[MapInstall] DRAFT " + id + " based-on=rev_" + work.base);
        if (request.publish()) {
            var published =
                    work.publish(work.snapshot(sealed, true), environment, mode, activation);
            plugin.getLogger().info("[MapInstall] PUBLISHED rev_" + work.base + " " + id);
            return published.previousRevision() > 0;
        }
        int previous = store.readManifest(id).map(MapTemplateManifest::previousRevision).orElse(0);
        return previous > 0 && activation.canRollbackTo(previous);
    }
}
