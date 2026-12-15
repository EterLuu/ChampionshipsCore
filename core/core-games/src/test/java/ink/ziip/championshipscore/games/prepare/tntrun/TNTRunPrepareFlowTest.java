package ink.ziip.championshipscore.games.prepare.tntrun;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

class TNTRunPrepareFlowTest {
    @Test
    void editorRequiresAnExplicitHeightWithoutASeparateBoundarySelection(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {

        TestPlugin plugin = allocate(TestPlugin.class);
        ink.ziip.championshipscore.support.TestObjects.set(plugin, "dataFolder", root.toFile());
        TNTRunConfig config = new TNTRunConfig(plugin, "test");
        SetupTarget target =
                (SetupTarget)
                        Proxy.newProxyInstance(
                                SetupTarget.class.getClassLoader(),
                                new Class<?>[] {SetupTarget.class},
                                (proxy, method, args) ->
                                        switch (method.getName()) {
                                            case "plugin" -> plugin;
                                            case "config" -> config;
                                            case "name", "worldName" -> "test";
                                            default ->
                                                    throw new UnsupportedOperationException(
                                                            method.getName());
                                        });
        PrepareSession session =
                new PrepareSession(
                        plugin, GameTypeEnum.TNTRun, "test", target, new TNTRunPrepareFlow());
        assertEquals(session.totalSteps(), session.configTotal());
        assertNull(session.step("copy_zero_bounds"));
        assertFalse(
                session.getSteps().stream()
                        .anyMatch(step -> step.captureType() == StepCaptureType.WE_SELECTION));
        assertEquals(StepCaptureType.SCHEMATIC, session.step("schematic").captureType());
        var height = session.step("elimination_height");
        assertNotNull(height);
        assertEquals(StepCaptureType.SELECT, height.captureType());
        assertFalse(height.isSet(session));
        config.setEliminationY(-64.5);
        assertTrue(height.isSet(session));
    }
}
