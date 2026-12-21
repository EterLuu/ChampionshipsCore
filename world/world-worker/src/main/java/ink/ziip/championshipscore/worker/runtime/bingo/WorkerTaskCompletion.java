package ink.ziip.championshipscore.worker.runtime.bingo;

import net.kyori.adventure.text.Component;

import java.util.UUID;

/** Accepted completion facts, including the original player's identity for cooperative credits. */
public record WorkerTaskCompletion(int teamId, UUID playerId, Component playerName, long seconds) {}
