package ink.ziip.championshipscore.core.daily.party;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.DailyManager;

import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns volatile parties and invitations. Queue mutation is delegated back to {@link DailyManager}.
 */
public final class DailyPartyManager {
    private static final long INVITE_SECONDS = 60L;
    private final DailyManager daily;
    private final Map<UUID, DailyParty> partyByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Invite> inviteByTarget = new ConcurrentHashMap<>();

    public DailyPartyManager(DailyManager daily) {
        this.daily = daily;
    }

    public synchronized @NotNull DailyParty getOrCreate(@NotNull UUID creator) {
        DailyParty existing = partyByPlayer.get(creator);
        if (existing != null) return existing;
        DailyParty party = new DailyParty(creator);
        partyByPlayer.put(creator, party);
        return party;
    }

    public @Nullable DailyParty getParty(@NotNull UUID player) {
        return partyByPlayer.get(player);
    }

    public synchronized @Nullable PendingInvite pendingInvite(@NotNull UUID target) {
        Invite invite = inviteByTarget.get(target);
        if (invite == null) return null;
        if (invite.expires().isBefore(Instant.now())) {
            inviteByTarget.remove(target, invite);
            return null;
        }
        return new PendingInvite(invite.party().leader(), invite.expires());
    }

    public synchronized boolean invite(@NotNull UUID sender, @NotNull UUID target) {
        if (!daily.isDailyLobby()
                || !daily.canJoinParty(sender)
                || !daily.canJoinParty(target)
                || partyByPlayer.containsKey(target)
                || sender.equals(target)) return false;
        DailyParty party = getOrCreate(sender);
        if (!party.isLeader(sender)) return false;
        inviteByTarget.put(target, new Invite(party, Instant.now().plusSeconds(INVITE_SECONDS)));
        return true;
    }

    public synchronized @Nullable DailyParty accept(@NotNull UUID target) {
        Invite invite = inviteByTarget.remove(target);
        if (invite == null
                || invite.expires().isBefore(Instant.now())
                || partyByPlayer.containsKey(target)
                || !daily.canJoinParty(target)) return null;
        DailyParty party = invite.party();
        if (daily.isPartyInSession(party)) return null;
        daily.pauseParty(party, MessageConfig.codeText("daily.party.membership-changed"));
        if (!party.add(target)) return null;
        partyByPlayer.put(target, party);
        return party;
    }

    public synchronized boolean leave(@NotNull UUID player) {
        DailyParty party = partyByPlayer.get(player);
        if (party == null || daily.isPartyInSession(party)) return false;
        daily.pauseParty(party, MessageConfig.codeText("daily.party.membership-changed"));
        partyByPlayer.remove(player, party);
        party.remove(player);
        if (party.size() == 0) removeParty(party);
        return true;
    }

    public synchronized boolean disband(@NotNull UUID leader) {
        DailyParty party = partyByPlayer.get(leader);
        if (party == null || !party.isLeader(leader) || daily.isPartyInSession(party)) return false;
        daily.pauseParty(party, MessageConfig.codeText("daily.party.disband-reason"));
        removeParty(party);
        return true;
    }

    /** Called one tick after quit so Bukkit's online state is authoritative. */
    public synchronized void handleOffline(@NotNull UUID player) {
        DailyParty party = partyByPlayer.get(player);
        if (party == null) return;
        daily.pauseParty(party, MessageConfig.codeText("daily.party.offline-pause"));
        Set<UUID> members = party.members();
        UUID nextOnline =
                members.stream()
                        .filter(uuid -> Bukkit.getPlayer(uuid) != null)
                        .findFirst()
                        .orElse(null);
        if (nextOnline == null) {
            removeParty(party);
        } else if (party.isLeader(player)) {
            party.transferLeadership(nextOnline);
            org.bukkit.entity.Player newLeader = Bukkit.getPlayer(nextOnline);
            String leaderName =
                    newLeader != null
                            ? newLeader.getName()
                            : DailyPartyPresentation.playerName(nextOnline);
            String notice = MessageConfig.codeText("daily.party.leader-transferred", leaderName);
            for (UUID member : party.members()) {
                if (Bukkit.getPlayer(member) != null) daily.message(member, notice);
            }
        }
    }

    public synchronized void clear() {
        inviteByTarget.clear();
        partyByPlayer.clear();
    }

    private void removeParty(DailyParty party) {
        for (UUID member : party.members()) partyByPlayer.remove(member, party);
        inviteByTarget.entrySet().removeIf(entry -> entry.getValue().party() == party);
    }

    private record Invite(DailyParty party, Instant expires) {}

    public record PendingInvite(UUID leader, Instant expires) {}
}
