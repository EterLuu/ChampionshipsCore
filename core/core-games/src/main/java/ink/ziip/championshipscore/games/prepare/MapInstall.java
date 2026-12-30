package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore.DraftOrigin;
import ink.ziip.championshipscore.core.world.template.TemplateGeometry;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideIntroductionConfig;
import ink.ziip.championshipscore.games.riptiderush.runtime.RiptideIntroduction;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.world.MapInstallRequest;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.configuration.InvalidConfigurationException;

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

    static final class Refusal extends IOException {
        Refusal(String key, Object... arguments) {
            super(MessageConfig.codeText(key, arguments));
        }
    }

    static Refusal busy() {
        return new Refusal("admin.command.map-install.busy");
    }

    String run(ArenaSlotManager<?, ?> manager, Optional<RiptideIntroduction> system)
            throws IOException {
        if (system.isPresent() && !request.publish())
            throw new Refusal("admin.command.map-install.publish-required");
        if (!request.replaceDraft()) {
            var draft = store.draftMetadata(id).orElse(null);
            if (draft != null && draft.origin() == DraftOrigin.HUMAN)
                throw new Refusal(
                        "admin.command.map-install.human-draft",
                        draft.basedOnRevision(),
                        LogText.formatTimestamp(Instant.ofEpochMilli(draft.savedAt())));
        }
        var source = TemplateSource.incoming(plugin.paths().incomingDir(), request);
        boolean create = system.isEmpty() && manager.getMapConfig(id.map()) == null;
        if (create && (!PrepareSessionManager.validName(id.map()) || store.exists(id)))
            throw new Refusal("admin.command.map-install.occupied");
        int revision;
        int previous;
        try {
            if (create && !manager.addArea(id.map(), ""))
                throw new IOException("Cannot register map " + id.mapPath());
            try (var work = TemplateWorkspace.open(plugin, id, source)) {
                if (system.isPresent()) {
                    var lesson = system.get();
                    previous =
                            install(
                                    work,
                                    lesson,
                                    TemplateConsumptionMode.NON_CONSUMABLE,
                                    () -> validateLesson(work));
                } else {
                    var game = new GameActivation(plugin, id, manager.getMapConfig(id.map()));
                    previous =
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
                revision = work.base;
            }
        } catch (IOException | RuntimeException failure) {
            if (create) {
                try {
                    if (!store.hasPublishedRevision(id)) {
                        if (manager.getMapConfig(id.map()) == null) store.deleteTemplate(id);
                        else if (!manager.deleteArea(id.map()))
                            throw new IOException("Cannot remove new map " + id.mapPath());
                    }
                } catch (IOException | RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            if (failure.getCause() instanceof InvalidConfigurationException invalid
                    && failure.getSuppressed().length == 0)
                throw new Refusal("admin.command.map-install.document", invalid.getMessage());
            throw failure;
        }
        plugin.getLogger()
                .info("[MapInstall] DONE " + id.mapPath() + " rollback=" + (previous > 0));
        return result(revision, previous);
    }

    private String result(int revision, int previous) {
        String rollback =
                previous > 0
                        ? MessageConfig.codeText("admin.command.map-install.rollback", previous)
                        : MessageConfig.codeText("admin.command.map-install.no-rollback");
        if (request.publish())
            return MessageConfig.codeText(
                    "admin.command.map-install.published", id.mapPath(), revision, rollback);
        if (revision == 0)
            return MessageConfig.codeText(
                    "admin.command.map-install.new-draft", id.mapPath(), rollback);
        return MessageConfig.codeText(
                "admin.command.map-install.draft", id.mapPath(), revision, rollback);
    }

    private static void validateLesson(TemplateWorkspace work) throws IOException {
        try {
            RiptideIntroductionConfig.read(work.document, work.world);
        } catch (IllegalArgumentException invalid) {
            throw new Refusal("admin.command.map-install.invalid", invalid.getMessage());
        }
    }

    private void validate(TemplateWorkspace work, GameActivation game) throws IOException {
        game.checkCurrent();
        var flow = studio.flow(id.game());
        if (flow == null) throw new IOException("Missing map preparation flow");
        TemplateEditorTarget editor;
        try {
            editor = TemplateEditorTarget.prepare(work, game);
        } catch (IllegalArgumentException invalid) {
            throw new Refusal("admin.command.map-install.document", invalid.getMessage());
        }
        var session = new PrepareSession(plugin, id.game(), id.map(), editor, flow);
        try {
            var errors = new ArrayList<>(flow.validate(session));
            if (session.replicasOutdated())
                errors.add(MessageConfig.codeText("admin.command.map-install.replicas"));
            if (!errors.isEmpty())
                throw new Refusal(
                        "admin.command.map-install.invalid",
                        LegacyText.plainText(String.join(", ", errors)));
        } finally {
            flow.onSessionExit(session);
        }
    }

    private interface Validation {
        void check() throws IOException;
    }

    private int install(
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
        plugin.getLogger().info("[MapInstall] VERIFIED " + id.mapPath());
        work.saveDraft(sealed, DraftOrigin.AGENT);
        plugin.getLogger()
                .info("[MapInstall] DRAFT " + id.mapPath() + " based-on=rev_" + work.base);
        if (request.publish()) {
            var published =
                    work.publish(work.snapshot(sealed, true), environment, mode, activation);
            plugin.getLogger().info("[MapInstall] PUBLISHED rev_" + work.base + " " + id.mapPath());
            return published.previousRevision();
        }
        int previous = store.readManifest(id).map(MapTemplateManifest::previousRevision).orElse(0);
        return previous > 0 && activation.canRollbackTo(previous) ? previous : 0;
    }
}
