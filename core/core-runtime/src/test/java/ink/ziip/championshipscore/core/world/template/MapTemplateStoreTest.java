package ink.ziip.championshipscore.core.world.template;

import static ink.ziip.championshipscore.core.world.template.TemplateWorldFixture.ACCEPT;
import static ink.ziip.championshipscore.core.world.template.TemplateWorldFixture.configDraft;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore.DraftOrigin;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.*;

class MapTemplateStoreTest {
    @TempDir Path root;
    final MapTemplateId id = new MapTemplateId(GameTypeEnum.SkyWars, "island");
    MapTemplateStore store;
    Path source, config, assets;

    @BeforeEach
    void setup() throws Exception {
        store = new MapTemplateStore(root);
        source = Files.createDirectory(root.resolve("source"));
        for (String file : List.of("level.dat", "uid.dat", "session.lock"))
            Files.writeString(source.resolve(file), "v1");
        for (String folder :
                List.of("playerdata", "stats", "advancements", "region", "entities", "poi"))
            Files.writeString(
                    Files.createDirectory(source.resolve(folder)).resolve("file"), "original");
        config = Files.writeString(root.resolve("config.yml"), "key: test");
        assets = Files.createDirectory(root.resolve("assets"));
        Files.writeString(assets.resolve("a.schem"), "test");
    }

    MapTemplateManifest publish(int offset) throws Exception {
        return store.publishRevision(
                id,
                source,
                config,
                assets,
                TemplateConsumptionMode.CONSUMABLE,
                World.Environment.NORMAL,
                offset,
                -2,
                new BlockBox(new Vector(-1, 0, -1), new Vector(10, 80, 10)),
                ACCEPT);
    }

    @Test
    void rejectedRollbackDoesNotChangeManifestOrActivate() throws Exception {
        publish(1);
        var current = publish(2);
        var reject =
                new MapTemplateStore.Activation() {
                    public boolean canRollbackTo(int revision) {
                        assertEquals(1, revision);
                        return false;
                    }

                    public void apply(MapTemplateManifest manifest) {
                        fail("must not activate");
                    }
                };
        assertTrue(store.rollbackRevision(id, reject).isEmpty());
        assertEquals(current, store.readManifest(id).orElseThrow());
        assertTrue(Files.exists(store.revisionDir(id, 1)));
    }

    @Test
    void configOnlyDraftIsHumanEvenWithoutMetadata() throws Exception {
        configDraft(store, id, config);
        var draft = store.draftMetadata(id).orElseThrow();
        assertEquals(DraftOrigin.HUMAN, draft.origin());
        assertEquals(0, draft.basedOnRevision());
        assertEquals(
                Files.getLastModifiedTime(store.draftConfigFile(id)).toMillis(), draft.savedAt());
    }

    @Test
    void draftOriginBelongsOnlyToTheSavedGeneration() throws Exception {
        store.saveDraft(id, source, config, assets, 3, DraftOrigin.AGENT);
        var draft = store.draftMetadata(id).orElseThrow();
        assertEquals(DraftOrigin.AGENT, draft.origin());
        assertEquals(3, draft.basedOnRevision());
        assertTrue(draft.savedAt() > 0);
        var file = store.draftDir(id).resolve("draft-meta.yml").toFile();
        assertEquals("agent", YamlConfiguration.loadConfiguration(file).get("source"));
        store.saveDraft(id, source, config, assets, 3, DraftOrigin.HUMAN);
        assertEquals(DraftOrigin.HUMAN, store.draftMetadata(id).orElseThrow().origin());
        assertFalse(YamlConfiguration.loadConfiguration(file).contains("source"));
    }

    @Test
    void rollbackRequiresSnapshotMetadata() throws Exception {
        publish(1);
        var current = publish(2);
        Files.delete(store.revisionDir(id, 1).resolve("revision.yml"));
        assertThrows(IOException.class, () -> store.rollbackRevision(id, ACCEPT));
        assertEquals(current, store.readManifest(id).orElseThrow());
    }

    @Test
    void failedActivationPreservesDraftAndPublishedPointer() throws Exception {
        var original = publish(1);
        store.saveDraft(id, source, config, assets, 1, DraftOrigin.HUMAN);
        assertThrows(
                IOException.class,
                () ->
                        store.publishRevision(
                                id,
                                source,
                                config,
                                assets,
                                TemplateConsumptionMode.CONSUMABLE,
                                World.Environment.NORMAL,
                                2,
                                0,
                                null,
                                new TemplateWorldFixture.TestActivation() {
                                    public void apply(MapTemplateManifest next) throws IOException {
                                        throw new IOException("Rejected installation");
                                    }
                                }));
        assertEquals(original, store.readManifest(id).orElseThrow());
        assertTrue(store.hasDraft(id));
        assertFalse(Files.exists(store.revisionWorldDir(id, 2)));
    }

    @Test
    void publishDraftAndFailureIsolation() throws Exception {
        assertFalse(store.hasPublishedRevision(id));
        store.saveDraft(id, source, null, null, 0, DraftOrigin.HUMAN);
        assertTrue(store.readManifest(id).isEmpty());
        assertEquals(List.of(id), store.listTemplates(id.game()));
        var one = publish(1);
        assertTrue(store.hasPublishedRevision(id));
        assertFalse(store.hasDraft(id));
        assertEquals(1, one.currentRevision());
        assertEquals(0, one.previousRevision());
        Path original = store.currentWorldDir(id);
        assertEquals(root.resolve("templates/skywars/island/revisions/rev_1/world"), original);
        for (String excluded :
                List.of("playerdata", "stats", "advancements", "uid.dat", "session.lock"))
            assertFalse(Files.exists(original.resolve(excluded)));
        for (String folder : List.of("region", "entities", "poi"))
            assertTrue(Files.exists(original.resolve(folder + "/file")));
        assertEquals("key: test", Files.readString(store.revisionConfigFile(id, 1)));
        assertEquals("test", Files.readString(store.revisionAssetsDir(id, 1).resolve("a.schem")));
        store.saveDraft(id, source, config, assets, 1, DraftOrigin.HUMAN);
        Files.writeString(source.resolve("level.dat"), "v2");
        store.saveDraft(id, source, config, assets, 1, DraftOrigin.HUMAN);
        Path draft = new MapTemplateStore(root).draftDir(id);
        var meta = YamlConfiguration.loadConfiguration(draft.resolve("draft-meta.yml").toFile());
        assertEquals(1, meta.getInt("based-on-revision"));
        assertTrue(meta.getLong("saved-at") > 0);
        assertEquals("v2", Files.readString(draft.resolve("world/level.dat")));
        Files.delete(config);
        assertThrows(
                IOException.class,
                () -> store.saveDraft(id, source, config, null, 1, DraftOrigin.HUMAN));
        assertThrows(IOException.class, () -> publish(2));
        assertTrue(store.hasDraft(id));
        assertEquals(one, store.readManifest(id).orElseThrow());
        assertEquals("v1", Files.readString(original.resolve("level.dat")));
        assertTrue(store.discardDraft(id));
        assertFalse(store.discardDraft(id));
        assertFalse(Files.exists(store.revisionWorldDir(id, 2)));
        assertEquals(original, store.currentWorldDir(id));
    }

    @Test
    void reversibleRollbackRenameAndPrune() throws Exception {
        assertTrue(store.rollbackRevision(id, ACCEPT).isEmpty());
        var one = publish(1);
        assertTrue(store.rollbackRevision(id, ACCEPT).isEmpty());
        var two = publish(2);
        assertEquals(1, two.previousRevision());
        assertEquals(2, two.currentRevision());
        var rolled = store.rollbackRevision(id, ACCEPT).orElseThrow();
        assertEquals(1, rolled.currentRevision());
        assertEquals(2, rolled.previousRevision());
        assertEquals(one.baseRegionX(), rolled.baseRegionX());
        assertEquals(two, store.rollbackRevision(id, ACCEPT).orElseThrow());
        store.rollbackRevision(id, ACCEPT);
        assertEquals(3, publish(3).currentRevision());
        publish(4);
        var revisions = store.currentWorldDir(id).getParent().getParent();
        Files.createSymbolicLink(revisions.resolve("rev_99"), source);
        store.pruneUnreferencedRevisions(id, Set.of(1));
        assertTrue(Files.isDirectory(store.revisionWorldDir(id, 1)));
        assertFalse(Files.exists(store.revisionWorldDir(id, 2)));
        assertTrue(Files.exists(source.resolve("level.dat")));
        assertTrue(Files.exists(store.revisionWorldDir(id, 3)));
        assertTrue(Files.exists(store.revisionWorldDir(id, 4)));
        var renamed = new MapTemplateId(id.game(), "new");
        store.saveDraft(id, source, null, null, 4, DraftOrigin.HUMAN);
        assertTrue(store.renameTemplate(id, renamed));
        assertFalse(store.renameTemplate(id, renamed));
        assertTrue(store.hasDraft(renamed));
        assertEquals(List.of(renamed), store.listTemplates(id.game()));
        assertEquals("new", store.readManifest(renamed).orElseThrow().map());
        assertEquals("new", store.rollbackRevision(renamed, ACCEPT).orElseThrow().map());
        assertTrue(store.readManifest(id).isEmpty());
    }

    @Test
    void onlyDefinitionsWithMapDocumentsAreListedAndPublishedAssetsStayPaired() throws Exception {
        var system = MapTemplateId.system(id.game(), "_introduction");
        var other = new MapTemplateId(id.game(), "other");
        configDraft(store, system, config);
        store.saveDraft(other, source, null, null, 0, DraftOrigin.HUMAN);
        assertEquals(List.of(), store.listMaps(id.game()));
        configDraft(store, id, config);
        assertTrue(store.hasDraft(id));
        assertEquals(List.of(id.map()), store.listMaps(id.game()));
        assertEquals(store.draftConfigFile(id), store.activeConfigFile(id));
        assertFalse(Files.exists(store.draftAssetsDir(id)));
        store.saveDraft(id, source, config, assets, 0, DraftOrigin.HUMAN);
        assertEquals(store.draftAssetsDir(id), store.activeDefinition(id).assetsDir());
        publish(1);
        configDraft(store, id, Files.writeString(config, "key: draft"));
        var active = store.activeDefinition(id);
        assertEquals(store.revisionConfigFile(id, 1), active.configFile());
        assertEquals(store.revisionAssetsDir(id, 1), active.assetsDir());
        assertEquals("key: test", Files.readString(active.configFile()));
        assertFalse(store.renameTemplate(id, other));
        var moved = new MapTemplateId(id.game(), "moved");
        assertTrue(store.renameTemplate(id, moved));
        assertTrue(store.wasRenamed(moved));
        assertEquals(List.of("moved"), store.listMaps(id.game()));
        assertEquals("key: draft", Files.readString(store.draftConfigFile(moved)));
        assertEquals(
                "test",
                Files.readString(store.activeDefinition(moved).assetsDir().resolve("a.schem")));
        assertTrue(store.deleteTemplate(moved));
        assertFalse(store.deleteTemplate(moved));
        assertTrue(store.exists(system));
        assertTrue(store.exists(other));
    }

    @Test
    void refusesLinksOutOfTemplateStore() throws Exception {
        Files.createDirectories(root.resolve("templates"));
        Files.createSymbolicLink(root.resolve("templates/skywars"), source);
        assertThrows(IOException.class, () -> store.deleteTemplate(id));
        assertThrows(IOException.class, () -> configDraft(store, id, config));
        assertTrue(Files.exists(source.resolve("level.dat")));
    }

    @Test
    void missingPublishedDocumentNeverExposesAnUnpublishedDraft() throws Exception {
        publish(0);
        configDraft(store, id, config);
        Files.delete(store.revisionConfigFile(id, 1));
        var active = store.activeDefinition(id);
        assertEquals(store.revisionConfigFile(id, 1), active.configFile());
        assertEquals(store.revisionAssetsDir(id, 1), active.assetsDir());
        assertEquals(List.of(), store.listMaps(id.game()));
        assertTrue(store.hasDraft(id));
    }

    @Test
    void gridRejectsLinkedDimensionBeforeReadingItsRegions() throws Exception {
        for (var dimension : List.of("DIM1", "DIM-1")) {
            Path world = Files.createDirectory(root.resolve("linked" + dimension));
            Files.createSymbolicLink(world.resolve(dimension), source);
            assertThrows(IOException.class, () -> TemplateGeometry.dimensionRoot(world));
        }
    }

    @Test
    void failedRollbackDoesNotExposeTentativeRevisionToOtherReaders() throws Exception {
        publish(1);
        var current = publish(2);
        var reader =
                new java.util.concurrent.FutureTask<>(() -> store.readManifest(id).orElseThrow());
        assertThrows(
                IOException.class,
                () ->
                        store.rollbackRevision(
                                id,
                                new TemplateWorldFixture.TestActivation() {
                                    public void apply(MapTemplateManifest restored)
                                            throws IOException {
                                        assertEquals(1, restored.currentRevision());
                                        Thread.startVirtualThread(reader);
                                        assertThrows(
                                                java.util.concurrent.TimeoutException.class,
                                                () ->
                                                        reader.get(
                                                                100,
                                                                java.util.concurrent.TimeUnit
                                                                        .MILLISECONDS));
                                        throw new IOException("Rejected rollback");
                                    }
                                }));
        assertEquals(current, reader.get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(current, store.readManifest(id).orElseThrow());
    }

    @Test
    void draftCleanupCannotUndoAnActivatedRevision() throws Exception {
        var draft = store.draftDir(id);
        var result =
                store.publishRevision(
                        id,
                        source,
                        config,
                        assets,
                        TemplateConsumptionMode.CONSUMABLE,
                        World.Environment.NORMAL,
                        0,
                        0,
                        null,
                        new TemplateWorldFixture.TestActivation() {
                            public void apply(MapTemplateManifest live) throws IOException {
                                Files.createSymbolicLink(draft, Path.of("invalid-draft"));
                            }
                        });
        assertEquals(result, store.readManifest(id).orElseThrow());
        assertTrue(Files.isSymbolicLink(draft));
    }
}
