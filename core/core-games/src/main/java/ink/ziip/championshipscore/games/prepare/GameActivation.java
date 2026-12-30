package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.world.template.*;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.world.*;

import java.io.IOException;
import java.nio.file.*;

record GameActivation(RuntimePlugin plugin, MapTemplateId id, BaseGameConfig live)
        implements MapTemplateStore.Activation {
    void checkCurrent() throws IOException {
        if (plugin.getGameManager().getAreaManager(id.game()).getMapConfig(id.map()) != live)
            throw new IOException("Superseded editor " + id);
    }

    BaseGameConfig load(Path file, Path assets) throws IOException {
        var config = fresh();
        if (!config.initializeTemplateConfiguration(file, assets))
            throw new IOException("Invalid map document " + file);
        return config;
    }

    @Override
    public boolean canRollbackTo(int revision) {
        var store = plugin.getWorldManager().templates();
        try {
            return Files.isDirectory(store.revisionWorldDir(id, revision))
                    && load(
                                    store.revisionConfigFile(id, revision),
                                    store.revisionAssetsDir(id, revision))
                            .isPrepareReady();
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    @Override
    public void apply(MapTemplateManifest manifest) throws IOException {
        checkCurrent();
        var worlds = plugin.getWorldManager();
        var store = worlds.templates();
        int revision = manifest.currentRevision();
        var manager = plugin.getGameManager().getAreaManager(id.game());
        var runtime = worlds.templateRuntime();
        var previousFile = live.configFile();
        var previousAssets = live.mapAssetsDir().toPath();
        var before = live.captureRuntimeConfiguration();
        var name = live.getAreaName();
        runtime.preserveMountedDefinition(id, live);
        try {
            if (!live.initializeTemplateConfiguration(
                    store.revisionConfigFile(id, revision), store.revisionAssetsDir(id, revision)))
                throw new IOException("Cannot activate template " + id);
            live.setRegistrationName(name);
            manager.refreshMapInstances(id.map());
            runtime.applyPublishedRevision(
                    id,
                    revision,
                    () -> {
                        if (manager.getMapConfig(id.map()) == live)
                            manager.refreshMapInstances(id.map());
                    });
        } catch (IOException | RuntimeException failure) {
            live.restoreTemplateConfiguration(previousFile, previousAssets, before);
            live.setRegistrationName(name);
            manager.refreshMapInstances(id.map());
            throw failure;
        }
    }

    private BaseGameConfig fresh() {
        String name = id.map();
        return switch (id.game()) {
            case AceRace -> new AceRaceConfig(plugin, name);
            case BattleBox -> new BattleBoxConfig(plugin, name);
            case BuildMart -> new BuildMartConfig(plugin, name);
            case CraftingFeast -> new CraftingFeastConfig(plugin, name);
            case DragonEggCarnival -> new DragonEggCarnivalConfig(plugin, name);
            case Dodgebolt -> new DodgeboltConfig(plugin, name);
            case FrostbiteShowdown -> new FrostbiteConfig(plugin, name);
            case FrostHunter -> new FrostHunterConfig(plugin, name);
            case FrostbiteConquest -> new ConquestConfig(plugin, name);
            case HotyCodyDusky -> new HotyCodyDuskyConfig(plugin, name);
            case IAmNotARobot -> new RobotConfig(plugin, name);
            case LaserBox -> new LaserBoxConfig(plugin, name);
            case LaserShowdown -> new LaserShowdownConfig(plugin, name);
            case ParkourTag -> new ParkourTagConfig(plugin, name);
            case ParkourWarrior -> new ParkourWarriorConfig(plugin, name);
            case RiptideRush -> new RiptideRushConfig(plugin, name);
            case SkyWars, SkyBlockle -> new SkyIslandConfig(plugin, id.game(), name);
            case SulfurSoccer -> new SulfurSoccerConfig(plugin, name);
            case TGTTOS -> new TGTTOSConfig(plugin, name);
            case TNTRun -> new TNTRunConfig(plugin, name);
            case Bingo, MineHunt -> throw new IllegalArgumentException("Dynamic world map");
        };
    }
}
