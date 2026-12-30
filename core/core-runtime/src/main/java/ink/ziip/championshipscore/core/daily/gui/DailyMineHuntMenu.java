package ink.ziip.championshipscore.core.daily.gui;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.queue.DailyMineHuntPreferences;
import ink.ziip.championshipscore.core.gui.GuiMenu;
import ink.ziip.championshipscore.core.gui.MenuId;
import ink.ziip.championshipscore.minehunt.rules.MineHuntPreference;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A private view bound to one connection and one pre-start roster. */
public final class DailyMineHuntMenu extends GuiMenu {
    private static final MenuId SCREEN = MenuId.DAILY_MINEHUNT_FACTIONS;
    private final Player player;
    private final DailyMineHuntPreferences preferences;
    private final Map<Integer, MineHuntPreference> targets;

    private DailyMineHuntMenu(Player player, DailyMineHuntPreferences preferences) {
        super(player.getUniqueId());
        this.player = player;
        this.preferences = preferences;
        var screen = menu(SCREEN, 27, "", List.of());
        targets = targets(screen.size());
        inventory = Bukkit.createInventory(this, screen.size(), screen.title());
        render();
    }

    public static boolean open(Player player, DailyMineHuntPreferences preferences) {
        if (preferences == null
                || preferences.seconds() <= 0
                || preferences.preference(player.getUniqueId()) == null) return false;
        var menu = new DailyMineHuntMenu(player, preferences);
        player.openInventory(menu.inventory);
        return true;
    }

    public static void update(Player player, DailyMineHuntPreferences preferences) {
        if (player.getOpenInventory().getTopInventory().getHolder()
                        instanceof DailyMineHuntMenu menu
                && menu.preferences == preferences
                && menu.player == player) {
            if (preferences.seconds() <= 0 || preferences.preference(menu.viewer) == null)
                player.closeInventory();
            else menu.render();
        }
    }

    public void click(Player actor, int slot) {
        MineHuntPreference choice = targets.get(slot);
        if (actor != player
                || choice == null
                || player.getOpenInventory().getTopInventory().getHolder() != this
                || !preferences.choose(viewer, choice)) return;
        render();
        clickSound(player, 1.2F);
    }

    /** Capture click targets once so configuration reloads cannot redirect a pending click. */
    static Map<Integer, MineHuntPreference> targets(int size) {
        var defaults = size >= 18 ? slots(11, 13, 15) : size >= 9 ? slots(2, 4, 6) : slots(0, 1, 2);
        var slots = new HashMap<Integer, MineHuntPreference>();
        for (var option : defaults.entrySet()) {
            int slot = GuiConfig.slot(path(option.getValue()) + ".slot", option.getKey());
            if (slot < 0 || slot >= size || slots.put(slot, option.getValue()) != null)
                return defaults;
        }
        return Map.copyOf(slots);
    }

    private static Map<Integer, MineHuntPreference> slots(int runner, int random, int hunter) {
        return Map.of(
                runner, MineHuntPreference.RUNNER,
                random, MineHuntPreference.RANDOM,
                hunter, MineHuntPreference.HUNTER);
    }

    private static String path(MineHuntPreference preference) {
        return SCREEN.path() + "." + preference.name().toLowerCase(java.util.Locale.ROOT);
    }

    private void render() {
        targets.forEach(
                (slot, preference) -> {
                    boolean selected = preferences.preference(viewer) == preference;
                    var spec = option(preference, selected, preferences.seconds());
                    inventory.setItem(
                            slot, item(spec.material(), spec.title(), spec.lore(), selected));
                });
    }

    static GuiConfig.ItemSpec option(MineHuntPreference preference, boolean selected, int seconds) {
        String state =
                selected
                        ? MessageConfig.codeText("games.MineHunt.preference-selected")
                        : MessageConfig.codeText("games.MineHunt.preference-pick");
        return GuiConfig.item(
                path(preference), Map.of("seconds", seconds, "state", LegacyText.component(state)));
    }
}
