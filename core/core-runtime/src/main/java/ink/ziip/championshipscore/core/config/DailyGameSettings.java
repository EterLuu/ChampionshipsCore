package ink.ziip.championshipscore.core.config;

import ink.ziip.championshipscore.core.daily.DailyRules;

public record DailyGameSettings(DailyRules rules, int concurrentInstances) {}
