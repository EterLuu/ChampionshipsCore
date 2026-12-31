package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static ink.ziip.championshipscore.games.iamnotarobot.runtime.RobotSession.text;

import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkScene;
import ink.ziip.championshipscore.games.iamnotarobot.model.ButtonHunt.Button;
import ink.ziip.championshipscore.games.iamnotarobot.model.ButtonHunt.Color;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.RobotProps.Kind;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.title.Title;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

final class ParkButtons {
    private static final int HINT_DELAY = 90 * 20, HINT_INTERVAL = 5 * 20;
    private static final List<Kind> SAMPLES =
            List.of(Kind.PARK_FIRST, Kind.PARK_SECOND, Kind.PARK_THIRD);

    private final RobotProps props;
    final ParkScene scene;
    private final List<Target> targets = new ArrayList<>();
    private int found, nextHint;
    private boolean hinted, placed;

    private static final class Target {
        final Block block;
        final Material air;
        final Switch state;
        final Color color;
        final Kind kind;
        final ItemStack sample;

        Target(Block block, Button button, Kind kind) {
            this.block = block;
            air = block.getType();
            this.kind = kind;
            color = button.color();
            state = ParkScene.state(color.material, button.spot());
            sample = new ItemStack(color.material);
            sample.editMeta(
                    meta -> {
                        meta.displayName(LegacyText.component(text("park-sample", label())));
                        meta.lore(List.of(LegacyText.component(text("park-lore"))));
                    });
        }

        String label() {
            String name = text("park-" + RobotSession.key(color));
            return state.isPowered() ? text("park-checked", name) : name;
        }

        Sound click() {
            return switch (color) {
                case RED, ORANGE -> Sound.BLOCK_WOODEN_BUTTON_CLICK_ON;
                case BLACK -> Sound.BLOCK_STONE_BUTTON_CLICK_ON;
                case CYAN -> Sound.BLOCK_NETHER_WOOD_BUTTON_CLICK_ON;
                case PINK -> Sound.BLOCK_CHERRY_WOOD_BUTTON_CLICK_ON;
                case YELLOW -> Sound.BLOCK_BAMBOO_WOOD_BUTTON_CLICK_ON;
            };
        }
    }

    ParkButtons(ParkScene scene, RobotProps props) {
        this.scene = scene;
        this.props = props;
    }

    void prepare(List<Button> draw) {
        for (var button : draw)
            targets.add(
                    new Target(
                            scene.block(button.spot().cell()),
                            button,
                            SAMPLES.get(targets.size())));
    }

    private String colors() {
        return text(
                "park-colors",
                targets.get(0).label(),
                targets.get(1).label(),
                targets.get(2).label());
    }

    void open(List<Player> players, int tick) {
        placed = true;
        for (var target : targets) target.block.setBlockData(target.state, false);
        nextHint = tick + HINT_DELAY;
        for (var p : players) welcome(p);
    }

    void welcome(Player p) {
        String colors = colors();
        p.showTitle(Title.title(LegacyText.component(text("park")), LegacyText.component(colors)));
        RobotSession.tell(p, "park-start", text("park"), colors);
        give(p);
    }

    private void give(Player player) {
        for (var target : targets)
            if (!target.state.isPowered())
                props.give(player, target.kind, target.sample, RobotProps.SlotPolicy.HOTBAR);
    }

    void remove(Player player) {
        for (var kind : SAMPLES) props.recover(player, kind);
    }

    boolean hintDue(int tick) {
        return tick >= nextHint;
    }

    void tick(int tick, List<Player> present) {
        if (present.isEmpty()) return;
        if (tick % 20 < 2) {
            var progress = LegacyText.component(colors());
            for (var player : present) {
                give(player);
                CoreMessages.sendActionBar(player, progress);
            }
        }
        if (tick < nextHint) return;
        for (var player : present) {
            if (!hinted) RobotSession.tell(player, "park-hint");
            for (var target : targets) {
                if (target.state.isPowered()) continue;
                var at = target.block.getLocation().add(.5, .5, .5);
                player.playSound(at, Sound.BLOCK_NOTE_BLOCK_CHIME, .45f, 1.4f);
                player.spawnParticle(Particle.END_ROD, at, 1, 0, 0, 0, 0);
            }
        }
        hinted = true;
        nextHint = tick + HINT_INTERVAL;
    }

    boolean press(Block block, Player finder, List<Player> present, int tick) {
        if (!placed) return false;
        for (var target : targets) {
            if (!target.block.equals(block) || target.state.isPowered()) continue;
            String color = target.label();
            target.state.setPowered(true);
            block.setBlockData(target.state, false);
            found++;
            hinted = false;
            nextHint = tick + HINT_DELAY;
            var at = block.getLocation().add(.5, .5, .5);
            for (var player : present) {
                props.recover(player, target.kind);
                player.playSound(at, target.click(), .5f, .6f);
                player.spawnParticle(Particle.END_ROD, at, 8, .15, .15, .15, .025);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .3f, 1.25f);
                RobotSession.tell(player, "park-found", finder.getName(), color, found);
            }
            return true;
        }
        return false;
    }

    boolean complete() {
        return found == SAMPLES.size();
    }

    void reset() {
        if (placed) for (var target : targets) target.block.setType(target.air, false);
        placed = false;
    }
}
