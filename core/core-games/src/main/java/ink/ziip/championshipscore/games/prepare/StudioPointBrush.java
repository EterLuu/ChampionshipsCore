package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.prepare.gui.ListStepGui;
import ink.ziip.championshipscore.games.prepare.step.ListStep;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Borrows a single hotbar slot for the duration of a list editing gesture. */
public record StudioPointBrush(PrepareStep step, int slot, ItemStack stashed) {
    static final String ACTION = "point-brush";

    static boolean matches(ItemStack item) {
        return ACTION.equals(PrepareKeys.actionOf(item));
    }

    public static void start(Player player, PrepareSession session, PrepareStep step) {
        if (session.pointBrush() != null) return;
        var rod = StudioWorkbench.tool(ACTION, Material.BLAZE_ROD);
        player.closeInventory();
        var inv = player.getInventory();
        int slot = inv.getHeldItemSlot();
        session.activatePointBrush(step, slot, inv.getItem(slot));
        inv.setItem(slot, rod);
        prompt(player, step.listCount(session));
    }

    void capture(Player player, PrepareSession session, boolean add) {
        int count = step.listCount(session);
        var message =
                add
                        ? step.listAdd(session, player)
                        : count == 0 ? null : step.listRemove(session, player, count - 1);
        int next = step.listCount(session);
        if (count == next) {
            if (message != null) player.sendMessage(message);
        } else {
            var at =
                    add && step instanceof ListStep points ? points.point(session, next - 1) : null;
            if (at == null) at = player.getLocation();
            player.playSound(
                    at,
                    add ? "minecraft:entity.experience_orb.pickup" : "minecraft:ui.button.click",
                    0.35f,
                    add ? 1.5f : 0.8f);
            if (add) player.spawnParticle(Particle.HAPPY_VILLAGER, at, 6, 0.18, 0.2, 0.18, 0);
        }
        prompt(player, next);
    }

    private static void prompt(Player player, int count) {
        player.sendActionBar(
                LegacyText.component(MessageConfig.codeText("studio.template.brush", count)));
    }

    static void finish(
            PrepareSessionManager manager, Player player, PrepareSession session, boolean reopen) {
        var brush = session.pointBrush();
        if (brush == null) return;
        var inv = player.getInventory();
        int slot = brush.slot();
        var existing = inv.getItem(slot);
        if (!matches(existing)) {
            for (int i = 0; i < inv.getSize(); i++)
                if (matches(inv.getItem(i))) inv.setItem(i, null);
            if (existing != null && existing.getType() != Material.AIR) slot = inv.firstEmpty();
        }
        if (slot >= 0) inv.setItem(slot, brush.stashed());
        else if (brush.stashed() != null)
            player.getWorld().dropItem(player.getLocation(), brush.stashed());
        session.clearPointBrush();
        if (reopen && manager.currentConnection(player, session))
            ListStepGui.open(manager, player, session, brush.step());
    }
}
