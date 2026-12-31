package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.ChampionshipPermissions;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;

import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Only successful world changes grant a read-only visit. A dialog answer never grants ownership.
 */
final class StudioVisits {
    private final RuntimePlugin plugin;
    private final PrepareSessionManager manager;

    StudioVisits(RuntimePlugin plugin, PrepareSessionManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    private StudioVisit visit(Player player) {
        var actor = plugin.getGameManager().presence().presenceOf(player.getUniqueId());
        return actor.editor() instanceof StudioVisit visit && visit.player == player ? visit : null;
    }

    private boolean eligible(Player player) {
        var id = player.getUniqueId();
        return player.isOnline()
                && plugin.getServer().getPlayer(id) == player
                && player.hasPermission(ChampionshipPermissions.ADMIN)
                && !plugin.getGameManager().reservedOutsideMatch(id);
    }

    boolean mayEnter(Player player, World world) {
        var session = manager.getSession(player);
        if (session != null)
            return session.getTarget() instanceof TemplateEditorTarget target
                    && target.owns(world)
                    && manager.currentConnection(player, session);
        return eligible(player)
                && (!plugin.getGameManager().presence().isOccupied(player.getUniqueId())
                        || visit(player) != null)
                && manager.ownerOf(world) != null;
    }

    void reconnect(Player player) {
        var id = player.getUniqueId();
        if (plugin.getServer().getPlayer(id) != player) return;
        var presence = plugin.getGameManager().presence();
        if (presence.presenceOf(id).editor() instanceof StudioVisit stale && stale.player != player)
            presence.exitEditor(id, stale);
        arrived(player);
    }

    void arrived(Player player) {
        var world = player.getWorld();
        var previous = visit(player);
        if (previous != null && previous.world == world) return;
        if (previous != null) remove(player);
        if (!EphemeralWorldClone.edit(world.getName()) || manager.getSession(player) != null)
            return;
        var owner = manager.ownerOf(world);
        if (owner == null
                || !eligible(player)
                || !plugin.getGameManager()
                        .presence()
                        .enterEditor(player.getUniqueId(), new StudioVisit(player, owner))) {
            plugin.getServer()
                    .getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                if (player.isOnline()
                                        && player.getWorld() == world
                                        && !manager.isEditing(player.getUniqueId())) leave(player);
                            });
            return;
        }
        manager.refreshSidebar(player);
        var arrival = visit(player);
        plugin.getServer()
                .getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (visit(player) == arrival) open(player);
                        });
    }

    private boolean active(Player player, StudioVisit visit) {
        return visit != null
                && visit.world == player.getWorld()
                && eligible(player)
                && manager.ownerOf(visit.world) == visit.owner;
    }

    PrepareSession builder(Player player) {
        var visit = visit(player);
        if (visit == null
                || !visit.building()
                || !active(player, visit)
                || !manager.allowsBuilding(visit.owner)) return null;
        return visit.owner;
    }

    boolean open(Player player) {
        var visit = visit(player);
        if (visit == null) return false;
        if (!active(player, visit)) return true;
        var token = visit.prompt();
        var body =
                ComponentTemplates.render(
                        MessageConfig.codeText("studio.visit.description"),
                        Map.of("%map%", Component.text(visit.getAreaName())));
        var base =
                DialogBase.builder(
                                LegacyText.component(MessageConfig.codeText("studio.visit.title")))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .body(List.of(DialogBody.plainMessage(body)))
                        .build();
        var join = button(token, true, MessageConfig.codeText("studio.visit.join"));
        var watch = button(token, false, MessageConfig.codeText("studio.visit.watch"));
        player.showDialog(
                Dialog.create(
                        factory ->
                                factory.empty()
                                        .base(base)
                                        .type(DialogType.confirmation(join, watch))));
        return true;
    }

    private ActionButton button(UUID token, boolean join, String label) {
        var action =
                DialogAction.customClick(
                        (response, audience) -> {
                            if (audience instanceof Player player && plugin.isEnabled())
                                plugin.getServer()
                                        .getScheduler()
                                        .runTask(plugin, () -> choose(player, token, join));
                        },
                        ClickCallback.Options.builder().uses(1).build());
        return ActionButton.create(LegacyText.component(label), null, 135, action);
    }

    void choose(Player player, UUID token, boolean join) {
        var visit = visit(player);
        if (!active(player, visit) || !visit.choose(token, join)) return;
        if (!join) player.closeInventory();
        CoreMessages.sendAdminInfo(
                player,
                MessageConfig.codeText(join ? "studio.visit.joined" : "studio.visit.watching"));
    }

    boolean exit(Player player) {
        if (visit(player) == null) return false;
        leave(player);
        return true;
    }

    private void leave(Player player) {
        var lobby = CCConfig.lobbyLocation();
        if (lobby == null
                || lobby.getWorld() == null
                || lobby.getWorld() == player.getWorld()
                || !player.teleport(lobby))
            CoreMessages.sendAdminError(
                    player, MapEditorMessages.MAP_EDITOR_SESSION_TELEPORT_FAILED);
    }

    void remove(Player player) {
        var visit = visit(player);
        if (visit == null) return;
        plugin.getGameManager().presence().exitEditor(player.getUniqueId(), visit);
        manager.refreshSidebar(player);
    }

    void end(PrepareSession session) {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            var visit = visit(player);
            if (visit != null && visit.owner == session) remove(player);
        }
    }
}
