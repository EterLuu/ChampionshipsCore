package ink.ziip.championshipscore.core.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.*;
import ink.ziip.championshipscore.core.daily.DailyGameRegistry;
import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.platform.bukkit.world.generation.WorldBorderConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.util.*;

/** Per-game defaults, scheduling and queue settings. Map-specific options stay in map files. */
public final class GamesConfig extends BaseConfigurationFile {
    private final CCConfig owner;
    private volatile GamesConfigSnapshot revision;

    public GamesConfig(RuntimePlugin plugin) {
        this(plugin, null);
    }

    GamesConfig(RuntimePlugin plugin, CCConfig owner) {
        super(plugin);
        this.owner = owner;
    }

    @Override
    public String getFileName() {
        return PluginPaths.RELATIVE.gamesFile().toString();
    }

    @Override
    public String getResourceName() {
        return "games.yml";
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }

    private static class Defaults {
        static final GamesConfigSnapshot INSTANCE =
                parse(PluginLayoutMigrator.bundled("games.yml"));
    }

    public static GamesConfigSnapshot defaults() {
        return Defaults.INSTANCE;
    }

    public static GamesConfigSnapshot settings(RuntimePlugin plugin) {
        var manager = plugin == null ? null : plugin.getConfigurationManager();
        var games = manager == null ? null : manager.getGamesConfig();
        var settings = games == null ? null : games.snapshot();
        return settings == null ? defaults() : settings;
    }

    public GamesConfigSnapshot snapshot() {
        if (owner != null && owner.loaded()) return owner.snapshot().games();
        return revision == null ? Defaults.INSTANCE : revision;
    }

    @Override
    public void loadFromConfiguration(@NotNull YamlConfiguration document) {
        if (loadingDefaults) return;
        var candidate = parse(document);
        if (owner != null && owner.loaded()) owner.updateGames(candidate);
        configuration = document;
        revision = candidate;
    }

    /** Validate and persist a detached document before exposing it to live readers. */
    public void replace(YamlConfiguration document) throws java.io.IOException {
        if (configurationPath == null)
            throw new java.io.IOException("Games configuration is not initialized");
        persist(document, document);
    }

    private void persist(YamlConfiguration live, YamlConfiguration disk)
            throws java.io.IOException {
        var next = parse(live);
        if (disk != live) parse(disk);
        if (owner != null && owner.loaded()) owner.persistGames(disk, next);
        else saveAtomically(disk, true);
        configuration = live;
        revision = next;
    }

    /** Apply only the six future-generation options, without resetting either active match. */
    public void reloadMineHuntWorlds()
            throws java.io.IOException, org.bukkit.configuration.InvalidConfigurationException {
        if (configurationPath == null || configuration == null)
            throw new java.io.IOException("Configuration unavailable");
        var source = new YamlConfiguration();
        source.load(configurationPath.toFile());
        var next = new YamlConfiguration();
        next.loadFromString(configuration.saveToString());
        if (!Integer.valueOf(2).equals(source.get("dont-edit-this.version")))
            throw new IllegalArgumentException("Expected games.yml v2");
        for (String option : WorldBorderConfig.KEYS) {
            String path = "games.MineHunt.world." + option;
            next.set(path, source.get(path));
        }
        loadFromConfiguration(next);
    }

    void adopt(GamesConfig candidate) {
        configuration = candidate.configuration;
        configurationPath = candidate.configurationPath;
        revision = candidate.snapshot();
    }

    public static String formalMapsPath(GameTypeEnum game) {
        return "games." + game.configurationName() + ".formal-maps";
    }

    public static GamesConfigSnapshot parse(YamlConfiguration yaml) {
        if (!Integer.valueOf(2).equals(yaml.get("dont-edit-this.version")))
            throw new IllegalArgumentException("games.yml requires version 2");
        var games = yaml.getConfigurationSection("games");
        if (games == null) throw new IllegalArgumentException("Missing games");
        var unknown = new LinkedHashSet<>(games.getKeys(false));
        var entries = new EnumMap<GameTypeEnum, GameEntry>(GameTypeEnum.class);
        for (var game : GameTypeEnum.values()) {
            if (!unknown.remove(game.configurationName())
                    || !games.isConfigurationSection(game.configurationName()))
                throw new IllegalArgumentException("Missing games." + game.configurationName());
            entries.put(game, new Reader(yaml, game).entry(game));
        }
        if (!unknown.isEmpty()) throw new IllegalArgumentException("Unknown games " + unknown);
        return new GamesConfigSnapshot(
                entries,
                readHunt(new Reader(yaml, GameTypeEnum.MineHunt)),
                readBingo(new Reader(yaml, GameTypeEnum.Bingo)),
                readParkourTag(new Reader(yaml, GameTypeEnum.ParkourTag)),
                readBattleBox(new Reader(yaml, GameTypeEnum.BattleBox)),
                readTNTRun(new Reader(yaml, GameTypeEnum.TNTRun)),
                readLaserShowdown(new Reader(yaml, GameTypeEnum.LaserShowdown)),
                readSkyWars(new Reader(yaml, GameTypeEnum.SkyWars)),
                readSkyBlockle(new Reader(yaml, GameTypeEnum.SkyBlockle)),
                readTGTTOS(new Reader(yaml, GameTypeEnum.TGTTOS)),
                readParkourWarrior(new Reader(yaml, GameTypeEnum.ParkourWarrior)),
                readHotyCodyDusky(new Reader(yaml, GameTypeEnum.HotyCodyDusky)),
                readBuildMart(new Reader(yaml, GameTypeEnum.BuildMart)),
                readAceRace(new Reader(yaml, GameTypeEnum.AceRace)),
                readRiptideRush(new Reader(yaml, GameTypeEnum.RiptideRush)),
                readFrostbiteShowdown(new Reader(yaml, GameTypeEnum.FrostbiteShowdown)),
                readFrostHunter(new Reader(yaml, GameTypeEnum.FrostHunter)),
                readFrostbiteConquest(new Reader(yaml, GameTypeEnum.FrostbiteConquest)),
                readLaserBox(new Reader(yaml, GameTypeEnum.LaserBox)),
                readCraftingFeast(new Reader(yaml, GameTypeEnum.CraftingFeast)),
                readIAmNotARobot(new Reader(yaml, GameTypeEnum.IAmNotARobot)),
                readDodgebolt(new Reader(yaml, GameTypeEnum.Dodgebolt)),
                readDragonEggCarnival(new Reader(yaml, GameTypeEnum.DragonEggCarnival)),
                readSulfurSoccer(new Reader(yaml, GameTypeEnum.SulfurSoccer)));
    }

    private static MineHunt readHunt(Reader r) {
        var settings =
                new ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings(
                        r.nonNegative("rules.hunter-freeze-seconds"),
                                r.positive("rules.disconnect-grace-seconds"),
                        r.decimal("rules.bed-explosion-multiplier"),
                                r.decimal("rules.lava-damage-multiplier"),
                        r.decimal("rules.piglin-pearl-chance"),
                                r.positive("rules.runner-ring-radius"),
                        r.nonNegative("rules.runner-ring-jitter"),
                                r.nonNegative("rules.hunter-center-scatter-radius"),
                        r.positive("rules.compass-interval-ticks"),
                                r.nonNegative("rules.vertical-threshold"));
        var border = WorldBorderConfig.read(r.yaml().getConfigurationSection(r.prefix() + "world"));
        if (Math.max(
                        settings.runnerRingRadius() + settings.runnerRingJitter(),
                        settings.hunterCenterScatterRadius())
                >= border.overworldDiameter() / 2) throw r.invalid("world.overworld.border");
        return new MineHunt(
                r.positive("rules.preference-seconds"),
                r.positive("rules.hunters-per-runner"),
                settings,
                border);
    }

    /** Update the supplied dimensions while preserving omitted settings. */
    public void updateWorldOptions(GameTypeEnum game, List<Integer> values)
            throws java.io.IOException, org.bukkit.configuration.InvalidConfigurationException {
        if ((game != GameTypeEnum.Bingo && game != GameTypeEnum.MineHunt)
                || values.isEmpty()
                || values.size() > WorldBorderConfig.KEYS.size())
            throw new IllegalArgumentException("Invalid world options");
        if (configurationPath == null || configuration == null)
            throw new java.io.IOException("Configuration unavailable");
        var next = new YamlConfiguration();
        next.loadFromString(configuration.saveToString());
        // Keep offline edits on disk, without silently activating unrelated settings.
        var disk = next;
        if (java.nio.file.Files.exists(configurationPath)) {
            disk = new YamlConfiguration();
            disk.load(configurationPath.toFile());
        }
        for (int i = 0; i < values.size(); i++) {
            var key =
                    "games." + game.configurationName() + ".world." + WorldBorderConfig.KEYS.get(i);
            next.set(key, values.get(i));
            disk.set(key, values.get(i));
        }
        persist(next, disk);
    }

    private static Bingo readBingo(Reader r) {
        var presets = new LinkedHashMap<String, BingoPreset>();
        var section = r.yaml().getConfigurationSection(r.prefix() + "presets");
        if (section == null || section.getKeys(false).isEmpty()) throw r.invalid("presets");
        for (var name : section.getKeys(false)) {
            if (name.isBlank() || !section.isConfigurationSection(name)) throw r.invalid("presets");
            var preset = new Reader(r.yaml(), r.prefix() + "presets." + name + ".");
            presets.put(
                    name,
                    new BingoPreset(
                            preset.positive("timer"),
                            preset.positive("scatter-radius"),
                            preset.nonNegative("scatter-jitter"),
                            preset.positive("scatter-max-tries"),
                            preset.strings("permanent-effects")));
        }
        return new Bingo(
                new BingoRules(
                        r.positive("rules.default-timer"),
                        r.positive("rules.card-width"),
                        r.positive("rules.prepare-time"),
                        r.cards(),
                        r.filters(),
                        r.dailyVote(),
                        r.remix()),
                new BingoScoring(
                        r.points("scoring.points-per-rank"),
                        r.nonNegative("scoring.line-bonus"),
                        r.nonNegative("scoring.line-bonus-major-count"),
                        r.nonNegative("scoring.line-bonus-minor")),
                WorldBorderConfig.read(r.yaml().getConfigurationSection(r.prefix() + "world")),
                presets);
    }

    private static ParkourTag readParkourTag(Reader r) {
        return new ParkourTag(
                new ParkourTagRules(
                        r.positive("rules.default-timer"), r.positive("rules.max-chaser-times")),
                new ParkourTagScoring(
                        r.nonNegative("scoring.survive-bonus"),
                        r.positive("scoring.survival-interval-seconds"),
                        r.nonNegative("scoring.survival-step-points"),
                        r.nonNegative("scoring.faster-capture-team-bonus"),
                        r.nonNegative("scoring.tag-kill"),
                        r.nonNegative("scoring.catch-base-points")));
    }

    private static BattleBox readBattleBox(Reader r) {
        return new BattleBox(
                new BattleBoxRules(r.positive("rules.default-timer")),
                new BattleBoxScoring(
                        r.nonNegative("scoring.win"),
                        r.nonNegative("scoring.draw"),
                        r.nonNegative("scoring.kill")));
    }

    private static TNTRun readTNTRun(Reader r) {
        return new TNTRun(
                new TNTRunRules(
                        r.positive("rules.default-timer"),
                        r.positive("rules.tnt-rain-duration-seconds")),
                new TNTRunScoring(
                        r.nonNegative("scoring.survival-step"),
                        r.points("scoring.placement-bonuses")));
    }

    private static LaserShowdown readLaserShowdown(Reader r) {
        return new LaserShowdown(
                new LaserShowdownRules(
                        r.positive("rules.default-timer"), r.positive("rules.daily-timer")),
                new LaserShowdownScoring(
                        r.nonNegative("scoring.kill"),
                        r.nonNegative("scoring.team-rank-first"),
                        r.nonNegative("scoring.team-rank-decrement"),
                        r.nonNegative("scoring.team-rank-minimum")));
    }

    private static SkyWars readSkyWars(Reader r) {
        return new SkyWars(
                new SkyWarsRules(r.positive("rules.default-timer")),
                new SkyWarsScoring(
                        r.nonNegative("scoring.kill"),
                        r.nonNegative("scoring.survive"),
                        r.nonNegative("scoring.player-elimination-survival"),
                        r.nonNegative("scoring.team-elimination-survival")));
    }

    private static SkyBlockle readSkyBlockle(Reader r) {
        return new SkyBlockle(
                new SkyBlockleRules(r.positive("rules.default-timer")),
                new SkyBlockleScoring(
                        r.nonNegative("scoring.kill"),
                        r.nonNegative("scoring.survive"),
                        r.nonNegative("scoring.player-elimination-survival"),
                        r.nonNegative("scoring.team-elimination-survival")));
    }

    private static TGTTOS readTGTTOS(Reader r) {
        return new TGTTOS(
                new TGTTOSRules(r.positive("rules.default-timer")),
                new TGTTOSScoring(
                        r.nonNegative("scoring.individual-base"),
                        r.nonNegative("scoring.top-bonus-base"),
                        r.nonNegative("scoring.top-bonus-decrement"),
                        r.nonNegative("scoring.top-bonus-places"),
                        r.nonNegative("scoring.team-bonus-base"),
                        r.nonNegative("scoring.team-bonus-decrement"),
                        r.nonNegative("scoring.team-bonus-places")));
    }

    private static ParkourWarrior readParkourWarrior(Reader r) {
        return new ParkourWarrior(
                new ParkourWarriorRules(
                        r.positive("rules.default-timer"),
                        r.positive("rules.sudden-death-seconds")),
                new ParkourWarriorScoring(
                        r.nonNegative("scoring.2star"),
                        r.nonNegative("scoring.3star"),
                        r.nonNegative("scoring.4star"),
                        r.nonNegative("scoring.5star"),
                        r.nonNegative("scoring.gradient"),
                        new FinalMultipliers(
                                r.decimal("scoring.final-multipliers.easy"),
                                r.decimal("scoring.final-multipliers.normal"),
                                r.decimal("scoring.final-multipliers.hard"))));
    }

    private static HotyCodyDusky readHotyCodyDusky(Reader r) {
        return new HotyCodyDusky(
                new HotyCodyDuskyRules(r.positive("rules.default-timer")),
                new HotyCodyDuskyScoring(
                        r.nonNegative("scoring.round-survive"),
                        r.nonNegative("scoring.wave-survive"),
                        r.optionalNonNegative("scoring.team-wipe", 15),
                        r.optionalNonNegative("scoring.frenzy-escape", 8),
                        r.points("scoring.ranking-bonuses")));
    }

    private static BuildMart readBuildMart(Reader r) {
        return new BuildMart(
                new BuildMartRules(
                        r.positive("rules.default-timer"), r.positive("rules.golden-source-stars")),
                new BuildMartScoring(
                        r.nonNegative("scoring.golden-score-stars"),
                        r.nonNegative("scoring.points-per-star-early"),
                        r.nonNegative("scoring.points-per-star-mid"),
                        r.nonNegative("scoring.points-per-star-late"),
                        r.positive("scoring.mid-stage-minute"),
                        r.positive("scoring.late-stage-minute"),
                        r.points("scoring.ranking-bonuses")));
    }

    private static AceRace readAceRace(Reader r) {
        return new AceRace(
                new AceRaceRules(
                        r.positive("rules.default-timer"),
                        r.positive("rules.default-laps"),
                        r.positive("rules.post-first-finish-seconds")),
                new AceRaceScoring(
                        r.nonNegative("scoring.first-place"),
                        r.nonNegative("scoring.placement-decrement"),
                        r.nonNegative("scoring.minimum-finish"),
                        r.points("scoring.bonuses")));
    }

    private static RiptideRush readRiptideRush(Reader r) {
        return new RiptideRush(
                new RiptideRushRules(
                        r.positive("rules.default-timer"), r.positive("rules.dodge-ticks")),
                new RiptideRushScoring(
                        r.nonNegative("scoring.elimination-step"),
                        r.points("scoring.placement-bonuses")));
    }

    private static FrostbiteShowdown readFrostbiteShowdown(Reader r) {
        return new FrostbiteShowdown(
                new FrostbiteShowdownRules(
                        r.positive("rules.default-timer"),
                        r.positive("rules.freeze-seconds"),
                        r.positive("rules.heat-seconds"),
                        r.positive("rules.item-respawn-seconds")),
                new FrostbiteShowdownScoring(
                        r.nonNegative("scoring.kill"), r.points("scoring.rank-points-per-player")));
    }

    private static FrostHunter readFrostHunter(Reader r) {
        var rules =
                new FrostHunterRules(
                        r.positive("rules.default-timer"),
                        r.positive("rules.peace-seconds"),
                        r.positive("rules.overtime-seconds"),
                        r.positive("rules.overtime-shrink-seconds"),
                        r.positive("rules.overtime-inset"),
                        r.positive("rules.final-showdown-seconds"),
                        r.percent("rules.initial-heat", 1),
                        r.percent("rules.heat-decay-per-second", 1),
                        r.positive("rules.ice-pick-cooldown-seconds"),
                        r.positive("rules.wrong-target-cooldown-seconds"),
                        r.positive("rules.thaw-immunity-seconds"),
                        r.positive("rules.border-cold-seconds"),
                        r.positive("rules.upper-floor-cold-seconds"),
                        r.percent("rules.melee-rescue-heat", 0),
                        r.percent("rules.melee-chill-heat", 0));
        if (rules.overtimeShrinkSeconds() > rules.overtimeSeconds())
            throw r.invalid("rules.overtime-shrink-seconds");
        if (rules.finalShowdownSeconds() > rules.defaultTimer())
            throw r.invalid("rules.final-showdown-seconds");
        return new FrostHunter(
                rules,
                new FrostHunterScoring(
                        r.nonNegative("scoring.freeze-kill"),
                        r.nonNegative("scoring.finisher"),
                        r.nonNegative("scoring.survive"),
                        r.nonNegative("scoring.accuracy"),
                        r.points("scoring.placement-team-totals")));
    }

    private static FrostbiteConquest readFrostbiteConquest(Reader r) {
        return new FrostbiteConquest(
                new FrostbiteConquestRules(
                        r.positive("rules.round-limit-seconds"),
                        r.nonNegative("rules.overtime-seconds"),
                        r.positive("rules.seal-seconds"),
                        r.positive("rules.core-seconds"),
                        r.positive("rules.fast-seconds"),
                        r.optionalNonNegative("rules.rollout-seconds", 10)),
                new FrostbiteConquestScoring(
                        r.decimal("scoring.capture-point-multiplier"),
                        r.optionalPositive("scoring.round-budget-points", 4800)));
    }

    private static LaserBox readLaserBox(Reader r) {
        return new LaserBox(
                new LaserBoxRules(
                        r.positive("rules.default-timer"),
                        r.positive("rules.shield-hits"),
                        r.positive("rules.initial-side-score")),
                new LaserBoxScoring(
                        r.nonNegative("scoring.win"),
                        r.nonNegative("scoring.draw"),
                        r.nonNegative("scoring.kill")));
    }

    private static CraftingFeast readCraftingFeast(Reader r) {
        return new CraftingFeast(
                new CraftingFeastRules(
                        r.positive("rules.default-service-seconds"),
                        r.positive("rules.tutorial-seconds")),
                new CraftingFeastScoring(
                        r.nonNegative("scoring.default-vip-bonus-percent"),
                        r.nonNegative("scoring.default-delivery-bonus-percent"),
                        r.decimal("scoring.order-point-multiplier")));
    }

    private static IAmNotARobot readIAmNotARobot(Reader r) {
        return new IAmNotARobot(
                new IAmNotARobotRules(
                        r.positive("rules.default-timer"), r.positive("rules.slider-passes")),
                new IAmNotARobotScoring(
                        r.nonNegative("scoring.stage-first-points"),
                        r.nonNegative("scoring.stage-decrement"),
                        r.nonNegative("scoring.stage-minimum"),
                        r.nonNegative("scoring.sprint-multiplier")));
    }

    private static Dodgebolt readDodgebolt(Reader r) {
        return new Dodgebolt(
                new DodgeboltRules(
                        r.positive("rules.default-timer"), r.positive("rules.wins-to-champion")),
                new DodgeboltScoring(r.nonNegative("scoring.champion-team-points")));
    }

    private static DragonEggCarnival readDragonEggCarnival(Reader r) {
        return new DragonEggCarnival(
                new DragonEggCarnivalRules(
                        r.positive("rules.default-round-timer"),
                        r.positive("rules.advancements-to-win"),
                        r.positive("rules.crystal-pearls-per-player")),
                new DragonEggCarnivalScoring(r.nonNegative("scoring.round-win-team-points")));
    }

    private static SulfurSoccer readSulfurSoccer(Reader r) {
        return new SulfurSoccer(
                new SulfurSoccerRules(
                        r.positive("rules.regulation-seconds"),
                        r.positive("rules.warmup-seconds"),
                        r.positive("rules.default-goals-to-win"),
                        r.positive("rules.shootout-attempts")),
                new SulfurSoccerScoring(r.nonNegative("scoring.champion-team-points")));
    }

    private record Reader(YamlConfiguration yaml, String prefix) {
        Reader(YamlConfiguration yaml, GameTypeEnum game) {
            this(yaml, "games." + game.configurationName() + ".");
        }

        IllegalArgumentException invalid(String key) {
            return new IllegalArgumentException("Invalid or missing " + prefix + key);
        }

        Object raw(String key) {
            return yaml.get(prefix + key);
        }

        boolean flag(String key) {
            if (raw(key) instanceof Boolean b) return b;
            throw invalid(key);
        }

        String text(String key) {
            if (raw(key) instanceof String s && !s.isBlank()) return s;
            throw invalid(key);
        }

        String optionalText(String key, String fallback) {
            if (raw(key) == null) return fallback;
            if (raw(key) instanceof String s) return s;
            throw invalid(key);
        }

        int percent(String key, int min) {
            int value = integer(key, min);
            if (value > 100) throw invalid(key);
            return value;
        }

        int positive(String key) {
            return integer(key, 1);
        }

        int nonNegative(String key) {
            return integer(key, 0);
        }

        int optionalNonNegative(String key, int fallback) {
            return raw(key) == null ? fallback : nonNegative(key);
        }

        int optionalPositive(String key, int fallback) {
            return raw(key) == null ? fallback : positive(key);
        }

        int integer(String key, int min) {
            if (raw(key) instanceof Integer i && i >= min) return i;
            throw invalid(key);
        }

        double decimal(String key) {
            if (raw(key) instanceof Number n
                    && Double.isFinite(n.doubleValue())
                    && n.doubleValue() >= 0) return n.doubleValue();
            throw invalid(key);
        }

        List<String> strings(String key) {
            if (!(raw(key) instanceof List<?> list)) throw invalid(key);
            return list.stream()
                    .map(
                            item -> {
                                if (item instanceof String s && !s.isBlank()) return s.strip();
                                throw invalid(key);
                            })
                    .toList();
        }

        List<Integer> points(String key) {
            if (!(raw(key) instanceof List<?> list) || list.isEmpty()) throw invalid(key);
            return list.stream()
                    .map(
                            item -> {
                                if (item instanceof Integer i && i >= 0) return i;
                                throw invalid(key);
                            })
                    .toList();
        }

        GameEntry entry(GameTypeEnum game) {
            boolean enabled = flag("daily.enabled");
            if (enabled && !DailyGameRegistry.supportedGames().contains(game))
                throw invalid("daily.enabled");
            int min = positive("daily.min-players"),
                    max = positive("daily.max-players"),
                    size = positive("daily.team-size"),
                    teams = positive("daily.teams");
            if (min > max || max > (long) size * teams) throw invalid("daily.max-players");
            if (game == GameTypeEnum.MineHunt
                    && (min < 2
                            || teams != 2
                            || size < max - 1
                            || positive("daily.concurrent-instances") != 1
                            || !strings("formal-maps").isEmpty())) throw invalid("daily");
            if (game == GameTypeEnum.LaserShowdown
                    && (min < 2 || max > 16 || size != 1 || teams > 16)) throw invalid("daily");
            var rules =
                    new DailyRules(min, max, size, teams, integer("daily.countdown-seconds", 3));
            return new GameEntry(
                    flag("enabled"),
                    strings("formal-maps"),
                    flag("leaderboard-sync"),
                    enabled,
                    new DailyGameSettings(rules, positive("daily.concurrent-instances")));
        }

        Cards cards() {
            String key = "rules.cards.difficulty-weights";
            var weights = points(key);
            long sum = weights.stream().mapToLong(Integer::longValue).sum();
            if (weights.size() != 5 || sum == 0 || sum > Integer.MAX_VALUE) throw invalid(key);
            return new Cards(
                    text("rules.cards.selected"),
                    optionalText("rules.cards.tierlist", "default"),
                    weights);
        }

        Filters filters() {
            var caps = new LinkedHashMap<String, Integer>();
            String key = "rules.filters.caps";
            if (raw(key) != null) {
                var section = yaml.getConfigurationSection(prefix + key);
                if (section == null) throw invalid(key);
                for (String tag : section.getKeys(false))
                    caps.put(tag.toLowerCase(Locale.ROOT), nonNegative(key + "." + tag));
            }
            return new Filters(
                    strings("rules.filters.blocked-materials"),
                    strings("rules.filters.blocked-entities"),
                    strings("rules.filters.blocked-advancements"),
                    raw("rules.filters.exclude") == null
                            ? List.of()
                            : strings("rules.filters.exclude"),
                    caps);
        }

        DailyVote dailyVote() {
            return new DailyVote(
                    integer("rules.daily-vote.seconds", 5),
                    integer("rules.daily-vote.genesis-seconds", 5),
                    positive("rules.daily-vote.genesis-options"));
        }

        Remix remix() {
            double chance = decimal("rules.remix.chance");
            if (chance > 100) throw invalid("rules.remix.chance");
            return new Remix(flag("rules.remix.enabled"), chance);
        }
    }
}
