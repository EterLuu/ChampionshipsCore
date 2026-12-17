package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.gui.InventoryItems;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

final class WorkerSpectators {
    private static final float MIN_SPECTATOR_SPEED = 0.05F;
    private static final float MAX_SPECTATOR_SPEED = 1.0F;

    private final Plugin plugin;
    private final WorkerMatchSession session;
    private final WorkerSpectatorCleanup cleanup;
    private final NamespacedKey spectatorControlKey;
    private final SpectatorControlsPresentation controls;
    private final boolean legacy;
    private final Set<Integer> reserved;

    WorkerSpectators(
            WorkerMatchSession session, Plugin plugin, SpectatorControlsPresentation controls) {
        this.plugin = plugin;
        this.session = session;
        this.cleanup = new WorkerSpectatorCleanup(session);
        this.spectatorControlKey = new NamespacedKey(plugin, "spectator_control");
        var presentation = session.manifest().runtimeRules().presentation();
        this.controls = controls;
        reserved =
                Set.of(
                        controls.cardSlot(),
                        controls.slots().get("teleport"),
                        controls.slots().get("speed"));
        legacy =
                !presentation
                        .messages()
                        .containsKey(SpectatorControlsPresentation.PREFIX + "version");
    }

    void applySpectatorState(Player player) {
        PlayerSnapshot snapshot = session.participant(player.getUniqueId());
        if (snapshot == null
                || !session.currentSpectator(snapshot)
                || !session.connected(player, snapshot)) return;
        // Late viewers need their private sidebar before the periodic refresh.
        session.showSidebar(player, snapshot);
        if (!applyMode(player, snapshot)) return;
        var state = cleanup.claim(player, snapshot, true);
        if (state == null) return;
        applySpectatorControls(state);
        if (session.roundPrepared()) {
            var card = session.cards().spectatorCardItem(player);
            if (card != null)
                state.hotbar()
                        .put(
                                player.getInventory(),
                                controls.cardSlot(),
                                card,
                                reserved,
                                this::owned);
            player.updateInventory();
        }
        if (plugin instanceof BingoWorkerPlugin worker && worker.playerPackets() != null) {
            worker.playerPackets()
                    .bindControls(
                            player,
                            reserved,
                            input -> handleSpectatorControl(player, snapshot, input));
        }
    }

    boolean applyMode(Player player, PlayerSnapshot role) {
        if (role == null
                || !cleanup.apply(player, role, () -> SpectatorStateService.apply(player, true)))
            return false;
        if (plugin instanceof BingoWorkerPlugin worker && worker.playerPackets() != null)
            worker.playerPackets().refreshSpectatorScope(player);
        return true;
    }

    void clearMode(Player player) {
        cleanup.claim(player, null, false);
        SpectatorStateService.clear(player);
    }

    void handoffTo(WorkerSpectators next) {
        cleanup.handoffTo(next.cleanup);
    }

    void rebind(Player player, PlayerSnapshot previous, PlayerSnapshot next) {
        cleanup.rebind(player, previous, next);
    }

    void disconnected(Player player) {
        var state = cleanup.claim(player, null, false);
        if (state != null) restore(state);
    }

    void depart(Player player, PlayerSnapshot role, boolean retained) {
        var state = cleanup.claim(player, role, retained);
        if (state == null) return;
        if (retained) state.hotbar().clear(player.getInventory(), this::owned);
        else restore(state);
    }

    void close(PlatformScheduler scheduler, Predicate<PlayerSnapshot> current) {
        cleanup.close(scheduler, current, this::restore);
    }

    private void restore(WorkerSpectatorCleanup.Applied state) {
        Player player = state.player();
        if (player.getGameMode() == GameMode.SPECTATOR) {
            var original = state.original();
            player.setGameMode(original.mode());
            original.restoreFlags(player);
            original.effects().restore(player, PotionEffectType.NIGHT_VISION);
        }
        if (state.role().role() == ParticipantRole.SPECTATOR)
            state.hotbar().clear(player.getInventory(), this::owned);
    }

    private boolean owned(ItemStack item) {
        return item.hasItemMeta()
                && (item.getItemMeta()
                                .getPersistentDataContainer()
                                .has(spectatorControlKey, PersistentDataType.STRING)
                        || Integer.valueOf(WorkerCards.SPECTATOR_CARD_TEAM)
                                .equals(session.cards().boundCardTeam(item)));
    }

    private void handleSpectatorControl(
            Player player, PlayerSnapshot snapshot, SpectatorControlAction input) {
        if (!session.currentSpectator(snapshot) || !session.connected(player, snapshot)) return;
        ItemStack control = player.getInventory().getItem(input.slot());
        if (control == null || !owned(control)) return;
        if (input.slot() == controls.cardSlot()) {
            var cards = session.cards();
            if (!session.roundPrepared()
                    || !Integer.valueOf(WorkerCards.SPECTATOR_CARD_TEAM)
                            .equals(cards.boundCardTeam(control))) return;
            if (input.rightClick() || input.inventoryClick())
                cards.open(player, snapshot, cards.selectedTeam(snapshot.uuid()), session.board());
            else {
                cards.cycle(snapshot.uuid());
                session.requestSidebarUpdate();
                var item = cards.spectatorCardItem(player);
                if (item != null) player.getInventory().setItem(input.slot(), item);
            }
            return;
        }
        ItemMeta meta = control.getItemMeta();
        if (meta == null) return;
        String action =
                meta.getPersistentDataContainer()
                        .get(spectatorControlKey, PersistentDataType.STRING);
        if (action == null) return;
        if (action.equals("teleport")) {
            if (input.rightClick() || input.inventoryClick())
                session.travel().openSpectatorTargets(player);
            return;
        }
        if (action.equals("speed")) {
            var state = cleanup.claim(player, snapshot, true);
            if (state == null) return;
            float delta = input.rightClick() ? -.05F : .05F;
            player.setFlySpeed(
                    Math.max(
                            MIN_SPECTATOR_SPEED,
                            Math.min(MAX_SPECTATOR_SPEED, player.getFlySpeed() + delta)));
            applySpectatorControls(state);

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
        }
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

    private void applySpectatorControls(WorkerSpectatorCleanup.Applied state) {
        var player = state.player();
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
            state.hotbar()
                    .put(
                            player.getInventory(),
                            controls.slots().get(action),
                            item,
                            reserved,
                            this::owned);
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
