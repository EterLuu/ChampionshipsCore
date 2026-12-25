package ink.ziip.championshipscore.games.battlebox.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.battlebox.geometry.BattleBoxGeometry;
import ink.ziip.championshipscore.games.battlebox.geometry.BattleBoxLayout;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import lombok.Getter;
import lombok.Setter;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * One team-vs-team Battle Box match running in a single stamped arena copy. All geometry is the
 * configured copy-0 template shifted onto this copy's slot via {@link BattleBoxLayout#delta(int)},
 * so a match's spawns, wool floor and bounds always line up with the arena physically pasted for
 * its {@code copyIndex}. Block operations (counting/resetting the centre wool) live here since they
 * are geometry-bound; scoring stays in {@link BattleBoxSession} which owns the point tallies.
 */
@Getter
public class BattleBoxMatch {
    private final int copyIndex;
    private final ChampionshipTeam right;
    private final ChampionshipTeam left;
    private final BattleBoxGeometry geometry;

    /**
     * True once a team has reached 9 wool (or the match is otherwise settled); its players are
     * frozen.
     */
    @Setter private boolean finished;

    public BattleBoxMatch(
            int copyIndex, ChampionshipTeam right, ChampionshipTeam left, BattleBoxConfig config) {
        this(
                copyIndex,
                right,
                left,
                new ReplicatedSpatialLayout<>(
                                BattleBoxGeometry.from(config),
                                config.getCopyGrid(),
                                config.getCopyCount())
                        .geometry(copyIndex));
    }

    public BattleBoxMatch(
            int copyIndex,
            ChampionshipTeam right,
            ChampionshipTeam left,
            BattleBoxGeometry geometry) {
        this.copyIndex = copyIndex;
        this.right = right;
        this.left = left;
        this.geometry = geometry;
    }

    public Location getRightSpawn() {
        return geometry.getRightSpawn();
    }

    public Location getLeftSpawn() {
        return geometry.getLeftSpawn();
    }

    public Location getRightPrepareSpot() {
        return geometry.getRightPrepareSpot();
    }

    public Location getLeftPrepareSpot() {
        return geometry.getLeftPrepareSpot();
    }

    public Location getSpectatorSpawn() {
        return geometry.getSpectatorSpawn();
    }

    public List<Location> getPotionLocations() {
        return geometry.getPotionSpawns();
    }

    /** True when {@code player} belongs to either team in this match. */
    public boolean contains(Player player) {
        UUID uuid = player.getUniqueId();
        return right.getMembers().contains(uuid) || left.getMembers().contains(uuid);
    }

    /**
     * The opposing team of {@code team} in this match, or {@code null} if {@code team} is not in
     * it.
     */
    @Nullable
    public ChampionshipTeam rivalOf(ChampionshipTeam team) {
        if (team == null) return null;
        if (team.equals(right)) return left;
        if (team.equals(left)) return right;
        return null;
    }

    public boolean isInWool(Vector point) {
        return geometry.isInWool(point);
    }

    public boolean isInArea(Vector point) {
        return geometry.contains(point);
    }

    private World world() {
        return geometry.getRightSpawn() == null ? null : geometry.getRightSpawn().getWorld();
    }

    public record WoolCount(int right, int left) {
        Component bar(String rightColor, String leftColor) {
            int r = Math.clamp(right, 0, 9), l = Math.clamp(left, 0, 9 - r);
            return Component.empty()
                    .append(Component.text("■".repeat(r), TeamColors.parse(rightColor)))
                    .append(LegacyText.component("<subtle>" + "□".repeat(9 - r - l)))
                    .append(Component.text("■".repeat(l), TeamColors.parse(leftColor)));
        }

        public boolean complete() {
            return right == 9 || left == 9;
        }
    }

    /** Reads the whole floor so plugin edits and final settlement use the current world state. */
    public WoolCount countWool() {
        World world = world();
        if (world == null) return new WoolCount(0, 0);
        Material rightWool = woolOf(right);
        Material leftWool = woolOf(left);
        int rightCount = 0;
        int leftCount = 0;
        Vector woolMin = geometry.getWoolMin();
        Vector woolMax = geometry.getWoolMax();
        for (int x = woolMin.getBlockX(); x <= woolMax.getBlockX(); x++) {
            for (int y = woolMin.getBlockY(); y <= woolMax.getBlockY(); y++) {
                for (int z = woolMin.getBlockZ(); z <= woolMax.getBlockZ(); z++) {
                    Material material = world.getBlockAt(x, y, z).getType();
                    if (material == rightWool) rightCount++;
                    if (material == leftWool) leftCount++;
                }
            }
        }
        return new WoolCount(rightCount, leftCount);
    }

    /** Fills this match's wool floor with {@code material}. */
    public void resetWool(Material material) {
        World world = world();
        if (world == null) return;
        Vector woolMin = geometry.getWoolMin();
        Vector woolMax = geometry.getWoolMax();
        for (int x = woolMin.getBlockX(); x <= woolMax.getBlockX(); x++) {
            for (int y = woolMin.getBlockY(); y <= woolMax.getBlockY(); y++) {
                for (int z = woolMin.getBlockZ(); z <= woolMax.getBlockZ(); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    block.setType(material, false);
                }
            }
        }
    }

    /** Resets the centre to a neutral colour distinct from both teams' wool colours. */
    public void resetCenterWool() {
        Material material = Material.WHITE_WOOL;
        if (woolOf(right) != material && woolOf(left) != material) {
            resetWool(material);
            return;
        }
        for (String color : TeamColors.names()) {
            if (!color.equalsIgnoreCase(right.getColorName())
                    && !color.equalsIgnoreCase(left.getColorName())) {
                Material candidate =
                        Material.getMaterial(color.toUpperCase(java.util.Locale.ROOT) + "_WOOL");
                if (candidate != null) {
                    material = candidate;
                    break;
                }
            }
        }
        resetWool(material);
    }

    private static Material woolOf(ChampionshipTeam team) {
        return team.coloredMaterial("WOOL");
    }

    private WoolCount winningFloor;

    boolean latch(WoolCount count) {
        if (finished || winningFloor != null || !count.complete()) return false;
        winningFloor = count;
        finished = true;
        return true;
    }

    WoolCount settlementFloor() {
        return winningFloor != null ? winningFloor : countWool();
    }
}
