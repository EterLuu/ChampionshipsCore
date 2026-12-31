package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/** Reserves a visitor's presence and shares sidebar data without granting a PrepareSession. */
final class StudioVisit implements EditorSession<SetupTarget> {
    final Player player;
    final World world;
    final PrepareSession owner;
    private UUID prompt;
    private boolean building;

    StudioVisit(Player player, PrepareSession owner) {
        this.player = player;
        this.world = player.getWorld();
        this.owner = owner;
    }

    UUID prompt() {
        prompt = UUID.randomUUID();
        return prompt;
    }

    boolean choose(UUID token, boolean join) {
        if (!token.equals(prompt)) return false;
        prompt = null;
        building = join;
        return true;
    }

    boolean building() {
        return building;
    }

    @Override
    public SetupTarget getTarget() {
        return owner.getTarget();
    }

    @Override
    public GameTypeEnum getGameType() {
        return owner.getGameType();
    }

    @Override
    public String getAreaName() {
        return owner.getAreaName();
    }

    @Override
    public int configDone() {
        return owner.configDone();
    }

    @Override
    public int configTotal() {
        return owner.configTotal();
    }

    @Override
    public List<String> validationErrors() {
        return owner.validationErrors();
    }

    @Override
    public boolean correctWorld(Player viewer) {
        return viewer == player && viewer.getWorld() == world && owner.correctWorld(viewer);
    }
}
