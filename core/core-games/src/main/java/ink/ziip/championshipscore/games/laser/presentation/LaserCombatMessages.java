package ink.ziip.championshipscore.games.laser.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;

/** Both laser games use the same configured combat feedback and one-pass interpolation. */
public final class LaserCombatMessages {
    private LaserCombatMessages() {}

    /** Team-coloured name without the team label, so a kill fits on one default-width chat row. */
    public static String combatant(RuntimePlugin plugin, UUID player) {
        return combatant(
                plugin.getPlayerManager().getPlayerName(player),
                plugin.getTeamManager().getTeamByPlayer(player));
    }

    static String combatant(String name, @Nullable ChampionshipTeam team) {
        TextColor color = team == null ? null : TeamColors.parse(team.getColorCode());
        return color == null
                ? CoreMessages.formatPlayerNameOnly(name)
                : LegacyText.serialize(Component.text(name, color));
    }

    public static String elimination(
            LaserGun.HitRegion region, String attacker, String victim, String weapon) {
        return elimination(
                ink.ziip.championshipscore.spi.game.GameTypeEnum.LaserBox.toString(),
                region,
                attacker,
                victim,
                weapon);
    }

    public static String elimination(
            String gameName,
            LaserGun.HitRegion region,
            String attacker,
            String victim,
            String weapon) {
        return MessageTemplate.render(
                LaserGunItems.text(
                        region == LaserGun.HitRegion.HEAD
                                ? LaserBoxMessages.LASER_BOX_HEADSHOT
                                : LaserBoxMessages.LASER_BOX_HIT),
                Map.of(
                        "%game%",
                        gameName == null ? "" : gameName,
                        "%attacker%",
                        attacker,
                        "%victim%",
                        victim,
                        "%gun%",
                        weapon));
    }

    public static void showRespawn(Player player, int remainingTicks) {
        player.sendTitle(
                LegacyText.translateColorCodes(
                        LaserGunItems.text(LaserBoxMessages.LASER_BOX_RESPAWN_TITLE)),
                LegacyText.translateColorCodes(
                        MessageTemplate.render(
                                LaserGunItems.text(LaserBoxMessages.LASER_BOX_RESPAWN_SUBTITLE),
                                Map.of("%seconds%", Integer.toString((remainingTicks + 19) / 20)))),
                0,
                25,
                0);
    }

    public static void showDeathBeat(
            Player victim, @Nullable String killerName, boolean headshot, int remainingTicks) {
        int seconds = Math.max(1, (remainingTicks + 19) / 20);
        String subtitle =
                killerName == null || killerName.isBlank()
                        ? MessageConfig.codeText("games.common.laser.death-sub-env", seconds)
                        : MessageConfig.codeText(
                                headshot
                                        ? "games.common.laser.death-sub-headshot"
                                        : "games.common.laser.death-sub-killer",
                                killerName,
                                seconds);
        victim.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.common.laser.death-title")),
                LegacyText.translateColorCodes(subtitle),
                0,
                35,
                5);
    }

    public static void showRespawned(Player player) {
        player.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.common.laser.respawned-title")),
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.common.laser.respawned-sub")),
                0,
                20,
                5);
    }

    public static Component itemHint(String type, Component heldName) {
        String message =
                switch (type) {
                    case "grenade" -> LaserBoxMessages.LASER_BOX_ITEM_GRENADE;
                    case "strike" -> LaserBoxMessages.LASER_BOX_ITEM_STRIKE;
                    case "reveal" -> LaserBoxMessages.LASER_BOX_ITEM_REVEAL;
                    default -> LaserBoxMessages.LASER_BOX_ITEM_SHIELD;
                };
        return ComponentTemplates.render(LaserGunItems.text(message), Map.of("%item%", heldName))
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
