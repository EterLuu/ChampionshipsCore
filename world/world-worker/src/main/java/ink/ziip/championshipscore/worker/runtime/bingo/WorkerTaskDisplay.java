package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoCardPainter;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoCardPainter.Badge;
import ink.ziip.championshipscore.platform.bukkit.bingo.presentation.FrozenBingoTaskText;
import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.protocol.bingo.BingoContentCatalog;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;

import net.kyori.adventure.key.Key;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Statistic;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.EntityType;
import org.bukkit.potion.PotionType;

import java.util.Locale;
import java.util.Objects;

/** One immutable display per manifest task. Each layout reuses the decoded text and map art. */
public record WorkerTaskDisplay(
        FrozenBingoTaskText text,
        Material icon,
        int amount,
        boolean glows,
        boolean statistic,
        PotionType potion,
        Advancement advancement,
        Art art) {
    interface Art {
        void draw(BingoCardPainter painter, int slot);
    }

    static WorkerTaskDisplay from(BingoTaskSpec task) {
        var values = task.attributes();
        var text = FrozenBingoTaskText.from(values);
        BingoContentCatalog.worker().requireSupported(task);
        try {
            var icon = Material.valueOf(values.get("display.material"));
            int amount = Integer.parseInt(values.get("display.amount"));
            String glow = values.get("display.glow");
            if (amount < 1 || !("true".equals(glow) || "false".equals(glow)))
                throw new IllegalArgumentException("Invalid amount or glow");
            String potion = values.getOrDefault("display.potion-type", values.get("effect"));
            var advancement =
                    "advancement".equals(task.taskType())
                            ? Objects.requireNonNull(
                                    Bukkit.getAdvancement(
                                            NamespacedKey.fromString(values.get("key"))),
                                    "Missing advancement")
                            : null;
            return new WorkerTaskDisplay(
                    text,
                    icon,
                    amount,
                    Boolean.parseBoolean(glow),
                    "statistic".equals(task.taskType()),
                    potion == null ? null : PotionType.valueOf(potion.toUpperCase(Locale.ROOT)),
                    advancement,
                    artwork(task, icon, amount, advancement));
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException(
                    "Invalid Bingo display for " + task.taskId(), invalid);
        }
    }

    private static Art artwork(
            BingoTaskSpec task, Material icon, int amount, Advancement advancement) {
        var values = task.attributes();
        String key = values.getOrDefault("display.icon-key", values.get("display.entity"));
        Key image = key == null ? icon.key() : Key.key(key);
        boolean any = Boolean.parseBoolean(values.get("display.any-template"));
        return switch (task.taskType()) {
            case "statistic" -> {
                var statistic = Statistic.valueOf(values.get("statistic"));
                var subject =
                        key == null && values.containsKey("entity")
                                ? EntityType.valueOf(values.get("entity")).key()
                                : image;
                yield (p, slot) -> p.statistic(slot, subject, statistic, any, amount);
            }
            case "event" -> {
                String rawBadge = values.get("display.badge-key");
                Key badge = rawBadge == null ? null : Key.key(rawBadge);
                boolean check = Boolean.parseBoolean(values.get("display.green-check"));
                yield (p, slot) -> p.event(slot, image, badge, check, any, amount);
            }
            case "potion" -> {
                String effect = values.get("effect");
                yield (p, slot) -> p.potion(slot, image, icon.key().value(), effect, amount);
            }
            case "item_set" -> (p, slot) -> p.item(slot, image, Badge.ANY, amount);
            case "all_of" -> (p, slot) -> p.item(slot, image, Badge.ALL, amount);
            case "advancement" -> {
                var display = advancement.getDisplay();
                var frame = display == null ? null : display.frame();
                yield (p, slot) -> p.advancement(slot, image, frame);
            }
            case "item" -> (p, slot) -> p.item(slot, image, Badge.NONE, amount);
            default -> throw new IllegalArgumentException("Unknown task type " + task.taskType());
        };
    }

    public BingoTaskItems.Task menuItem(BingoTaskPresentation theme) {
        var display = advancement == null ? null : advancement.getDisplay();
        return new BingoTaskItems.Task(
                BingoTaskItems.icon(icon, display == null ? null : display.icon(), potion, theme),
                text.name(),
                text.lore(),
                amount,
                statistic,
                glows);
    }
}
