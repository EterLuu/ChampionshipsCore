package ink.ziip.championshipscore.minehunt.rules;

import ink.ziip.championshipscore.minehunt.rules.faction.MineHuntFactionPlanner;

/** Side capacity is determined before preferences are resolved. */
public record MineHuntRules(int huntersPerRunner, int preferenceSeconds, int freezeSeconds) {
    public static final MineHuntRules DAILY = new MineHuntRules(3, 15, 30);

    public MineHuntRules {
        if (huntersPerRunner < 1 || preferenceSeconds < 1 || freezeSeconds < 0)
            throw new IllegalArgumentException("Invalid faction rules");
    }

    public int runners(int players) {
        if (players < 2) throw new IllegalArgumentException("Both factions need a player");
        return MineHuntFactionPlanner.runnerCount(players, huntersPerRunner);
    }
}
