package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import ink.ziip.championshipscore.protocol.bingo.BingoEventTrigger;

import org.bukkit.Material;

import java.util.Set;

/** Immutable, per-layout rule shared by local and remote Bingo observers. */
public record BingoEventObjectiveRule(
        BingoEventTrigger trigger,
        String param,
        int count,
        Set<Material> members,
        Set<String> biomeKeys) {
    public BingoEventObjectiveRule {
        param = param == null ? "" : param;
        members = members == null ? Set.of() : Set.copyOf(members);
        biomeKeys = biomeKeys == null ? Set.of() : Set.copyOf(biomeKeys);
        trigger.validate(
                param,
                count,
                trigger == BingoEventTrigger.VISIT_BIOMES ? biomeKeys.size() : members.size());
    }

    public static BingoEventObjectiveRule compile(
            String trigger, String param, int count, Set<Material> members, Set<String> biomeKeys) {
        return new BingoEventObjectiveRule(
                BingoEventTrigger.parse(trigger), param, count, members, biomeKeys);
    }

    public boolean matchesSignal(String key, String value) {
        return !trigger.pollable()
                && trigger.key().equalsIgnoreCase(key)
                && param.equalsIgnoreCase(value);
    }
}
