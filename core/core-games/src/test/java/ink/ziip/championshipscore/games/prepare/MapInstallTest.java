package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.core.world.template.TemplateWorldFixture.ACCEPT;
import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.logging.CCLogManager;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore.DraftOrigin;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.prepare.tntrun.TNTRunPrepareFlow;
import ink.ziip.championshipscore.games.riptiderush.RiptideRushManager;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapInstallRequest;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;

import java.nio.file.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.logging.Logger;

class MapInstallTest extends TemplateEditorFixture {
    private PrepareSessionManager studio;
    private DragonEggCarnivalConfig live;
    private Path incoming;
    private final Path regionFile = Path.of("region/r.0.0.mca");

    private MapTemplateStore publishedMap() throws Exception {
        return publishedMap(false);
    }

    private MapTemplateStore publishedMap(boolean dirty) throws Exception {
        live = setup(GameTypeEnum.DragonEggCarnival, DragonEggCarnivalConfig::new);
        var store = plugin.getWorldManager().templates();
        live.setTimer(135);
        live.setAreaPos1(new org.bukkit.util.Vector(-110, 0, -110));
        live.setAreaPos2(new org.bukkit.util.Vector(110, 150, 110));
        live.setSpectatorSpawnPoint(new Location(null, 4, 66, 0));
        assertTrue(live.markPreparePublished());
        if (dirty) assertTrue(live.markPrepareDirty());
        var file = live.configFile();
        var world = Files.createDirectories(data.resolve("source/region")).getParent();
        writeRegion(world.resolve(regionFile), "published");
        var assets = Files.createDirectories(data.resolve("assets"));
        Files.writeString(assets.resolve("item"), "published");
        store.publishRevision(
                id,
                world,
                file,
                assets,
                TemplateConsumptionMode.defaultFor(id.game()),
                World.Environment.THE_END,
                0,
                0,
                null,
                ACCEPT);
        live.initializeActiveTemplate(id.game());
        studio = new PrepareSessionManager(plugin);
        set(studio, "flows", Map.of(id.game(), new DragonEggCarnivalPrepareFlow()));
        prepareIncoming();
        Files.copy(live.configFile(), incoming.resolve("map.yml"));
        return store;
    }

    private void prepareIncoming() throws Exception {
        incoming = Files.createDirectories(plugin.paths().incomingDir().resolve("build"));
        Files.createDirectories(incoming.resolve("world/region"));
        writeRegion(incoming.resolve("world").resolve(regionFile), "incoming");
    }

    private String install(String source, boolean publish, boolean replace) throws Exception {
        var console = mock(org.bukkit.command.ConsoleCommandSender.class);
        when(console.hasPermission("cc.admin")).thenReturn(true);
        studio.installMap(console, new MapInstallRequest(id, source, publish, replace));
        assertFalse(studio.hasActiveSessions());
        assertTrue(mounted.isEmpty());
        assertFalse(
                Files.exists(plugin.getWorldManager().getWorldFolder(id.editWorldName()).toPath()));
        try (var paths = Files.newDirectoryStream(plugin.paths().stateDir(), ".edit-*")) {
            assertFalse(paths.iterator().hasNext());
        }
        var result = ArgumentCaptor.forClass(String.class);
        verify(console).sendMessage(result.capture());
        String text = result.getValue();
        assertTrue(text.contains(id.gameSlug() + "/" + id.map()), text);
        return text;
    }

    @Test
    void lessonRequiresPublicationAndValidBoundsAndCanBeUpdatedAndRolledBack() throws Exception {
        setupServer(MapTemplateId.RIPTIDE_INTRODUCTION);
        var store = plugin.getWorldManager().templates();
        var manager = new RiptideRushManager(plugin);
        doReturn(manager).when(plugin.getGameManager()).getAreaManager(id.game());
        studio = new PrepareSessionManager(plugin);
        prepareIncoming();
        var lesson = manager.getIntroduction();
        Path file = incoming.resolve("map.yml");
        String valid =
                """
                dont-edit-this: {version: 2}
                enabled: true
                spawn: {x: 0.5, y: 70, z: 0.5, yaw: 0, pitch: 0}
                bounds:
                  min: {x: -16, y: 65, z: -8}
                  max: {x: 15, y: 80, z: 159}
                """;
        Files.writeString(file, valid);
        install("build", false, false);
        assertFalse(store.exists(id));
        Files.writeString(file, valid.replace("y: 80", "y: 320"));
        assertTrue(install("build", true, false).contains("bounds"));
        assertFalse(store.exists(id));
        assertFalse(lesson.enabled());
        Files.writeString(file, valid);
        install("build", true, false);
        assertTrue(lesson.enabled());
        assertNull(manager.getMapConfig(id.map()));
        assertEquals(
                TemplateConsumptionMode.NON_CONSUMABLE,
                store.readManifest(id).orElseThrow().consumptionMode());
        assertFalse(store.hasDraft(id));
        Files.writeString(file, valid.replace("enabled: true", "enabled: false"));
        install("build", true, false);
        assertFalse(lesson.enabled());
        assertEquals(1, store.readManifest(id).orElseThrow().previousRevision());
        studio.rollback(mock(org.bukkit.command.CommandSender.class), id.game(), id.map());
        assertTrue(lesson.enabled());
        assertEquals(1, store.readManifest(id).orElseThrow().currentRevision());
        assertEquals(2, store.readManifest(id).orElseThrow().previousRevision());
        studio.rollback(mock(org.bukkit.command.CommandSender.class), id.game(), id.map());
        assertFalse(lesson.enabled());
        assertEquals(2, store.readManifest(id).orElseThrow().currentRevision());
        studio.rollback(mock(org.bukkit.command.CommandSender.class), id.game(), id.map());
        store.saveDraft(id, incoming.resolve("world"), file, null, 1, DraftOrigin.AGENT);
        var restarted = new RiptideRushManager(plugin);
        restarted.load();
        assertTrue(restarted.getIntroduction().enabled());
    }

    @Test
    void missingAndInvalidLessonsUseChatAndLogOncePerLoad() throws Exception {
        setupServer(MapTemplateId.RIPTIDE_INTRODUCTION);
        var logger = mock(Logger.class);
        set(plugin, "logger", logger);
        var manager = new RiptideRushManager(plugin);
        manager.load();
        assertFalse(manager.getIntroduction().enabled());
        verify(logger).info(contains("riptiderush/_introduction"));
        var world = Files.createDirectories(data.resolve("lesson/region")).getParent();
        writeRegion(world.resolve(regionFile), "lesson");
        var config =
                Files.writeString(
                        data.resolve("map.yml"), "dont-edit-this: {version: 2}\nenabled: broken\n");
        plugin.getWorldManager()
                .templates()
                .publishRevision(
                        id,
                        world,
                        config,
                        null,
                        TemplateConsumptionMode.NON_CONSUMABLE,
                        World.Environment.NORMAL,
                        0,
                        0,
                        null,
                        ACCEPT);
        manager.load();
        assertFalse(manager.getIntroduction().enabled());
        verify(logger)
                .severe(
                        argThat(
                                (String error) ->
                                        error.contains("riptiderush/_introduction")
                                                && error.contains("enabled")
                                                && error.contains("spawn")
                                                && error.contains("bounds")
                                                && !error.contains("bounds.")));
    }

    @Test
    void installerProtectsHumanDraftAndReplacesAgentDraft() throws Exception {
        var store = publishedMap();
        try (var editor = open(live)) {
            editor.config().setTimer(100);
            Files.writeString(editor.config().mapAssetsDir().toPath().resolve("item"), "human");
            editor.saveDraft();
        }
        var draft = store.draftDir(id);
        Path human = Files.readSymbolicLink(draft);
        var meta = store.draftMetadata(id).orElseThrow();
        var log = mock(Logger.class);
        set(plugin, "logger", log);
        String saved =
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(meta.savedAt()));
        String reason = MessageConfig.codeText("admin.command.map-install.human-draft", 1, saved);
        assertEquals(
                MessageConfig.codeText(
                        "admin.command.map-install.refused", "decarnival/Arena", reason),
                install("build", true, false));
        verify(log).info("[MapInstall] FAILED decarnival/Arena " + reason);
        verify(log, never()).log(any(), anyString(), any(Throwable.class));
        assertEquals(human, Files.readSymbolicLink(draft));
        assertEquals(1, live.getPrepareRevision());
        assertEquals(
                MessageConfig.codeText(
                        "admin.command.map-install.draft",
                        "decarnival/Arena",
                        1,
                        MessageConfig.codeText("admin.command.map-install.no-rollback")),
                install("build", false, true));
        assertDraftRevision(1);
        assertEquals(DraftOrigin.AGENT, store.draftMetadata(id).orElseThrow().origin());
        assertEquals(135, MapTemplateStore.readYaml(store.draftConfigFile(id)).getInt("timer"));
        assertFalse(Files.exists(store.draftAssetsDir(id)));
        assertEquals("incoming", readRegion(draft.resolve("world").resolve(regionFile)));
        assertEquals("published", readRegion(store.currentWorldDir(id).resolve(regionFile)));

        var yaml = MapTemplateStore.readYaml(live.configFile());
        yaml.set("timer", 160);
        yaml.save(incoming.resolve("map.yml").toFile());
        var asset = Files.createDirectory(incoming.resolve("assets")).resolve("item");
        Files.writeString(asset, "replacement");
        install("build", false, false);
        assertEquals(DraftOrigin.AGENT, store.draftMetadata(id).orElseThrow().origin());
        try (var editor = open(live)) {
            assertEquals(160, editor.config().getTimer());
            assertEquals(
                    "replacement",
                    Files.readString(editor.config().mapAssetsDir().toPath().resolve("item")));
            editor.saveDraft();
        }
        assertEquals(DraftOrigin.HUMAN, store.draftMetadata(id).orElseThrow().origin());
        assertEquals(
                MessageConfig.codeText(
                        "admin.command.map-install.published",
                        "decarnival/Arena",
                        2,
                        MessageConfig.codeText("admin.command.map-install.rollback", 1)),
                install("build", true, true));
        assertFalse(store.hasDraft(id));
        assertEquals(160, live.getTimer());
        assertEquals(1, store.readManifest(id).orElseThrow().previousRevision());
        assertEquals("incoming", readRegion(incoming.resolve("world").resolve(regionFile)));
        assertTrue(
                MapTemplateStore.readYaml(incoming.resolve("map.yml"))
                        .getBoolean("prepare.published"));
        verify(log).info("[MapInstall] PUBLISHED rev_2 decarnival/Arena");
        verify(log).info("[MapInstall] DONE decarnival/Arena rollback=true");
        assertEquals("replacement", Files.readString(asset));
        studio.rollback(mock(org.bukkit.command.CommandSender.class), id.game(), id.map());
        assertEquals(135, live.getTimer());
        assertEquals(1, live.getPrepareRevision());
        assertEquals(2, store.readManifest(id).orElseThrow().previousRevision());
        assertEquals(
                MessageConfig.codeText(
                        "admin.command.map-install.draft",
                        "decarnival/Arena",
                        1,
                        MessageConfig.codeText("admin.command.map-install.rollback", 2)),
                install("build", false, false));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void failedValidationLeavesOriginalDraftAndRevision(boolean disk) throws Exception {
        var store = publishedMap();
        store.saveDraft(
                id, store.currentWorldDir(id), live.configFile(), null, 1, DraftOrigin.HUMAN);
        Path original = Files.readSymbolicLink(store.draftDir(id));
        var flow = spy(new DragonEggCarnivalPrepareFlow());
        var checked = new ArrayList<World>();
        doAnswer(
                        call -> {
                            checked.add(mounted.get(id.editWorldName()));
                            assertTrue(studio.hasActiveSessions());
                            return disk && checked.size() == 1
                                    ? call.callRealMethod()
                                    : List.of("invalid");
                        })
                .when(flow)
                .validate(any());
        set(studio, "flows", Map.of(id.game(), flow));
        var log = mock(Logger.class);
        set(plugin, "logger", log);
        String result = install("build", true, true);
        assertTrue(result.contains("invalid"), result);
        verify(log).info(startsWith("[MapInstall] FAILED decarnival/Arena "));
        verify(log, never()).log(any(), anyString(), any(Throwable.class));
        assertEquals(disk ? 2 : 1, checked.size());
        if (disk) assertNotSame(checked.getFirst(), checked.getLast());
        assertEquals(original, Files.readSymbolicLink(store.draftDir(id)));
        assertEquals(1, store.readManifest(id).orElseThrow().currentRevision());
    }

    @Test
    void activationFailureKeepsVerifiedAgentDraftAndOldRevision() throws Exception {
        var store = publishedMap();
        rejectActivation = true;
        try (var files = CCLogManager.install(plugin)) {
            assertNotNull(files);
            set(plugin, "logManager", files);
            assertEquals(
                    MessageConfig.codeText("admin.command.map-install.failed", "decarnival/Arena"),
                    install("build", true, false));
        }
        verifyNoInteractions(consoleLog);
        String log = Files.readString(plugin.paths().logFile());
        assertTrue(log.contains("[MapInstall] FAILED decarnival/Arena"), log);
        assertTrue(log.contains("IllegalStateException: Activation rejected"), log);
        assertFalse(rejectActivation);
        assertEquals(DraftOrigin.AGENT, store.draftMetadata(id).orElseThrow().origin());
        assertDraftRevision(1);
        assertEquals(
                "incoming", readRegion(store.draftDir(id).resolve("world").resolve(regionFile)));
        assertEquals(1, store.readManifest(id).orElseThrow().currentRevision());
        assertEquals(1, live.getPrepareRevision());
        assertFalse(Files.exists(store.revisionDir(id, 2)));
    }

    @Test
    void occupiedStudioOrWorldUpgradePreventsInstallation() throws Exception {
        var store = publishedMap();
        var locks = new HashMap<String, UUID>();
        locks.put("other", UUID.randomUUID());
        set(studio, "mapLocks", locks);
        var console = mock(org.bukkit.command.ConsoleCommandSender.class);
        when(console.hasPermission("cc.admin")).thenReturn(true);
        studio.installMap(console, new MapInstallRequest(id, "build", true, false));
        assertTrue(locks.containsKey("other"));
        locks.clear();
        set(
                studio,
                "upgrade",
                mock(ink.ziip.championshipscore.core.world.template.TemplateWorldUpgrade.class));
        install("build", true, false);
        assertFalse(store.hasDraft(id));
        assertEquals(0, saves);
        assertEquals(1, store.readManifest(id).orElseThrow().currentRevision());
    }

    @Test
    void onlinePlayersAndLinkedInputsPreventMounting() throws Exception {
        var store = publishedMap();
        idle = false;
        assertTrue(
                install("build", true, false)
                        .contains(MessageConfig.codeText("admin.command.map-install.busy")));
        idle = true;
        online.add(mock(Player.class));
        install("build", true, false);
        online.clear();
        Files.createSymbolicLink(incoming.resolve("world/link"), data.resolve("source"));
        install("build", true, false);
        Files.delete(incoming.resolve("world/link"));
        Files.createSymbolicLink(plugin.paths().incomingDir().resolve("alias"), incoming);
        install("alias", true, false);
        assertFalse(store.hasDraft(id));
        assertEquals(0, saves);
        assertEquals(1, store.readManifest(id).orElseThrow().currentRevision());
    }

    @Test
    void malformedInputReportsOneRefusalWithoutAConsoleEchoOrStackTrace() throws Exception {
        var store = publishedMap();
        try (var files = CCLogManager.install(plugin)) {
            assertNotNull(files);
            set(plugin, "logManager", files);
            var file = incoming.resolve("map.yml");
            Files.writeString(file, "name: Arena\nbroken: ]\n");
            String syntax = install("build", true, false);
            assertTrue(syntax.contains("map.yml") && syntax.contains("line 2"), syntax);
            var yaml = MapTemplateStore.readYaml(live.configFile());
            yaml.set("timer", "invalid");
            yaml.save(file.toFile());
            String field = install("build", true, false);
            assertTrue(field.contains("map.yml") && field.contains("timer"), field);
            Files.delete(incoming.resolve("world").resolve(regionFile));
            assertTrue(install("build", true, false).contains("world/"));
        }
        verifyNoInteractions(consoleLog);
        String log = Files.readString(plugin.paths().logFile());
        assertEquals(
                3,
                log.lines()
                        .filter(line -> line.contains("[MapInstall] FAILED decarnival/Arena"))
                        .count(),
                log);
        assertFalse(log.contains("Exception"), log);
        assertFalse(store.hasDraft(id));
        assertEquals(0, saves);
    }

    @Test
    void existingMapAlsoRequiresCompleteInput() throws Exception {
        var store = publishedMap();
        assertTrue(
                install("absent", true, false)
                        .contains(
                                MessageConfig.codeText(
                                        "admin.command.map-install.folder", "absent")));
        Files.delete(incoming.resolve("map.yml"));
        install("build", true, false);
        var configOnly = Files.createDirectory(plugin.paths().incomingDir().resolve("config"));
        Files.copy(live.configFile(), configOnly.resolve("map.yml"));
        install("config", true, false);
        assertEquals(1, store.readManifest(id).orElseThrow().currentRevision());
        assertFalse(store.hasDraft(id));
        assertEquals(0, saves);
    }

    @Test
    void newMapCanBeSavedThenPublished() throws Exception {
        var store = publishedMap();
        id = new MapTemplateId(id.game(), "Fresh");
        assertEquals(
                MessageConfig.codeText(
                        "admin.command.map-install.new-draft",
                        "decarnival/Fresh",
                        MessageConfig.codeText("admin.command.map-install.no-rollback")),
                install("build", false, false));
        assertDraftRevision(0);
        var registered = definitions.get(id.map());
        assertNotNull(registered);
        assertEquals(id.map(), registered.getAreaName());
        assertEquals(135, registered.getTimer());
        assertFalse(registered.isPrepareReady());
        assertEquals(DraftOrigin.AGENT, store.draftMetadata(id).orElseThrow().origin());
        assertEquals(
                MessageConfig.codeText(
                        "admin.command.map-install.published",
                        "decarnival/Fresh",
                        1,
                        MessageConfig.codeText("admin.command.map-install.no-rollback")),
                install("build", true, false));
        assertTrue(registered.isPrepareReady());
        assertEquals(1, registered.getPrepareRevision());
        assertFalse(store.hasDraft(id));
        assertEquals(0, store.readManifest(id).orElseThrow().previousRevision());
        assertEquals(
                "Arena", MapTemplateStore.readYaml(incoming.resolve("map.yml")).getString("name"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void failedFirstInstallRemovesRegistrationAndCanBeRetried(boolean failPublication)
            throws Exception {
        var store = publishedMap();
        id = new MapTemplateId(id.game(), "Fresh");
        var yaml = MapTemplateStore.readYaml(live.configFile());
        if (failPublication) rejectActivation = true;
        else yaml.set("spawns.spectator", null);
        yaml.save(incoming.resolve("map.yml").toFile());
        install("build", true, false);
        assertFalse(rejectActivation);
        assertFalse(store.exists(id));
        assertFalse(definitions.containsKey(id.map()));
        Files.copy(
                live.configFile(),
                incoming.resolve("map.yml"),
                StandardCopyOption.REPLACE_EXISTING);
        install("build", true, false);
        assertTrue(definitions.get(id.map()).isPrepareReady());
        assertEquals(1, store.readManifest(id).orElseThrow().currentRevision());
        assertFalse(store.hasDraft(id));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void publicationChecksTheStoredRevisionWithAFreshConfig(boolean installer) throws Exception {
        var store = publishedMap(true);
        live.acceptPublication(1, System.currentTimeMillis());
        assertTrue(live.isPrepareReady());
        if (installer) install("build", true, false);
        else
            try (var editor = open(live)) {
                assertEquals(2, editor.publish(mock(StudioVerification.class), true));
            }
        var current = store.readManifest(id).orElseThrow();
        assertEquals(2, current.currentRevision());
        assertEquals(0, current.previousRevision());
        assertEquals(
                0,
                MapTemplateStore.readYaml(store.revisionDir(id, 2).resolve("revision.yml"))
                        .getInt("previous-revision", -1));
        assertFalse(Files.exists(store.revisionDir(id, 1)));
        var sender = mock(org.bukkit.command.CommandSender.class);
        studio.rollback(sender, id.game(), id.map());
        verify(sender)
                .sendMessage(
                        CoreMessages.formatAdminError(
                                MessageConfig.codeText("studio.template.no-previous")));
        assertEquals(current, store.readManifest(id).orElseThrow());
    }

    @Test
    void oldPublishedMapWithoutRequiredGameSettingsCannotBeRestored() throws Exception {
        var map = setup(GameTypeEnum.TNTRun, TNTRunConfig::new);
        var store = plugin.getWorldManager().templates();
        map.setAreaPos1(new org.bukkit.util.Vector(0, 64, 0));
        map.setAreaPos2(new org.bukkit.util.Vector(8, 72, 8));
        map.prepareCopyGrid(new org.bukkit.util.Vector(9, 9, 9));
        map.setCopies(1);
        map.setCopySpawn(new Location(null, 2, 66, 2));
        map.setSpectatorSpawnPoint(new Location(null, 4, 70, 0));
        assertTrue(map.markPrepareWorldBuilt());
        assertTrue(map.markPreparePublished());
        var world = Files.createDirectories(data.resolve("source/region")).getParent();
        writeRegion(world.resolve(regionFile), "terrain");
        // Simulate a previous plugin accepting both files, including one without a height policy.
        var yaml = MapTemplateStore.readYaml(map.configFile());
        var file = data.resolve("map.yml");
        for (int revision = 1; revision <= 2; revision++) {
            yaml.set("prepare.inherit-elimination-y", revision == 1 ? null : true);
            yaml.set("prepare.revision", revision);
            yaml.save(file.toFile());
            store.publishRevision(
                    id,
                    world,
                    file,
                    null,
                    TemplateConsumptionMode.defaultFor(id.game()),
                    World.Environment.NORMAL,
                    0,
                    0,
                    null,
                    ACCEPT);
        }
        map.initializeActiveTemplate(id.game());
        assertTrue(map.isPrepareReady());
        var old = new TNTRunConfig(plugin, id.map());
        assertTrue(
                old.initializeTemplateConfiguration(
                        store.revisionConfigFile(id, 1), store.revisionAssetsDir(id, 1)));
        assertTrue(old.isPreparePublished());
        assertFalse(old.isPrepareDirty());
        assertFalse(old.isPrepareReady());
        var current = store.readManifest(id).orElseThrow();
        assertEquals(1, current.previousRevision());
        try (var editor = open(map)) {
            var session =
                    new PrepareSession(
                            plugin, id.game(), id.map(), editor, new TNTRunPrepareFlow());
            assertEquals(0, session.playablePrevious(current));
        }
        store.saveDraft(id, world, file, null, 2, DraftOrigin.HUMAN);
        Path draft = Files.readSymbolicLink(store.draftDir(id));
        var sender = mock(org.bukkit.command.CommandSender.class);
        new PrepareSessionManager(plugin).rollback(sender, id.game(), id.map());
        verify(sender)
                .sendMessage(
                        CoreMessages.formatAdminError(
                                MessageConfig.codeText(
                                        "studio.template.rollback-error.unplayable")));
        assertEquals(current, store.readManifest(id).orElseThrow());
        assertEquals(2, map.getPrepareRevision());
        assertEquals(draft, Files.readSymbolicLink(store.draftDir(id)));
        assertTrue(Files.exists(store.revisionDir(id, 1)));
    }

    @Test
    void importsAndClonesOfAgentDraftsAreHumanDrafts() throws Exception {
        var store = publishedMap();
        install("build", false, false);
        var clone = new MapTemplateId(id.game(), "clone");
        TemplateEditorTarget.cloneDraft(
                plugin, plugin.getGameManager().getAreaManager(id.game()), id, clone);
        assertEquals(DraftOrigin.HUMAN, store.draftMetadata(clone).orElseThrow().origin());
        assertEquals(DraftOrigin.AGENT, store.draftMetadata(id).orElseThrow().origin());
        var offline =
                Files.createDirectories(
                        plugin.getWorldManager()
                                .getDimensionsContainer()
                                .toPath()
                                .resolve("offline/region"));
        writeRegion(offline.resolve("r.0.0.mca"), "import");
        studio.importWorld(
                mock(org.bukkit.command.CommandSender.class), id.game(), id.map(), "offline");
        assertEquals(DraftOrigin.HUMAN, store.draftMetadata(id).orElseThrow().origin());
    }
}
