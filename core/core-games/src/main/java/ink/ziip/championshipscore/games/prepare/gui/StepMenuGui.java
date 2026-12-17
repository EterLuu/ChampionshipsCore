package ink.ziip.championshipscore.games.prepare.gui;

import ink.ziip.championshipscore.core.config.message.ConfiguredGui;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.gui.MenuId;
import ink.ziip.championshipscore.core.gui.MenuLayout;
import ink.ziip.championshipscore.games.prepare.PrepareKeys;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Existing subeditors return through this entry point. */
public final class StepMenuGui {
    private static final String MENU_PATH = MenuId.MAP_EDITOR_STEP_LIST.path();

    private StepMenuGui() {}

    public static void open(Player player, PrepareSession session) {
        StudioInspectorGui.open(player, session);
    }

    static MenuLayout layout(int size) {
        return MenuLayout.load(
                MENU_PATH, size, MenuLayout.range(9, 45), List.of(), StudioInspectorGui.CONTROLS);
    }

    static ItemStack stepItem(
            @NotNull PrepareSession session, @NotNull PrepareStep step, int number) {
        boolean set = step.isSet(session);
        int count = step.captureType() == StepCaptureType.LIST ? step.listCount(session) : 0;
        String stateKey =
                switch (step.captureType()) {
                    case STAMP -> session.isStamped() ? "stamped" : "unstamped";
                    case LIST -> set ? "set-list" : "unset";
                    default -> set ? "set" : "unset";
                };
        String state =
                step.stateText(session) != null
                        ? step.stateText(session)
                        : GuiConfig.text(
                                MENU_PATH + ".items.step.states." + stateKey + ".title",
                                Map.of("count", count));
        String action =
                GuiConfig.text(
                        MENU_PATH
                                + ".items.step.actions."
                                + step.captureType()
                                        .name()
                                        .toLowerCase(Locale.ROOT)
                                        .replace('_', '-')
                                + ".title");
        ItemStack fallback = PrepareKeys.item(step.icon(), Component.empty(), List.of());
        // The step state is rendered in the lore. Passing it to ConfiguredGui would replace the
        // complete
        // title with the state's short label and hide the step number/name.
        ItemStack item =
                ConfiguredGui.item(
                        MENU_PATH + ".items.step",
                        null,
                        Map.of(
                                "number", number,
                                "title", step.displayName(),
                                "description", step.description(),
                                "count", count,
                                "state", RichMessageFormat.component(state),
                                "action", RichMessageFormat.component(action)),
                        fallback);
        boolean region =
                step.captureType() == StepCaptureType.WE_SELECTION
                        || step.key().equals("countdown_block_disappearance");
        if (session.sandbox() && (region || step.captureType() == StepCaptureType.STAND_AND_RUN)) {
            var lore = new java.util.ArrayList<Component>();
            if (item.lore() != null) lore.addAll(item.lore());
            lore.add(
                    Component.text(
                            region && !step.key().equals("golden_display")
                                    ? GuiConfig.text(
                                            "map-editor.menus.step-list.labels.inspect-region")
                                    : GuiConfig.text(
                                            "map-editor.menus.step-list.labels.inspect-point"),
                            net.kyori.adventure.text.format.NamedTextColor.AQUA));
            if (step.key().equals("introduction_spawn"))
                lore.add(
                        Component.text(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.labels.inherit-spectator")));
            item.lore(lore);
        }
        PrepareKeys.setStep(item, step.key());
        return item;
    }
}
