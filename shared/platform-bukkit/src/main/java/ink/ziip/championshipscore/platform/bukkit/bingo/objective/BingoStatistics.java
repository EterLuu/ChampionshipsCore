package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;

import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/** One compiled card layout. Its players keep their own baselines and movement totals. */
public final class BingoStatistics {
    public record Target(
            int cell, Statistic statistic, Material material, EntityType entity, int amount) {
        public Target {
            Objects.requireNonNull(statistic);
            if (cell < 0 || amount < 1 || (material != null && entity != null))
                throw new IllegalArgumentException("Invalid statistic target at cell " + cell);
        }

        private long read(Player player) {
            if (material != null) {
                long count = readMaterial(player, material);
                Material other = statistic == Statistic.MINE_BLOCK ? oreVariant(material) : null;
                return other == null ? count : count + readMaterial(player, other);
            }
            try {
                return entity == null
                        ? player.getStatistic(statistic)
                        : player.getStatistic(statistic, entity);
            } catch (IllegalArgumentException unavailable) {
                return 0;
            }
        }

        private int readMaterial(Player player, Material type) {
            try {
                return player.getStatistic(statistic, type);
            } catch (IllegalArgumentException unavailable) {
                // A server may expose just one member of an ore pair.
                return 0;
            }
        }
    }

    private final List<Target> targets;
    private final Map<Statistic, List<Target>> untyped = new EnumMap<>(Statistic.class);
    private final Map<UUID, Map<Integer, Long>> baselines = new ConcurrentHashMap<>();
    private final BingoRidingTravel riding = new BingoRidingTravel();

    public BingoStatistics(List<Target> targets) {
        this.targets = List.copyOf(targets);
        for (Target target : this.targets)
            if (target.material() == null && target.entity() == null)
                untyped.computeIfAbsent(target.statistic(), ignored -> new ArrayList<>())
                        .add(target);
    }

    public List<Target> targets() {
        return targets;
    }

    public boolean prepared(UUID id) {
        return baselines.containsKey(id);
    }

    public void prepare(Player player) {
        UUID id = player.getUniqueId();
        if (prepared(id)) return;
        var values = new HashMap<Integer, Long>();
        for (Target target : targets) values.put(target.cell(), target.read(player));
        baselines.putIfAbsent(id, Map.copyOf(values));
    }

    public boolean matches(Player player, Target target) {
        return progress(player, target) >= target.amount();
    }

    int progress(Player player, Target target) {
        var baseline = baselines.get(player.getUniqueId());
        if (baseline == null) return 0;
        long delta = target.read(player) - baseline.get(target.cell());
        return riding.delta(
                player.getUniqueId(), target.statistic(), Math.clamp(delta, 0, Integer.MAX_VALUE));
    }

    /** Movement never polls inventories, unrelated statistics or general event objectives. */
    public List<Integer> riding(
            Player player,
            Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source,
            IntPredicate eligible) {
        var cells = untyped.get(statistic);
        if (cells == null
                || !Double.isFinite(centimeters)
                || centimeters <= 0
                || !prepared(player.getUniqueId())) return List.of();
        riding.record(player.getUniqueId(), statistic, centimeters, source);
        List<Integer> completed = null;
        int progress = -1;
        for (Target target : cells) {
            if (!eligible.test(target.cell())) continue;
            // All unqualified targets in this bucket read the same statistic.
            if (progress < 0) progress = progress(player, target);
            if (progress < target.amount()) continue;
            if (completed == null) completed = new ArrayList<>();
            completed.add(target.cell());
        }
        return completed == null ? List.of() : completed;
    }

    /** Deepslate↔shallow ore counterpart, or null. */
    private static Material oreVariant(Material mat) {
        return switch (mat) {
            case COAL_ORE -> Material.DEEPSLATE_COAL_ORE;
            case IRON_ORE -> Material.DEEPSLATE_IRON_ORE;
            case COPPER_ORE -> Material.DEEPSLATE_COPPER_ORE;
            case GOLD_ORE -> Material.DEEPSLATE_GOLD_ORE;
            case REDSTONE_ORE -> Material.DEEPSLATE_REDSTONE_ORE;
            case LAPIS_ORE -> Material.DEEPSLATE_LAPIS_ORE;
            case DIAMOND_ORE -> Material.DEEPSLATE_DIAMOND_ORE;
            case EMERALD_ORE -> Material.DEEPSLATE_EMERALD_ORE;
            case DEEPSLATE_COAL_ORE -> Material.COAL_ORE;
            case DEEPSLATE_IRON_ORE -> Material.IRON_ORE;
            case DEEPSLATE_COPPER_ORE -> Material.COPPER_ORE;
            case DEEPSLATE_GOLD_ORE -> Material.GOLD_ORE;
            case DEEPSLATE_REDSTONE_ORE -> Material.REDSTONE_ORE;
            case DEEPSLATE_LAPIS_ORE -> Material.LAPIS_ORE;
            case DEEPSLATE_DIAMOND_ORE -> Material.DIAMOND_ORE;
            case DEEPSLATE_EMERALD_ORE -> Material.EMERALD_ORE;
            default -> null;
        };
    }
}
