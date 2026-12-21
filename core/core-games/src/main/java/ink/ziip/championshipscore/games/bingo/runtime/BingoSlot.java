package ink.ziip.championshipscore.games.bingo.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.venue.BingoVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * Runs one local preset in the managed dimensions. Placement must finish before the final
 * countdown.
 */
public class BingoSlot extends ArenaSlot<BingoConfig> {
    public BingoSlot(RuntimePlugin plugin, BingoConfig config) {
        super(plugin, GameTypeEnum.Bingo, config, 0, BingoSlot::layout, BingoSession::new);
    }

    public void prepareVariantForNextStart(@NotNull BingoVariantRules variant) {
        if (getGameStageEnum() != GameStageEnum.WAITING)
            throw new IllegalStateException("Bingo variant can only be prepared while waiting");
        preparedVariant = variant;
    }

    public void clearPreparedVariant() {
        preparedVariant = BingoVariantRules.FIXED_POINTS;
    }

    @Override
    protected int getIntroductionDurationSeconds() {
        return BingoConfig.INTRODUCTION_SECONDS;
    }

    @Override
    protected Location resolveIntroductionSpawnPoint() {
        Location location = super.resolveIntroductionSpawnPoint();
        return location != null ? location : getSpectatorSpawnLocation();
    }

    @Override
    public java.util.Set<String> eventWorlds() {
        var worlds = getGameConfig().triad();
        return worlds == null ? java.util.Set.of() : worlds.ids().keySet();
    }

    @Override
    public String getWorldName() {
        var worlds = getGameConfig().triad();
        return worlds == null ? "" : worlds.overworld().getName();
    }

    /**
     * Bingo spectators survive a disconnect and are restored on reconnect; endGame releases them.
     */
    @Override
    public boolean keepSpectatorAcrossReconnect() {
        return true;
    }

    private BingoVariantRules preparedVariant = BingoVariantRules.FIXED_POINTS;

    BingoVariantRules takeVariant() {
        var rules = preparedVariant;
        clearPreparedVariant();
        return rules;
    }

    @Override
    public java.util.Set<Integer> spectatorToolSlots() {
        return java.util.Set.of(BingoSession.SPECTATOR_CARD_SLOT);
    }

    @Override
    public boolean handleSpectatorTool(Player player, SpectatorControlAction action) {
        return activeSession() instanceof BingoSession session
                && session.handleSpectatorTool(player, action);
    }

    private static SingleArenaVenue dimension(World world) {
        return new SingleArenaVenue(
                java.util.List.of(), world.getSpawnLocation(), at -> at.getWorld() == world);
    }

    private static BingoVenue layout(BingoConfig config) {
        var generation =
                java.util.Objects.requireNonNull(config.triad(), "Bingo generation not ready");
        return new BingoVenue(
                dimension(generation.overworld()),
                dimension(generation.nether()),
                dimension(generation.end()));
    }
}
