package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.gui.InventoryItems;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;

final class WorkerSpectators {
    private static final float MIN_SPECTATOR_SPEED = 0.05F;
    private static final float MAX_SPECTATOR_SPEED = 1.0F;

    private final WorkerMatchSession session;
    private final NamespacedKey spectatorControlKey;
    private final SpectatorControlsPresentation controls;
    private final boolean legacy;

    WorkerSpectators(
            WorkerMatchSession session, Plugin plugin, SpectatorControlsPresentation controls) {
        this.session = session;
        this.spectatorControlKey = new NamespacedKey(plugin, "spectator_control");
        var presentation = session.manifest().runtimeRules().presentation();
        this.controls = controls;
        legacy =
                !presentation
                        .messages()
                        .containsKey(SpectatorControlsPresentation.PREFIX + "version");
    }

    int cardSlot() {
        return controls.cardSlot();
    }

    void applySpectatorState(Player player) {
        PlayerSnapshot snapshot = session.participant(player.getUniqueId());
        if (snapshot == null
                || !session.currentSpectator(snapshot)
                || !session.connected(player, snapshot)) return;
        // Late viewers need their private sidebar before the periodic refresh.
        session.showSidebar(player, snapshot);
        SpectatorStateService.apply(player, true);
        applySpectatorControls(player);
        if (session.roundPrepared()) session.cards().ensureSpectatorCards(player);
    }

    boolean handleSpectatorControl(Player player, ItemStack control, boolean rightClick) {
        PlayerSnapshot snapshot = session.participant(player.getUniqueId());
        if (snapshot == null
                || !session.currentSpectator(snapshot)
                || !session.connected(player, snapshot)
                || control == null) return false;
        ItemMeta meta = control.getItemMeta();
        if (meta == null) return false;
        String action =
                meta.getPersistentDataContainer()
                        .get(spectatorControlKey, PersistentDataType.STRING);
        if (action == null) return false;
        if (action.equals("teleport")) {
            if (rightClick) session.travel().openSpectatorTargets(player);
            return true;
        }
        if (action.equals("speed")) {
            float delta = rightClick ? -.05F : .05F;
            player.setFlySpeed(
                    Math.max(
                            MIN_SPECTATOR_SPEED,
                            Math.min(MAX_SPECTATOR_SPEED, player.getFlySpeed() + delta)));
            applySpectatorControls(player);

            Component feedback =
                    InventoryItems.text(
                            controls.speedFeedback(),
                            spectatorControlValues(session.manifest(), player));
            if (legacy)
                feedback =
                        legacyControlStyle(
                                session.message(
                                        "spectator.speed.feedback",
                                        "%speed%",
                                        spectatorSpeed(player)),
                                "speed.feedback");
            spectatorFeedback(player, feedback, delta > 0 ? 1.25F : 0.8F);
            return true;
        }
        return false;
    }

    static Component legacyControlStyle(Component text, String style) {
        return text.style(
                text.style()
                        .merge(
                                LegacyText.component(
                                                SpectatorControlsPresentation.legacyStyle(style))
                                        .style(),
                                net.kyori.adventure.text.format.Style.Merge.Strategy.ALWAYS));
    }

    private void applySpectatorControls(Player player) {

        var values = spectatorControlValues(session.manifest(), player);
        for (String action : SpectatorControlsPresentation.CONTROLS) {
            ItemStack item;
            if (legacy) {
                var template = controls.items().get(action);
                var name =
                        legacyControlStyle(
                                action.equals("speed")
                                        ? session.message(
                                                "spectator.speed.name",
                                                "%speed%",
                                                spectatorSpeed(player))
                                        : session.message("spectator.teleport.name"),
                                action + ".title");
                List<Component> lore =
                        action.equals("teleport")
                                ? List.of(
                                        legacyControlStyle(
                                                session.message("spectator.teleport.hint"),
                                                "teleport.hint"))
                                : List.of(
                                        legacyControlStyle(
                                                session.message("spectator.speed.faster"),
                                                "speed.faster"),
                                        legacyControlStyle(
                                                session.message("spectator.speed.slower"),
                                                "speed.slower"));
                item = spectatorControl(InventoryItems.material(template), action, name, lore);
            } else {
                item = InventoryItems.render(controls.items().get(action), values);
                item.editMeta(
                        meta ->
                                meta.getPersistentDataContainer()
                                        .set(
                                                spectatorControlKey,
                                                PersistentDataType.STRING,
                                                action));
            }
            player.getInventory().setItem(controls.slots().get(action), item);
        }
    }

    private ItemStack spectatorControl(
            Material material, String action, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(
                name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        meta.lore(
                lore.stream()
                        .map(
                                line ->
                                        line.decorationIfAbsent(
                                                TextDecoration.ITALIC, TextDecoration.State.FALSE))
                        .toList());
        meta.getPersistentDataContainer()
                .set(spectatorControlKey, PersistentDataType.STRING, action);
        item.setItemMeta(meta);
        return item;
    }

    private static String spectatorSpeed(Player player) {
        return Math.round(player.getFlySpeed() * 100F) + "%";
    }

    static Map<String, String> spectatorControlValues(MatchManifest manifest, Player player) {
        return Map.of(
                "%speed%", spectatorSpeed(player),
                "%prefix%",
                        manifest.runtimeRules()
                                .presentation()
                                .messages()
                                .getOrDefault("prefix", ""));
    }

    private static void spectatorFeedback(Player player, Component message, float pitch) {
        player.sendActionBar(message);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, pitch);
    }
}
