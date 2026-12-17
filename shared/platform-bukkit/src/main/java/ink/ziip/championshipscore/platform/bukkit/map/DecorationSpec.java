package ink.ziip.championshipscore.platform.bukkit.map;

import net.kyori.adventure.text.Component;

import org.jetbrains.annotations.Nullable;

/** Vanilla registry path, resolved only on the wire so painting works without PacketEvents. */
public record DecorationSpec(
        String type, byte x, byte z, byte direction, @Nullable Component name) {}
