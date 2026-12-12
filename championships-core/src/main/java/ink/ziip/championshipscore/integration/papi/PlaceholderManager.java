package ink.ziip.championshipscore.integration.papi;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;

public class PlaceholderManager extends BaseManager {
    private BattleBoxPlaceholder battleBoxPlaceholder;
    private ParkourTagPlaceholder parkourTagPlaceholder;
    private DragonEggCarnivalPlaceholder dragonEggCarnivalPlaceholder;
    private SkyIslandPlaceholder skyWarsPlaceholder;
    private SkyIslandPlaceholder skyBlocklePlaceholder;
    private LaserShowdownPlaceholder laserShowdownPlaceholder;
    private TGTTOSPlaceholder tgttosPlaceholder;
    private TNTRunPlaceholder tntRunPlaceholder;
    private ChampionshipPlaceholder championshipPlaceholder;
    private VotePlaceholder votePlaceholder;
    private SchedulePlaceholder schedulePlaceholder;
    private LeaderboardPlaceholder leaderboardPlaceholder;
    private ParkourWarriorPlaceholder parkourWarriorPlaceholder;
    private HotyCodyDuskyPlaceholder hotyCodyDuskyPlaceholder;
    private BingoPlaceholder bingoPlaceholder;
    private CraftingFeastPlaceholder craftingFeastPlaceholder;
    private BuildMartPlaceholder buildMartPlaceholder;
    private DodgeboltPlaceholder dodgeboltPlaceholder;
    private AceRacePlaceholder aceRacePlaceholder;

    public PlaceholderManager(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        battleBoxPlaceholder = new BattleBoxPlaceholder(plugin);
        parkourTagPlaceholder = new ParkourTagPlaceholder(plugin);
        dragonEggCarnivalPlaceholder = new DragonEggCarnivalPlaceholder(plugin);
        skyWarsPlaceholder = new SkyIslandPlaceholder(plugin, GameModule.SKY_WARS);
        skyBlocklePlaceholder = new SkyIslandPlaceholder(plugin, GameModule.SKY_BLOCKLE);
        laserShowdownPlaceholder = new LaserShowdownPlaceholder(plugin);
        tgttosPlaceholder = new TGTTOSPlaceholder(plugin);
        tntRunPlaceholder = new TNTRunPlaceholder(plugin);
        championshipPlaceholder = new ChampionshipPlaceholder(plugin);
        votePlaceholder = new VotePlaceholder(plugin);
        schedulePlaceholder = new SchedulePlaceholder(plugin);
        leaderboardPlaceholder = new LeaderboardPlaceholder(plugin);
        parkourWarriorPlaceholder = new ParkourWarriorPlaceholder(plugin);
        hotyCodyDuskyPlaceholder = new HotyCodyDuskyPlaceholder(plugin);
        bingoPlaceholder = new BingoPlaceholder(plugin);
        craftingFeastPlaceholder = new CraftingFeastPlaceholder(plugin);
        buildMartPlaceholder = new BuildMartPlaceholder(plugin);
        dodgeboltPlaceholder = new DodgeboltPlaceholder(plugin);
        aceRacePlaceholder = new AceRacePlaceholder(plugin);

        battleBoxPlaceholder.register();
        parkourTagPlaceholder.register();
        dragonEggCarnivalPlaceholder.register();
        skyWarsPlaceholder.register();
        skyBlocklePlaceholder.register();
        laserShowdownPlaceholder.register();
        tgttosPlaceholder.register();
        tntRunPlaceholder.register();
        championshipPlaceholder.register();
        votePlaceholder.register();
        schedulePlaceholder.register();
        leaderboardPlaceholder.register();
        parkourWarriorPlaceholder.register();
        hotyCodyDuskyPlaceholder.register();
        bingoPlaceholder.register();
        craftingFeastPlaceholder.register();
        buildMartPlaceholder.register();
        dodgeboltPlaceholder.register();
        aceRacePlaceholder.register();
    }

    @Override
    public void unload() {
        battleBoxPlaceholder.unregister();
        parkourTagPlaceholder.unregister();
        dragonEggCarnivalPlaceholder.unregister();
        skyWarsPlaceholder.unregister();
        skyBlocklePlaceholder.unregister();
        laserShowdownPlaceholder.unregister();
        tgttosPlaceholder.unregister();
        tntRunPlaceholder.unregister();
        championshipPlaceholder.unregister();
        votePlaceholder.unregister();
        schedulePlaceholder.unregister();
        leaderboardPlaceholder.unregister();
        parkourWarriorPlaceholder.unregister();
        hotyCodyDuskyPlaceholder.unregister();
        bingoPlaceholder.unregister();
        craftingFeastPlaceholder.unregister();
        buildMartPlaceholder.unregister();
        dodgeboltPlaceholder.unregister();
        aceRacePlaceholder.unregister();
    }
}
