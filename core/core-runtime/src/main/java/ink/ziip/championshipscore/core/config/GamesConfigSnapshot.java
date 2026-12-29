package ink.ziip.championshipscore.core.config;

import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;
import java.util.function.Predicate;

/** A validated game catalog, independent of mutable Bukkit sections. */
public record GamesConfigSnapshot(
        Map<GameTypeEnum, GameEntry> entries,
        MineHunt mineHunt,
        Bingo bingo,
        ParkourTag parkourTag,
        BattleBox battleBox,
        TNTRun tntRun,
        LaserShowdown laserShowdown,
        SkyWars skyWars,
        SkyBlockle skyBlockle,
        TGTTOS tgttos,
        ParkourWarrior parkourWarrior,
        HotyCodyDusky hotyCodyDusky,
        BuildMart buildMart,
        AceRace aceRace,
        RiptideRush riptideRush,
        FrostbiteShowdown frostbiteShowdown,
        FrostHunter frostHunter,
        FrostbiteConquest frostbiteConquest,
        LaserBox laserBox,
        CraftingFeast craftingFeast,
        IAmNotARobot iAmNotARobot,
        Dodgebolt dodgebolt,
        DragonEggCarnival dragonEggCarnival,
        SulfurSoccer sulfurSoccer) {
    public record MineHunt(
            int preferenceSeconds,
            int huntersPerRunner,
            ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings settings,
            ink.ziip.championshipscore.protocol.model.WorldBorderSpec borders) {}

    public record BingoRules(
            int defaultTimer,
            int cardWidth,
            int prepareTime,
            Cards cards,
            Filters filters,
            DailyVote dailyVote,
            Remix remix) {}

    public record BingoScoring(
            List<Integer> pointsPerRank,
            int lineBonus,
            int lineBonusMajorCount,
            int lineBonusMinor) {
        public BingoScoring {
            pointsPerRank = List.copyOf(pointsPerRank);
        }
    }

    public record BingoPreset(
            int timer,
            int scatterRadius,
            int scatterJitter,
            int scatterMaxTries,
            List<String> permanentEffects) {
        public BingoPreset {
            permanentEffects = List.copyOf(permanentEffects);
        }
    }

    public record Bingo(
            BingoRules rules,
            BingoScoring scoring,
            WorldBorderSpec borders,
            Map<String, BingoPreset> presets) {
        public Bingo {
            presets = Collections.unmodifiableMap(new LinkedHashMap<>(presets));
        }
    }

    public record ParkourTagRules(int defaultTimer, int maxChaserTimes) {}

    public record ParkourTagScoring(
            int surviveBonus,
            int survivalIntervalSeconds,
            int survivalStepPoints,
            int fasterCaptureTeamBonus,
            int tagKill,
            int catchBasePoints) {}

    public record ParkourTag(ParkourTagRules rules, ParkourTagScoring scoring) {}

    public record BattleBoxRules(int defaultTimer) {}

    public record BattleBoxScoring(int win, int draw, int kill) {}

    public record BattleBox(BattleBoxRules rules, BattleBoxScoring scoring) {}

    public record TNTRunRules(int defaultTimer, int tntRainDurationSeconds) {}

    public record TNTRunScoring(int survivalStep, List<Integer> placementBonuses) {
        public TNTRunScoring {
            placementBonuses = List.copyOf(placementBonuses);
        }
    }

    public record TNTRun(TNTRunRules rules, TNTRunScoring scoring) {}

    public record LaserShowdownRules(int defaultTimer, int dailyTimer) {}

    public record LaserShowdownScoring(
            int kill, int teamRankFirst, int teamRankDecrement, int teamRankMinimum) {}

    public record LaserShowdown(LaserShowdownRules rules, LaserShowdownScoring scoring) {}

    public record SkyWarsRules(int defaultTimer) {}

    public record SkyWarsScoring(
            int kill, int survive, int playerEliminationSurvival, int teamEliminationSurvival) {}

    public record SkyWars(SkyWarsRules rules, SkyWarsScoring scoring) {}

    public record SkyBlockleRules(int defaultTimer) {}

    public record SkyBlockleScoring(
            int kill, int survive, int playerEliminationSurvival, int teamEliminationSurvival) {}

    public record SkyBlockle(SkyBlockleRules rules, SkyBlockleScoring scoring) {}

    public record TGTTOSRules(int defaultTimer) {}

    public record TGTTOSScoring(
            int individualBase,
            int topBonusBase,
            int topBonusDecrement,
            int topBonusPlaces,
            int teamBonusBase,
            int teamBonusDecrement,
            int teamBonusPlaces) {}

    public record TGTTOS(TGTTOSRules rules, TGTTOSScoring scoring) {}

    public record ParkourWarriorRules(int defaultTimer, int suddenDeathSeconds) {}

    public record ParkourWarriorScoring(
            int stars2,
            int stars3,
            int stars4,
            int stars5,
            int gradient,
            FinalMultipliers finalMultipliers) {}

    public record ParkourWarrior(ParkourWarriorRules rules, ParkourWarriorScoring scoring) {}

    public record HotyCodyDuskyRules(int defaultTimer) {}

    public record HotyCodyDuskyScoring(
            int roundSurvive,
            int waveSurvive,
            int teamWipe,
            int frenzyEscape,
            List<Integer> rankingBonuses) {
        public HotyCodyDuskyScoring {
            rankingBonuses = List.copyOf(rankingBonuses);
        }

        public HotyCodyDuskyScoring(
                int roundSurvive, int waveSurvive, List<Integer> rankingBonuses) {
            this(roundSurvive, waveSurvive, waveSurvive, 0, rankingBonuses);
        }
    }

    public record HotyCodyDusky(HotyCodyDuskyRules rules, HotyCodyDuskyScoring scoring) {}

    public record BuildMartRules(int defaultTimer, int goldenSourceStars) {}

    public record BuildMartScoring(
            int goldenScoreStars,
            int pointsPerStarEarly,
            int pointsPerStarMid,
            int pointsPerStarLate,
            int midStageMinute,
            int lateStageMinute,
            List<Integer> rankingBonuses) {
        public BuildMartScoring {
            rankingBonuses = List.copyOf(rankingBonuses);
            if (lateStageMinute <= midStageMinute)
                throw new IllegalArgumentException(
                        "BuildMart late-stage-minute must follow mid-stage-minute");
        }
    }

    public record BuildMart(BuildMartRules rules, BuildMartScoring scoring) {}

    public record AceRaceRules(int defaultTimer, int defaultLaps, int postFirstFinishSeconds) {}

    public record AceRaceScoring(
            int firstPlace, int placementDecrement, int minimumFinish, List<Integer> bonuses) {
        public AceRaceScoring {
            bonuses = List.copyOf(bonuses);
        }
    }

    public record AceRace(AceRaceRules rules, AceRaceScoring scoring) {}

    public record RiptideRushRules(int defaultTimer, int dodgeTicks) {}

    public record RiptideRushScoring(int eliminationStep, List<Integer> placementBonuses) {
        public RiptideRushScoring {
            placementBonuses = List.copyOf(placementBonuses);
        }
    }

    public record RiptideRush(RiptideRushRules rules, RiptideRushScoring scoring) {}

    public record FrostbiteShowdownRules(
            int defaultTimer, int freezeSeconds, int heatSeconds, int itemRespawnSeconds) {}

    public record FrostbiteShowdownScoring(int kill, List<Integer> rankPointsPerPlayer) {
        public FrostbiteShowdownScoring {
            rankPointsPerPlayer = List.copyOf(rankPointsPerPlayer);
        }
    }

    public record FrostbiteShowdown(
            FrostbiteShowdownRules rules, FrostbiteShowdownScoring scoring) {}

    public record FrostHunterRules(
            int defaultTimer,
            int peaceSeconds,
            int overtimeSeconds,
            int overtimeShrinkSeconds,
            int overtimeInset,
            int finalShowdownSeconds,
            int initialHeat,
            int heatDecayPerSecond,
            int icePickCooldownSeconds,
            int wrongTargetCooldownSeconds,
            int thawImmunitySeconds,
            int borderColdSeconds,
            int upperFloorColdSeconds,
            int meleeRescueHeat,
            int meleeChillHeat) {}

    public record FrostHunterScoring(
            int freezeKill,
            int finisher,
            int survive,
            int accuracy,
            List<Integer> placementTeamTotals) {
        public FrostHunterScoring {
            placementTeamTotals = List.copyOf(placementTeamTotals);
            int previous = Integer.MAX_VALUE;
            for (int total : placementTeamTotals) {
                if (total < 0 || total > previous)
                    throw new IllegalArgumentException(
                            "Invalid games.FrostHunter.scoring.placement-team-totals");
                previous = total;
            }
        }
    }

    public record FrostHunter(FrostHunterRules rules, FrostHunterScoring scoring) {}

    public record FrostbiteConquestRules(
            int roundLimitSeconds,
            int overtimeSeconds,
            int sealSeconds,
            int coreSeconds,
            int fastSeconds,
            int rolloutSeconds) {
        public FrostbiteConquestRules(
                int roundLimitSeconds,
                int overtimeSeconds,
                int sealSeconds,
                int coreSeconds,
                int fastSeconds) {
            this(roundLimitSeconds, overtimeSeconds, sealSeconds, coreSeconds, fastSeconds, 10);
        }
    }

    public record FrostbiteConquestScoring(double capturePointMultiplier, int roundBudgetPoints) {
        public FrostbiteConquestScoring(double capturePointMultiplier) {
            this(capturePointMultiplier, 4800);
        }
    }

    public record FrostbiteConquest(
            FrostbiteConquestRules rules, FrostbiteConquestScoring scoring) {}

    public record LaserBoxRules(int defaultTimer, int shieldHits, int initialSideScore) {}

    public record LaserBoxScoring(int win, int draw, int kill) {}

    public record LaserBox(LaserBoxRules rules, LaserBoxScoring scoring) {}

    public record CraftingFeastRules(int defaultServiceSeconds, int tutorialSeconds) {}

    public record CraftingFeastScoring(
            int defaultVipBonusPercent,
            int defaultDeliveryBonusPercent,
            double orderPointMultiplier) {}

    public record CraftingFeast(CraftingFeastRules rules, CraftingFeastScoring scoring) {}

    public record IAmNotARobotRules(int defaultTimer, int sliderPasses) {}

    public record IAmNotARobotScoring(
            int stageFirstPoints, int stageDecrement, int stageMinimum, int sprintMultiplier) {}

    public record IAmNotARobot(IAmNotARobotRules rules, IAmNotARobotScoring scoring) {}

    public record DodgeboltRules(int defaultTimer, int winsToChampion) {}

    public record DodgeboltScoring(int championTeamPoints) {}

    public record Dodgebolt(DodgeboltRules rules, DodgeboltScoring scoring) {}

    public record DragonEggCarnivalRules(
            int defaultRoundTimer, int advancementsToWin, int crystalPearlsPerPlayer) {}

    public record DragonEggCarnivalScoring(int roundWinTeamPoints) {}

    public record DragonEggCarnival(
            DragonEggCarnivalRules rules, DragonEggCarnivalScoring scoring) {}

    public record SulfurSoccerRules(
            int regulationSeconds,
            int warmupSeconds,
            int defaultGoalsToWin,
            int shootoutAttempts) {}

    public record SulfurSoccerScoring(int championTeamPoints) {}

    public record SulfurSoccer(SulfurSoccerRules rules, SulfurSoccerScoring scoring) {}

    public GamesConfigSnapshot {
        entries = Map.copyOf(entries);
    }

    public record GameEntry(
            boolean enabled,
            List<String> formalMaps,
            boolean leaderboardSync,
            boolean dailyEnabled,
            DailyGameSettings daily) {
        public GameEntry {
            formalMaps = List.copyOf(formalMaps);
        }
    }

    public GameEntry entry(GameTypeEnum game) {
        return entries.get(game);
    }

    List<String> names(Predicate<GameEntry> include) {
        return Arrays.stream(GameTypeEnum.values())
                .filter(game -> include.test(entry(game)))
                .map(GameTypeEnum::configurationName)
                .toList();
    }

    public record Cards(String selected, String tierlist, List<Integer> difficultyWeights) {
        public Cards {
            difficultyWeights = List.copyOf(difficultyWeights);
        }
    }

    public record Filters(
            List<String> blockedMaterials,
            List<String> blockedEntities,
            List<String> blockedAdvancements,
            List<String> exclude,
            Map<String, Integer> caps) {
        public Filters {
            blockedMaterials = List.copyOf(blockedMaterials);
            blockedEntities = List.copyOf(blockedEntities);
            blockedAdvancements = List.copyOf(blockedAdvancements);
            exclude = List.copyOf(exclude);
            caps = Map.copyOf(caps);
        }
    }

    public record DailyVote(int seconds, int genesisSeconds, int genesisOptions) {}

    public record Remix(boolean enabled, double chance) {
        public double probability() {
            return chance / 100D;
        }
    }

    public record FinalMultipliers(double easy, double normal, double hard) {}
}
