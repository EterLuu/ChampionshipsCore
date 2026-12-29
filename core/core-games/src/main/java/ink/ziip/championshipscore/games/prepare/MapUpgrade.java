package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.Bukkit;

import java.io.IOException;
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

    private void checkSource(CapacityMap map) throws IOException {
        var source = map.source();
        if (revision(store, source) != (map == CapacityMap.TEST_KITCHEN ? map.revision() - 1 : 1)
                || store.nextRevision(map.id()) != map.revision())
            throw new IOException("Unexpected source or next revision");
        if (store.hasDraft(source)) throw new IOException("Unexpected saved draft " + source);
    }

    void edit(CapacityMap map, ArenaSlotManager<?, ?> manager) throws Exception {
        var id = map.id();
        boolean complete = revision(store, id) == map.revision();
        if (complete && store.hasDraft(id)) throw new IOException("New draft exists " + id);
        if (!complete) checkSource(map);
        boolean clone = !complete && map == CapacityMap.SKYWARS_16;
        if (clone && (store.exists(id) || manager.getMapConfig(id.map()) != null))
            throw new IOException("Occupied clone target " + id);
        var editorId = clone && audit ? map.source() : id;
        if (clone && !audit) TemplateEditorTarget.cloneDraft(plugin, manager, map.source(), id);
        try {
            var live = manager.getMapConfig(editorId.map());
            if (live == null) throw new IOException("Missing loaded definition " + editorId);
            try (var editor = TemplateEditorTarget.open(plugin, editorId, live)) {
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
                    log("VERIFY " + id + " " + capacity + " " + detail);
                    if (complete) return;
                    if (!editor.config().saveOptions())
                        throw new IOException("Could not serialize editor");
                    if (map == CapacityMap.TEST_KITCHEN) {
                        var original =
                                TemplateEditorTarget.read(
                                        store.revisionConfigFile(id, map.revision() - 1));
                        var saved = TemplateEditorTarget.read(editor.config().configFile());
                        var requests = original.getConfigurationSection("requests");
                        var serialized = saved.getConfigurationSection("requests");
                        if (requests == null
                                || requests.getKeys(false).isEmpty()
                                || serialized == null
                                || !requests.getKeys(true).equals(serialized.getKeys(true)))
                            throw new IOException("Missing or changed test_kitchen requests");
                        for (String key : requests.getKeys(true))
                            if (!requests.isConfigurationSection(key)
                                    && !java.util.Objects.equals(
                                            requests.get(key), saved.get("requests." + key)))
                                throw new IOException("test_kitchen request changed: " + key);
                    }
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
                    checkSource(map);
                    int published = editor.publishSealed();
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
