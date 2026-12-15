package ink.ziip.championshipscore.games.bingo.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.venue.BingoVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.protocol.BingoVariantRules;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/** Runs local Bingo in persistent dimensions. Placement must finish before the final countdown. */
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
        return java.util.Set.of(
                getWorldName(),
                ink.ziip.championshipscore.core.world.WorldManager.BINGO_NETHER,
                ink.ziip.championshipscore.core.world.WorldManager.BINGO_END);
    }

    @Override
    public String getWorldName() {
        return "bingo";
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

    private static SingleArenaVenue dimension(String name) {
        var world = Bukkit.getWorld(name);
        return new SingleArenaVenue(
                java.util.List.of(),
                world == null ? null : world.getSpawnLocation(),
                at -> at.getWorld() != null && name.equals(at.getWorld().getName()));
    }

    private static BingoVenue layout(BingoConfig config) {
        return new BingoVenue(
                dimension(WorldManager.BINGO_OVERWORLD),
                dimension(WorldManager.BINGO_NETHER),
                dimension(WorldManager.BINGO_END));
    }
}
