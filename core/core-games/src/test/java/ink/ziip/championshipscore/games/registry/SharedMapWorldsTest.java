package ink.ziip.championshipscore.games.registry;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.acerace.AceRaceManager;
import ink.ziip.championshipscore.games.battlebox.BattleBoxManager;
import ink.ziip.championshipscore.games.buildmart.BuildMartManager;
import ink.ziip.championshipscore.games.parkourtag.ParkourTagManager;
import ink.ziip.championshipscore.games.tgttos.TGTTOSManager;
import ink.ziip.championshipscore.games.tntrun.TNTRunManager;

import org.junit.jupiter.api.Test;

class SharedMapWorldsTest {
    @Test
    void regionBasedGamesAllowSeveralMapsInOnePhysicalWorld() {
        assertTrue(new AceRaceManager(null).supportsSharedMapWorlds());
        assertTrue(new TGTTOSManager(null).supportsSharedMapWorlds());
        assertTrue(new BattleBoxManager(null).supportsSharedMapWorlds());
        assertTrue(new ParkourTagManager(null).supportsSharedMapWorlds());
        assertTrue(new TNTRunManager(null).supportsSharedMapWorlds());
        assertTrue(new BuildMartManager(null).supportsSharedMapWorlds());
        assertEquals("buildmart_area", BuildMartManager.worldNameFor("area"));
    }
}
