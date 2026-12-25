package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.Bukkit;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

/** One disposable editor per tick. No player inventory, brush, teleport or draft save. */
final class MapUpgrade {
    private final PrepareSessionManager studio;
    private final RuntimePlugin plugin;
    private final MapTemplateStore store;
    private final List<CapacityMap> maps;
    private final boolean audit;
    private int index;

    MapUpgrade(PrepareSessionManager studio, List<CapacityMap> maps, boolean audit) {
        this.studio = studio;
        this.plugin = studio.getPlugin();
        this.store = plugin.getWorldManager().templates();
        this.maps = maps;
        this.audit = audit;
    }

    static void status(RuntimePlugin plugin, List<CapacityMap> maps) {
        var store = plugin.getWorldManager().templates();
        for (var map : maps)
            try {
                var id = map.id();
                var manager = plugin.getGameManager().getAreaManager(id.game());
                var config = manager == null ? null : manager.getMapConfig(id.map());
                plugin.getLogger()
                        .info(
                                "[MapUpgrade] STATUS "
                                        + id
                                        + " rev_"
                                        + revision(store, id)
                                        + " draft="
                                        + store.hasDraft(id)
                                        + " target=rev_"
                                        + map.revision()
                                        + " capacity="
                                        + (config == null
                                                ? "unloaded"
                                                : config.formalCapacity(16)));
            } catch (Exception failure) {
                plugin.getLogger()
                        .warning("[MapUpgrade] FAILED " + map + " " + failure.getMessage());
            }
    }

    private static int revision(MapTemplateStore store, MapTemplateId id) throws IOException {
        return store.readManifest(id).map(MapTemplateManifest::currentRevision).orElse(0);
    }

    CapacityMap current() {
        return maps.get(index);
    }

    boolean next() throws Exception {
        var map = current();
        log("START " + map.id() + (audit ? " audit" : " publish"));
        studio.upgradeMap(this, map);
        log("DONE " + map.id());
        return ++index < maps.size();
    }

    private void log(String message) {
        plugin.getLogger().info("[MapUpgrade] " + message);
    }

    // The first test_kitchen attempt passed in memory, but Paper had not flushed 42 fixtures.
    private static final long REJECTED_TEST_KITCHEN = 1798183375002L;

    private boolean checkSource(CapacityMap map) throws IOException {
        var source = map.source();
        if (map == CapacityMap.TEST_KITCHEN && !store.hasDraft(source)) {
            var current = store.readManifest(source).orElseThrow();
            if (current.currentRevision() == 4
                    && current.previousRevision() == 5
                    && store.nextRevision(source) == 6
                    && TemplateEditorTarget.read(
                                            store.revisionDir(source, 5).resolve("revision.yml"))
                                    .getLong("published-at")
                            == REJECTED_TEST_KITCHEN) return true;
            throw new IOException("Missing test_kitchen draft");
        }
        if (revision(store, source) != (map == CapacityMap.TEST_KITCHEN ? 4 : 1)
                || store.nextRevision(map.id()) != map.revision())
            throw new IOException("Unexpected source or next revision");
        if (map == CapacityMap.TEST_KITCHEN) {
            var draft = store.draftGenerationConfigFile(source).getParent();
            if (!draft.getFileName()
                            .toString()
                            .equals(".draft-1bdc7f66-7bb7-4538-8108-e816c6ef4f6e")
                    || !Files.isDirectory(draft.resolve("world"))
                    || TemplateEditorTarget.read(draft.resolve("draft-meta.yml"))
                                    .getInt("based-on-revision")
                            != 4
                    || TemplateEditorTarget.read(draft.resolve("map.yml"))
                                    .getInt("prepare.revision")
                            != 4) throw new IOException("Missing or changed test_kitchen rev_4 draft");
        } else if (store.hasDraft(source))
            throw new IOException("Unexpected saved draft " + source);
        return false;
    }

    void edit(CapacityMap map, ArenaSlotManager<?, ?> manager) throws Exception {
        var id = map.id();
        boolean complete = revision(store, id) == map.revision();
        if (complete && store.hasDraft(id)) throw new IOException("New draft exists " + id);
        boolean recovery = !complete && checkSource(map);
        var recovered =
                recovery ? TemplateEditorTarget.read(store.revisionConfigFile(id, 5)) : null;
        if (recovery) recovered.set("replication.count", 8);
        boolean clone = !complete && map == CapacityMap.SKYWARS_16;
        if (clone && (store.exists(id) || manager.getMapConfig(id.map()) != null))
            throw new IOException("Occupied clone target " + id);
        var editorId = clone && audit ? map.source() : id;
        if (clone && !audit) TemplateEditorTarget.cloneDraft(plugin, manager, map.source(), id);
        try {
            var live = manager.getMapConfig(editorId.map());
            if (live == null) throw new IOException("Missing loaded definition " + editorId);
            try (var editor = TemplateEditorTarget.open(plugin, editorId, live, recovered)) {
                var flow = studio.flow(id.game());
                var session = new PrepareSession(plugin, id.game(), editorId.map(), editor, flow);
                try {
                    var world = Bukkit.getWorld(editor.worldName());
                    if (world == null || !editor.owns(world))
                        throw new IOException("Editor world unavailable");
                    if (!complete) map.apply(session, world);
                    var errors = flow.validate(session);
                    if (!errors.isEmpty() || session.replicasOutdated())
                        throw new IOException("Validation failed " + errors);
                    var capacity = editor.config().formalCapacity(16);
                    if (!capacity.fits(16, 4, 64)) throw new IOException("Capacity " + capacity);
                    String detail = map.verify(editor.config(), world);
                    if (!editor.config().saveOptions())
                        throw new IOException("Could not serialize editor");
                    if (map == CapacityMap.TEST_KITCHEN && !complete) {
                        var original =
                                TemplateEditorTarget.read(
                                        recovery
                                                ? store.revisionConfigFile(id, 5)
                                                : store.draftConfigFile(id));
                        var saved = TemplateEditorTarget.read(editor.config().configFile());
                        var requests = original.getConfigurationSection("requests");
                        if (requests == null || requests.getKeys(false).isEmpty())
                            throw new IOException("Missing requests");
                        for (String key : requests.getKeys(true))
                            if (!requests.isConfigurationSection(key)
                                    && !java.util.Objects.equals(
                                            requests.get(key), saved.get("requests." + key)))
                                throw new IOException("test_kitchen request changed: " + key);
                    }
                    log("VERIFY " + id + " " + capacity + " " + detail);
                    if (complete) return;
                    if (!Boolean.TRUE.equals(flow.publish(session).getNow(false))
                            || !editor.canSaveMap())
                        throw new IOException("Studio snapshot not ready");
                    editor.sealUpgrade(
                            reopened -> {
                                var diskErrors = flow.validate(session);
                                if (!diskErrors.isEmpty()
                                        || !detail.equals(map.verify(editor.config(), reopened)))
                                    throw new IOException(
                                            "Saved world differs from editor " + diskErrors);
                            });
                    log("DISK VERIFIED " + id + " " + detail);
                    if (audit) return;
                    if (recovery != checkSource(map)) throw new IOException("Changed source");
                    int published;
                    if (recovery) {
                        var runtime = plugin.getWorldManager().templateRuntime();
                        if (runtime.activeRevisions(id).contains(5)
                                || runtime.pendingRevision(id).isPresent())
                            throw new IOException("Rejected test_kitchen revision still in use");
                        published =
                                store.retryRolledBackPublication(
                                        id, 5, REJECTED_TEST_KITCHEN, editor::publishSealed);
                    } else published = editor.publishSealed();
                    log("PUBLISHED rev_" + published + " " + id);
                    if (published != map.revision()
                            || revision(store, id) != published
                            || !live.formalCapacity(16).fits(16, 4, 64))
                        throw new IOException("Unexpected activated revision " + published);
                } finally {
                    flow.onSessionExit(session);
                }
            }
        } catch (Exception failure) {
            if (clone && !audit && !store.hasPublishedRevision(id) && !manager.deleteArea(id.map()))
                failure.addSuppressed(new IOException("Unpublished clone remains " + id));
            throw failure;
        }
    }
}
