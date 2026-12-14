package ink.ziip.championshipscore.platform.bukkit.player;

/** An interaction with a bound hotbar slot, delivered only on the player's entity thread. */
public record SpectatorControlAction(int slot, boolean rightClick, boolean inventoryClick) {}
