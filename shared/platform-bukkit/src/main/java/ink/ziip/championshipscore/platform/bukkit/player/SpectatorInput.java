package ink.ziip.championshipscore.platform.bukkit.player;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Client;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.*;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAcknowledgeBlockChanges;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetCursorItem;

import java.util.Set;
import java.util.function.Consumer;

/** Packet-only inputs. No Bukkit lookup is needed to acknowledge client predictions. */
record SpectatorInput(boolean resync, SpectatorControlAction action) {
    static final SpectatorInput BLOCK = new SpectatorInput(false, null);
    static final SpectatorInput SYNC = new SpectatorInput(true, null);

    record Controls(Set<Integer> slots, Consumer<SpectatorControlAction> handler) {
        Controls {
            slots = Set.copyOf(slots);
        }
    }

    static SpectatorInput receive(
            PacketReceiveEvent event, boolean menu, int slot, Controls controls) {
        if (!(event.getPacketType() instanceof Client type)) return null;
        return switch (type) {
            case CLICK_WINDOW -> {
                var click = new WrapperPlayClientClickWindow(event);
                var input =
                        click(
                                menu,
                                click.getWindowId(),
                                click.getSlot(),
                                click.getWindowClickType()
                                        == WrapperPlayClientClickWindow.WindowClickType.PICKUP,
                                click.getButton(),
                                controls);
                if (input != null)
                    event.getUser().sendPacket(new WrapperPlayServerSetCursorItem(ItemStack.EMPTY));
                yield input;
            }
            case PLAYER_DIGGING -> {
                acknowledge(event, new WrapperPlayClientPlayerDigging(event).getSequence());
                yield SYNC;
            }
            case USE_ITEM -> {
                var packet = new WrapperPlayClientUseItem(event);
                acknowledge(event, packet.getSequence());
                yield use(
                        menu, slot, packet.getHand() == InteractionHand.MAIN_HAND, true, controls);
            }
            case PLAYER_BLOCK_PLACEMENT -> {
                var packet = new WrapperPlayClientPlayerBlockPlacement(event);
                acknowledge(event, packet.getSequence());
                yield use(
                        menu, slot, packet.getHand() == InteractionHand.MAIN_HAND, true, controls);
            }
            case PUNCH -> use(menu, slot, true, false, controls);
            case ANIMATION ->
                    use(
                            menu,
                            slot,
                            new WrapperPlayClientAnimation(event).getHand()
                                    == InteractionHand.MAIN_HAND,
                            false,
                            controls);
            default -> mutation(type);
        };
    }

    static SpectatorInput mutation(Client type) {
        return switch (type) {
            case INTERACT_ENTITY,
                    ATTACK,
                    STEER_VEHICLE,
                    STEER_BOAT,
                    VEHICLE_MOVE,
                    SPECTATE,
                    SPECTATE_ENTITY,
                    CHANGE_GAME_MODE,
                    UPDATE_SIGN ->
                    BLOCK;
            case CREATIVE_INVENTORY_ACTION,
                    PICK_ITEM,
                    PICK_ITEM_FROM_BLOCK,
                    PICK_ITEM_FROM_ENTITY,
                    CLICK_WINDOW_BUTTON,
                    CRAFT_RECIPE_REQUEST,
                    SLOT_STATE_CHANGE,
                    SELECT_BUNDLE_ITEM,
                    EDIT_BOOK ->
                    SYNC;
            default -> null;
        };
    }

    private static void acknowledge(PacketReceiveEvent event, int sequence) {
        if (sequence >= 0)
            event.getUser().sendPacket(new WrapperPlayServerAcknowledgeBlockChanges(sequence));
    }

    static SpectatorInput click(
            boolean menu, int window, int rawSlot, boolean pickup, int button, Controls controls) {
        if (window != 0 && menu) return null;
        int slot = rawSlot - 36;
        if (window != 0 || menu || !pickup || button < 0 || button > 1 || !bound(slot, controls))
            return SYNC;
        return new SpectatorInput(true, new SpectatorControlAction(slot, button == 1, true));
    }

    static SpectatorInput use(
            boolean menu, int slot, boolean mainHand, boolean rightClick, Controls controls) {
        if (menu || !mainHand || !bound(slot, controls)) return rightClick ? SYNC : BLOCK;
        return new SpectatorInput(rightClick, new SpectatorControlAction(slot, rightClick, false));
    }

    private static boolean bound(int slot, Controls controls) {
        return slot >= 0 && slot <= 8 && controls != null && controls.slots.contains(slot);
    }
}
