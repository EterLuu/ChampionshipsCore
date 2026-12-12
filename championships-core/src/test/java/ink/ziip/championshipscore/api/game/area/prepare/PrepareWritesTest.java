package ink.ziip.championshipscore.api.game.area.prepare;

import static ink.ziip.championshipscore.api.game.area.prepare.PrepareWrites.Kind.*;
import static ink.ziip.championshipscore.api.game.area.prepare.PrepareWrites.Result.*;
import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.skyisland.config.SkyIslandConfig;

import org.bukkit.GameMode;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.logging.Logger;

class PrepareWritesTest {
    @TempDir Path directory;
    private final PrepareWrites writes = new PrepareWrites();
    private SkyIslandConfig config;
    private Path file;

    @BeforeEach
    void map() throws Exception {
        var core = allocate(ChampionshipsCore.class);
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        set(core, "logger", logger);
        config = new SkyIslandConfig(core, GameTypeEnum.SkyWars, "first");
        file = directory.resolve("first.yml");
        set(config, "configuration", new YamlConfiguration());
        set(config, "configurationPath", file);
        assertTrue(config.markPrepareDirty());
        assertTrue(config.markPreparePublished());
    }

    @Test
    void interruptedRepublishCannotExposeThePreviousRevisionAsReady() {
        assertTrue(config.isPrepareReady());
        var request = writes.begin(config, PUBLISH);
        assertNotNull(request);
        assertFalse(config.isPrepareReady());
        assertTrue(YamlConfiguration.loadConfiguration(file.toFile()).getBoolean("prepare.dirty"));
        assertEquals(FAILED, writes.complete(request, false));
        assertFalse(config.isPrepareReady());
        assertEquals(1, config.getPrepareRevision());
    }

    @Test
    void editingAnAlreadyDirtyMapDuringPublicationSurvivesTheOldCallback() {
        config.markPrepareDirty();
        var writing = writes.begin(config, PUBLISH);
        assertTrue(writes.busy(config));
        assertNull(writes.begin(config, DRAFT));
        config.setIntroductionGameMode(GameMode.SPECTATOR);
        config.markPrepareDirty();
        assertEquals(SUPERSEDED, writes.complete(writing, true));
        assertFalse(writes.active());
        assertFalse(config.isPrepareReady());
        assertEquals(1, config.getPrepareRevision());
        var stored = YamlConfiguration.loadConfiguration(file.toFile());
        assertTrue(stored.getBoolean("prepare.dirty"));
        assertEquals(1, stored.getInt("prepare.revision"));
        var retry = writes.begin(config, PUBLISH);
        assertEquals(SAVED, writes.complete(retry, true));
        assertEquals(2, config.getPrepareRevision());
        assertTrue(config.isPrepareReady());
        assertFalse(YamlConfiguration.loadConfiguration(file.toFile()).getBoolean("prepare.dirty"));
    }

    @Test
    void duplicatedCompletionCannotAcknowledgeANewRequestForTheSameVersion() {
        var old = writes.begin(config, PUBLISH);
        writes.cancelAll();
        var replacement = writes.begin(config, PUBLISH);
        assertEquals(SUPERSEDED, writes.complete(old, true));
        assertTrue(writes.busy(config));
        assertEquals(SAVED, writes.complete(replacement, true));
        assertEquals(SUPERSEDED, writes.complete(replacement, true));
        assertEquals(2, config.getPrepareRevision());
    }

    @Test
    void theMapCanCommitAfterEditorExitButNeverPromotesADraftOrAFailedSave() throws Exception {
        var draft = writes.begin(config, DRAFT);
        assertEquals(SAVED, writes.complete(draft, true));
        assertTrue(config.isPrepareDirty());
        var writing = writes.begin(config, PUBLISH);
        assertEquals(FAILED, writes.complete(writing, false));
        assertFalse(config.isPrepareReady());
        var offline = writes.begin(config, PUBLISH);
        assertEquals(SAVED, writes.complete(offline, true));
        assertTrue(config.isPrepareReady());
        var current = writes.begin(config, PUBLISH);
        var instant = config.getPreparePublishedAt();
        set(config, "configurationPath", file.resolve("not-a-directory.yml"));
        assertEquals(FAILED, writes.complete(current, true));
        assertTrue(config.isPrepareDirty());
        assertEquals(2, config.getPrepareRevision());
        assertEquals(instant, config.getPreparePublishedAt());
        assertTrue(config.getConfiguration().getBoolean("prepare.dirty"));
        assertFalse(writes.active());
    }

    @Test
    void aNewWorldStampAlsoInvalidatesInFlightPublish() {
        var writing = writes.begin(config, PUBLISH);
        assertTrue(config.markPrepareWorldBuilt());
        assertEquals(SUPERSEDED, writes.complete(writing, true));
        assertTrue(config.isPrepareWorldBuilt());
        assertFalse(config.isPrepareReady());
    }
}
