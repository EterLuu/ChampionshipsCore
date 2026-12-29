package ink.ziip.championshipscore.games.registry;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.games.acerace.AceRaceManager;
import ink.ziip.championshipscore.games.battlebox.BattleBoxManager;
import ink.ziip.championshipscore.games.bingo.BingoManager;
import ink.ziip.championshipscore.games.buildmart.BuildMartManager;
import ink.ziip.championshipscore.games.craftingfeast.CraftingFeastManager;
import ink.ziip.championshipscore.games.decarnival.DragonEggCarnivalManager;
import ink.ziip.championshipscore.games.dodgebolt.DodgeboltManager;
import ink.ziip.championshipscore.games.frostbite.FrostbiteManager;
import ink.ziip.championshipscore.games.frostbiteconquest.ConquestManager;
import ink.ziip.championshipscore.games.frosthunter.FrostHunterManager;
import ink.ziip.championshipscore.games.hotycodydusky.HotyCodyDuskyManager;
import ink.ziip.championshipscore.games.iamnotarobot.RobotManager;
import ink.ziip.championshipscore.games.laserbox.LaserBoxManager;
import ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager;
import ink.ziip.championshipscore.games.parkourtag.ParkourTagManager;
import ink.ziip.championshipscore.games.parkourwarrior.ParkourWarriorManager;
import ink.ziip.championshipscore.games.riptiderush.RiptideRushManager;
import ink.ziip.championshipscore.games.skyisland.SkyIslandManager;
import ink.ziip.championshipscore.games.sulfursoccer.SulfurSoccerManager;
import ink.ziip.championshipscore.games.tgttos.TGTTOSManager;
import ink.ziip.championshipscore.games.tntrun.TNTRunManager;
import ink.ziip.championshipscore.spi.game.GameRegistry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;
import java.util.function.Function;

/** Typed lookup and construction use the same game definition and the same arena manager. */
public final class GameModule<M extends ArenaSlotManager<?, ?>> implements GameRegistry.Key<M> {
    private static final Map<GameTypeEnum, GameModule<?>> ALL = new EnumMap<>(GameTypeEnum.class);
    public static final GameModule<ink.ziip.championshipscore.games.minehunt.MineHuntManager>
            MINEHUNT =
                    new GameModule<>(
                            GameTypeEnum.MineHunt,
                            ink.ziip.championshipscore.games.minehunt.MineHuntManager.class,
                            ink.ziip.championshipscore.games.minehunt.MineHuntManager::new);
    public static final GameModule<BingoManager> BINGO =
            new GameModule<>(GameTypeEnum.Bingo, BingoManager.class, BingoManager::new);
    public static final GameModule<CraftingFeastManager> CRAFTING_FEAST =
            new GameModule<>(
                    GameTypeEnum.CraftingFeast,
                    CraftingFeastManager.class,
                    CraftingFeastManager::new);
    public static final GameModule<BuildMartManager> BUILD_MART =
            new GameModule<>(GameTypeEnum.BuildMart, BuildMartManager.class, BuildMartManager::new);
    public static final GameModule<BattleBoxManager> BATTLE_BOX =
            new GameModule<>(GameTypeEnum.BattleBox, BattleBoxManager.class, BattleBoxManager::new);
    public static final GameModule<ParkourTagManager> PARKOUR_TAG =
            new GameModule<>(
                    GameTypeEnum.ParkourTag, ParkourTagManager.class, ParkourTagManager::new);
    public static final GameModule<SkyIslandManager> SKY_WARS = skyIsland(GameTypeEnum.SkyWars);
    public static final GameModule<SkyIslandManager> SKY_BLOCKLE =
            skyIsland(GameTypeEnum.SkyBlockle);

    private static GameModule<SkyIslandManager> skyIsland(GameTypeEnum game) {
        return new GameModule<>(
                game, SkyIslandManager.class, plugin -> new SkyIslandManager(plugin, game));
    }

    public static final GameModule<TGTTOSManager> TGTTOS =
            new GameModule<>(GameTypeEnum.TGTTOS, TGTTOSManager.class, TGTTOSManager::new);
    public static final GameModule<TNTRunManager> TNT_RUN =
            new GameModule<>(GameTypeEnum.TNTRun, TNTRunManager.class, TNTRunManager::new);
    public static final GameModule<DragonEggCarnivalManager> DRAGON_EGG_CARNIVAL =
            new GameModule<>(
                    GameTypeEnum.DragonEggCarnival,
                    DragonEggCarnivalManager.class,
                    DragonEggCarnivalManager::new);
    public static final GameModule<LaserShowdownManager> LASER_SHOWDOWN =
            new GameModule<>(
                    GameTypeEnum.LaserShowdown,
                    LaserShowdownManager.class,
                    LaserShowdownManager::new);
    public static final GameModule<ParkourWarriorManager> PARKOUR_WARRIOR =
            new GameModule<>(
                    GameTypeEnum.ParkourWarrior,
                    ParkourWarriorManager.class,
                    ParkourWarriorManager::new);
    public static final GameModule<HotyCodyDuskyManager> HOTY_CODY_DUSKY =
            new GameModule<>(
                    GameTypeEnum.HotyCodyDusky,
                    HotyCodyDuskyManager.class,
                    HotyCodyDuskyManager::new);
    public static final GameModule<DodgeboltManager> DODGEBOLT =
            new GameModule<>(GameTypeEnum.Dodgebolt, DodgeboltManager.class, DodgeboltManager::new);
    public static final GameModule<AceRaceManager> ACE_RACE =
            new GameModule<>(GameTypeEnum.AceRace, AceRaceManager.class, AceRaceManager::new);
    public static final GameModule<RiptideRushManager> RIPTIDE_RUSH =
            new GameModule<>(
                    GameTypeEnum.RiptideRush, RiptideRushManager.class, RiptideRushManager::new);
    public static final GameModule<FrostbiteManager> FROSTBITE_SHOWDOWN =
            new GameModule<>(
                    GameTypeEnum.FrostbiteShowdown, FrostbiteManager.class, FrostbiteManager::new);
    public static final GameModule<LaserBoxManager> LASER_BOX =
            new GameModule<>(GameTypeEnum.LaserBox, LaserBoxManager.class, LaserBoxManager::new);
    public static final GameModule<SulfurSoccerManager> SULFUR_SOCCER =
            new GameModule<>(
                    GameTypeEnum.SulfurSoccer, SulfurSoccerManager.class, SulfurSoccerManager::new);
    public static final GameModule<RobotManager> I_AM_NOT_A_ROBOT =
            new GameModule<>(GameTypeEnum.IAmNotARobot, RobotManager.class, RobotManager::new);
    public static final GameModule<FrostHunterManager> FROST_HUNTER =
            new GameModule<>(
                    GameTypeEnum.FrostHunter, FrostHunterManager.class, FrostHunterManager::new);
    public static final GameModule<ConquestManager> FROSTBITE_CONQUEST =
            new GameModule<>(
                    GameTypeEnum.FrostbiteConquest, ConquestManager.class, ConquestManager::new);

    private final GameTypeEnum game;
    private final Class<M> type;
    private final Function<RuntimePlugin, M> factory;

    private GameModule(GameTypeEnum game, Class<M> type, Function<RuntimePlugin, M> factory) {
        this.game = game;
        this.type = type;
        this.factory = factory;
        if (ALL.putIfAbsent(game, this) != null)
            throw new IllegalStateException("Duplicate game: " + game.name());
    }

    public static Map<GameTypeEnum, ArenaSlotManager<?, ?>> createAll(RuntimePlugin plugin) {
        var managers = new EnumMap<GameTypeEnum, ArenaSlotManager<?, ?>>(GameTypeEnum.class);
        for (var game : GameTypeEnum.values())
            managers.put(game, definition(game).factory.apply(plugin));
        return Collections.unmodifiableMap(managers);
    }

    static GameModule<?> definition(GameTypeEnum game) {
        return Objects.requireNonNull(ALL.get(game), game::name);
    }

    @Override
    public GameTypeEnum game() {
        return game;
    }

    @Override
    public Class<M> type() {
        return type;
    }
}
