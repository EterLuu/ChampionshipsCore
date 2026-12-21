package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import com.destroystokyo.paper.profile.ProfileProperty;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.arena.PlayerDecoy;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamOverlay;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.datacomponent.item.ResolvableProfile;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scoreboard.Team;

import java.util.*;

final class BasinAppearance implements AutoCloseable {
    final BasinHotbar hotbar = new BasinHotbar();

    // Minecraft Heads #45953 (Cod), published by SNESBoi.
    private static final String SKIN =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvNGZlZWZmNGI3ZmNmY2U2OGIwZjc0ZGYwZGIwYWQwYzAxZjczMDFkMGM2ZDg5MzY5OWI0MDJiZDUwYmIzNzZiMCJ9fX0=";
    private static final Component FISH = Component.text("[🐟] ", NamedTextColor.YELLOW);
    private static final NamespacedKey KIT = new NamespacedKey("championshipscore", "hoty_uniform");
    static final NamespacedKey LOCATOR_GATE =
            new NamespacedKey("championshipscore", "hoty_locator_gate");
    private final String uniformId = UUID.randomUUID().toString();
    private final NativeTeamService teams = NativeTeamService.mainScoreboard();
    private final NativeTeamOverlay overlay = teams.newOverlay();
    private final Map<Team, Team> badges = new HashMap<>();

    void mark(Player p, ChampionshipTeam team) {
        equipCodHead(p);
        equipTeamBoots(p, team);

        Team original = teams.scoreboard().getEntryTeam(p.getName());
        Team badge =
                badges.computeIfAbsent(
                        original,
                        base -> {
                            String id =
                                    "cod"
                                            + UUID.randomUUID()
                                                    .toString()
                                                    .replace("-", "")
                                                    .substring(0, 12);
                            Team t = teams.scoreboard().registerNewTeam(id);
                            overlay.own(t);
                            t.prefix(FISH.append(base == null ? Component.empty() : base.prefix()));
                            if (base != null) {
                                t.suffix(base.suffix());
                                t.setAllowFriendlyFire(base.allowFriendlyFire());
                                t.setCanSeeFriendlyInvisibles(base.canSeeFriendlyInvisibles());
                                for (var option : Team.Option.values())
                                    t.setOption(option, base.getOption(option));
                            }
                            t.color(NamedTextColor.nearestTo(teamColor(team)));
                            return t;
                        });
        overlay.assign(p.getUniqueId(), p.getName(), badge);
    }

    private void equipCodHead(Player p) {
        ItemStack cap = new ItemStack(Material.PLAYER_HEAD);
        // The costume must transmit a waypoint like The Purple's space helmet.
        cap.unsetData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        cap.setData(
                DataComponentTypes.PROFILE,
                ResolvableProfile.resolvableProfile()
                        .addProperty(new ProfileProperty("textures", SKIN)));
        cap.setData(
                DataComponentTypes.EQUIPPABLE,
                Equippable.equippable(EquipmentSlot.HEAD)
                        .cameraOverlay(Key.key("minecraft:misc/powder_snow_outline"))
                        .swappable(false));
        label(cap);
        p.getInventory().setHelmet(cap);
    }

    private void equipTeamBoots(Player player, ChampionshipTeam team) {
        if (team == null) return;
        Color dye = Color.fromRGB(teamColor(team).value());
        var boots = team.getBoots();
        boots.editMeta(LeatherArmorMeta.class, meta -> meta.setColor(dye));
        label(boots);
        player.getInventory().setBoots(boots);
    }

    /** Hides all visible uniform and passive armor pieces during active holder stealth. */
    void hideHolderArmor(Player p) {
        clearUniformPieces(p);
        hotbar.syncPassiveArmor(p, true);
    }

    /** Restores the Cod head, team boots, and passive armor when holder stealth ends. */
    void restoreHolderArmor(Player p, ChampionshipTeam team) {
        equipCodHead(p);
        equipTeamBoots(p, team);
        hotbar.syncPassiveArmor(p, false);
    }

    /**
     * Gates a gameplay participant's Locator Bar reception without altering spectators or
     * session-level locator audience contracts.
     */
    static void setLocatorReceive(Player p, boolean enabled) {
        if (p == null) return;
        applyLocatorModifier(p.getAttribute(Attribute.WAYPOINT_RECEIVE_RANGE), enabled);
    }

    static void applyLocatorModifier(AttributeInstance receive, boolean enabled) {
        if (receive == null) return;
        if (enabled) {
            receive.removeModifier(LOCATOR_GATE);
        } else if (receive.getModifier(LOCATOR_GATE) == null) {
            receive.addTransientModifier(
                    new AttributeModifier(
                            LOCATOR_GATE, -1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
    }

    static TextColor teamColor(ChampionshipTeam team) {
        if (team == null) return NamedTextColor.WHITE;
        String code = team.getColorCode();
        if (code.matches("[0-9A-Fa-f]{6}")) return TextColor.fromHexString("#" + code);
        var configured = LegacyText.component(code + "x").color();
        return configured != null
                ? configured
                : NativeTeamService.resolveNamedColor(team.getColorName(), code);
    }

    void release(UUID player) {
        overlay.release(player);
    }

    public void close() {
        overlay.close();
        badges.clear();
    }

    void teamKit(Player player, ChampionshipTeam team) {
        if (team == null) return;
        Color dye = Color.fromRGB(teamColor(team).value());
        var helmet = team.getHelmet();
        helmet.editMeta(LeatherArmorMeta.class, meta -> meta.setColor(dye));
        label(helmet);
        player.getInventory().setHelmet(helmet);
        equipTeamBoots(player, team);
        hotbar.syncPassiveArmor(player, false);
    }

    private void label(ItemStack piece) {
        piece.editPersistentDataContainer(
                data -> data.set(KIT, PersistentDataType.STRING, uniformId));
    }

    private void clearUniformPieces(Player p) {
        var inv = p.getInventory();
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.FEET)) {
            var item = inv.getItem(slot);
            if (item != null
                    && uniformId.equals(
                            item.getPersistentDataContainer()
                                    .get(KIT, PersistentDataType.STRING))) {
                inv.setItem(slot, null);
            }
        }
    }

    void clearKit(Player p) {
        hotbar.clear(p);
        clearUniformPieces(p);
        setLocatorReceive(p, true);
    }

    static void copy(Player source, Mannequin model, ChampionshipTeam team, boolean marked) {
        var name = Component.text(source.getName(), teamColor(team));
        PlayerDecoy.copyAppearance(source, model, marked ? FISH.append(name) : name);
    }
}
