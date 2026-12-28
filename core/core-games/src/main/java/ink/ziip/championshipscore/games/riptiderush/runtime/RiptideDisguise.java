package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait;

import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.Nullable;

/** Crews see one another only as a pair of boots in the team color. */
final class RiptideDisguise {
    private RiptideDisguise() {}

    static void wear(Player player, @Nullable ChampionshipTeam team, KitAndEquipmentTrait kits) {
        if (team != null) kits.armor(player, team, KitAndEquipmentTrait.Armor.BOOTS);
        player.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.INVISIBILITY,
                        PotionEffect.INFINITE_DURATION,
                        0,
                        false,
                        false,
                        false));
    }
}
