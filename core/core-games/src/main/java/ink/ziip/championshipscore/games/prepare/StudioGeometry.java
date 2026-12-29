package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Read-only bindings used for both inspection and the particle preview. */
public final class StudioGeometry {
    private StudioGeometry() {}

    public static Location point(BaseGameConfig config, String key) {
        if (key.equals("introduction_spawn")) return config.getIntroductionSpawnPoint();
        if (key.equals("spectator_spawn") || key.equals("spectator"))
            return config.getSpectatorSpawnPoint();
        return switch (config) {
            case AceRaceConfig c -> key.equals("start_spawn") ? c.getStartSpawnPoint() : null;
            case BattleBoxConfig c ->
                    switch (key) {
                        case "right_spawn" -> c.getRightSpawnPoint();
                        case "left_spawn" -> c.getLeftSpawnPoint();
                        case "right_prepare_spot" -> c.getRightPrepareSpot();
                        case "left_prepare_spot" -> c.getLeftPrepareSpot();
                        default -> null;
                    };
            case LaserBoxConfig c ->
                    switch (key) {
                        case "right-spawn" -> c.getRightSpawnPoint();
                        case "left-spawn" -> c.getLeftSpawnPoint();
                        default -> null;
                    };
            case ParkourTagConfig c ->
                    switch (key) {
                        case "left_prepare_spot" -> c.getLeftPrepareSpot();
                        case "left_chaser_button" -> c.getLeftChaserButton();
                        case "left_chaser_spawn" -> c.getLeftAreaChaserSpawnPoint();
                        case "right_prepare_spot" -> c.getRightPrepareSpot();
                        case "right_chaser_button" -> c.getRightChaserButton();
                        case "right_chaser_spawn" -> c.getRightAreaChaserSpawnPoint();
                        default -> null;
                    };
            case ParkourWarriorConfig c ->
                    key.equals("player_spawn") ? c.getPlayerSpawnPoint() : null;
            case TNTRunConfig c -> key.equals("copy_spawn") ? c.getCopySpawn() : null;
            case HotyCodyDuskyConfig c ->
                    key.equals("player_spawn") ? c.getPlayerSpawnPoint() : null;
            case FrostHunterConfig c -> key.equals("boundary_center") ? c.getBorderCenter() : null;
            case SkyIslandConfig c ->
                    key.equals("boundary_center") ? c.getBoundaryCenterPoint() : null;
            case SulfurSoccerConfig c -> key.equals("ball") ? c.getBallSpawnPoint() : null;
            case CraftingFeastConfig c ->
                    switch (key) {
                        case "spawn" -> c.getSpawn();
                        case "entrance" -> c.getEntrance();
                        case "aisle" -> c.getAisle();
                        case "order-counter" -> c.getOrderCounter();
                        case "order-board" -> c.getOrderBoard();
                        default -> null;
                    };
            case BuildMartConfig c ->
                    switch (key) {
                        case "hub_portal" -> c.getHubPortalPoint();
                        case "golden_display" -> c.getGoldenDisplayPoint();
                        default ->
                                key.startsWith("base_") && c.hasBaseLocation(key.substring(5))
                                        ? c.runtimePoint(
                                                c.getConfiguration()
                                                        .get("base." + key.substring(5)))
                                        : null;
                    };
            case DodgeboltConfig c ->
                    switch (key) {
                        case "left_arrow" -> c.runtimePoint(c.getLeftArrowSpawnPoint());
                        case "right_arrow" -> c.runtimePoint(c.getRightArrowSpawnPoint());
                        default -> null;
                    };
            default -> null;
        };
    }

    public static StudioRegion region(PrepareSession session, String key) {
        var config = session.getTarget().config();
        switch (key) {
            case "area_pos", "boundary", "field", "area":
                return StudioRegion.of(config.getAreaPos1(), config.getAreaPos2());
            case "schematic", "base_schematic":
                return session.replication().source();
            case "countdown_block_disappearance":
                return StudioRegion.of(
                        config.getCountdownBlockDisappearancePos1(),
                        config.getCountdownBlockDisappearancePos2());
        }
        return switch (config) {
            case BuildMartConfig c -> {
                if (key.equals("hub")) yield StudioRegion.of(c.getHubPos1(), c.getHubPos2());
                if (!key.startsWith("base_") || key.equals("base_portal")) yield null;
                var loc = point(c, key);
                if (loc == null) yield null;
                int span = key.contains("submit") ? 0 : 6;
                yield StudioRegion.of(
                        loc.toVector(), loc.toVector().add(new Vector(span, 0, span)));
            }
            case BattleBoxConfig c ->
                    switch (key) {
                        case "wool_pos" -> StudioRegion.of(c.getWoolPos1(), c.getWoolPos2());
                        default -> null;
                    };
            case AceRaceConfig c ->
                    switch (key) {
                        case "start_line" ->
                                StudioRegion.of(c.getStartLinePos1(), c.getStartLinePos2());
                        case "finish_line" ->
                                StudioRegion.of(c.getFinishLinePos1(), c.getFinishLinePos2());
                        default -> null;
                    };
            case ParkourTagConfig c ->
                    switch (key) {
                        case "right_area_pos" ->
                                StudioRegion.of(c.getRightAreaAreaPos1(), c.getRightAreaAreaPos2());
                        case "left_area_pos" ->
                                StudioRegion.of(c.getLeftAreaAreaPos1(), c.getLeftAreaAreaPos2());
                        default -> null;
                    };
            case TGTTOSConfig c ->
                    switch (key) {
                        case "chicken_spawn_area" ->
                                StudioRegion.of(
                                        c.getChickenSpawnAreaPos1(), c.getChickenSpawnAreaPos2());
                        case "player_spawn_area" ->
                                StudioRegion.of(
                                        c.getPlayerSpawnAreaPos1(), c.getPlayerSpawnAreaPos2());
                        default -> null;
                    };
            case SulfurSoccerConfig c ->
                    switch (key) {
                        case "right-half" ->
                                StudioRegion.of(c.getRightAreaPos1(), c.getRightAreaPos2());
                        case "left-half" ->
                                StudioRegion.of(c.getLeftAreaPos1(), c.getLeftAreaPos2());
                        case "right-goal" ->
                                StudioRegion.of(c.getRightGoalPos1(), c.getRightGoalPos2());
                        case "left-goal" ->
                                StudioRegion.of(c.getLeftGoalPos1(), c.getLeftGoalPos2());
                        default -> null;
                    };
            case DodgeboltConfig c ->
                    switch (key) {
                        case "spectator_area" ->
                                StudioRegion.of(c.getSpectatorAreaPos1(), c.getSpectatorAreaPos2());
                        case "platform" ->
                                StudioRegion.of(c.getPlatformPos1(), c.getPlatformPos2());
                        case "left_area" ->
                                StudioRegion.of(c.getLeftAreaPos1(), c.getLeftAreaPos2());
                        case "right_area" ->
                                StudioRegion.of(c.getRightAreaPos1(), c.getRightAreaPos2());
                        case "left_shoot" ->
                                StudioRegion.of(c.getLeftShootPos1(), c.getLeftShootPos2());
                        case "right_shoot" ->
                                StudioRegion.of(c.getRightShootPos1(), c.getRightShootPos2());
                        default -> null;
                    };
            default -> null;
        };
    }

    public static void inspect(PrepareSession session, Player player, String key) {
        if (!session.correctWorld(player)) return;
        var bounds = region(session, key);
        if (bounds != null) {
            var edits = session.getPlugin().getWorldEditManager();
            if (edits != null) {
                edits.setPlayerSelection(player, bounds.min(), bounds.max());
                CoreMessages.sendAdminInfo(
                        player, MessageConfig.codeText("studio.template.inspect-region"));
                return;
            }
            var center = bounds.min().getMidpoint(bounds.max()).toLocation(player.getWorld());
            if (player.teleport(center)) StudioVisualizer.highlight(player, bounds);
            return;
        }
        var location = point(session.getTarget().config(), key);
        if (location == null) {
            CoreMessages.sendAdminInfo(
                    player, MessageConfig.codeText("studio.template.inspect-empty"));
            return;
        }
        var target = location.clone();
        target.setWorld(player.getWorld());
        if (player.teleport(target))
            CoreMessages.sendAdminInfo(
                    player, MessageConfig.codeText("studio.template.inspect-point"));
    }
}
