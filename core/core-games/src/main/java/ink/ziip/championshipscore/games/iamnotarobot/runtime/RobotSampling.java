package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse.Room;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
import ink.ziip.championshipscore.games.iamnotarobot.model.JointRigState.Phase;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.List;

final class RobotSampling {
    private final RobotSession area;

    RobotSampling(RobotSession area) {
        this.area = area;
    }

    /** Every present member met the quota and no holder is still finishing a round. */
    private boolean sliderCleared(RobotSession.Lane lane) {
        if (lane.sliders().stream().allMatch(st -> st.state.complete())) return true;
        var needed = area.requiredMembers(lane);
        return !needed.isEmpty()
                && needed.stream()
                        .map(lane.assignment()::track)
                        .allMatch(
                                hall ->
                                        hall != null
                                                && lane.sliders()
                                                        .get(hall.ordinal())
                                                        .state
                                                        .complete())
                && lane.sliders().stream().allMatch(st -> st.state.holder() == null);
    }

    void sample(RobotSession.Lane lane, int tick) {
        var run = lane.run();
        if (!area.liveLane(lane) || run.finished()) return;
        if (run.room() == Room.ENTRY) {
            sampleEntry(lane, tick);
            return;
        }
        if (!run.begun()) {
            sampleEntrance(lane, tick);
            if (!run.begun() || !area.liveLane(lane)) return;
        }
        if (run.room() == Room.PARK && (tick % 20 < 2 || lane.park().hintDue(tick)))
            lane.park().tick(tick, presentMembers(lane));
        if (run.room() == Room.WAREHOUSE) reconcileWarehouse(lane, presentMembers(lane));
        if (run.room() == Room.JOINT && liveJoint(lane)) {
            boolean present = lane.members().stream().anyMatch(area::activeInWorld);
            if (!present
                    && lane.joint().state.phase() != Phase.DORMANT
                    && !lane.joint().suspended()) {
                lane.joint().suspend();
                removeJointTools(lane);
            } else if (present) {
                if (lane.joint().suspended()) lane.joint().open();
                lane.joint().tick(tick);
            }
        }
        if (liveSlider(lane)) {
            for (var station : lane.sliders()) {
                station.maintain(tick);
                UUID id = station.state.holder();
                Player holder = id == null ? null : Bukkit.getPlayer(id);
                if (id != null
                        && (holder == null
                                || !area.admitted(holder)
                                || !area.inWorld(holder)
                                || station.column(holder) < 0)) {
                    station.leave(id, holder);
                    holder = null;
                }
                station.tick(tick, holder, id != null && run.sliderDone(id));
            }
            if (sliderCleared(lane) && run.completeSlider(tick)) {
                area.opened(lane, Room.SLIDER);
                return;
            }
        }
        int atFinish = 0;
        for (int i = 0; i < lane.members().size(); i++) {
            int slot = lane.slots()[i];
            UUID id = lane.members().get(i);
            var p = Bukkit.getPlayer(id);
            if (p == null || !area.admitted(p) || !area.inWorld(p)) {
                if (p != null) {
                    lane.joint().tools.remove(p);
                    lane.park().remove(p);
                    lane.props().recover(p, RobotProps.Kind.WAREHOUSE_PICK);
                    leaveStations(lane, p);
                }
                continue;
            }
            Vector position = p.getLocation().toVector().subtract(lane.origin());
            Room room = run.room();
            int z = position.getBlockZ();
            if (room != Room.JOINT || z < area.course.joint().entrance().minBlockZ())
                lane.joint().tools.remove(p);
            if (room != Room.WAREHOUSE
                    || z < area.course.warehouse().area().minBlockZ()
                    || z > area.course.warehouse().area().maxBlockZ())
                lane.props().recover(p, RobotProps.Kind.WAREHOUSE_PICK);
            int role = room == Room.WAREHOUSE ? lane.warehouseSlot(id) : slot;
            if (!area.course.allows(room, role, position, true)) {
                area.restoreLane(p);
                continue;
            }
            switch (room) {
                case WAREHOUSE -> {
                    if (run.onEntryTrack(slot) || tick % 20 < 2) {
                        run.enterPuzzleRooms(slot);
                        equipMiner(lane, p, role);
                    }
                }
                case SLIDER -> sampleSlider(lane, p, position, tick);
                case JOINT -> {
                    if (area.jointPlayer(lane, p)) {
                        lane.joint().tools.give(p);
                        area.ejectJointPlayer(lane, p);
                    }
                }
                case SPRINT -> {
                    if (position.getBlockZ() >= area.course.sprint().finishZ()) atFinish++;
                }
            }
        }
        int needed = area.required(lane);
        if (run.room() == Room.WAREHOUSE
                && lane.warehouse().sample()
                && run.completeWarehouse(tick)) {
            lane.warehouse().finish(lane.members());
            area.opened(lane, Room.WAREHOUSE);
        } else if (run.crossFinish(needed > 0 && atFinish == needed, tick)) {
            String elapsed = RobotSession.seconds(tick);
            area.slot()
                    .audience()
                    .message(RobotSession.text("finish", lane.team().getColoredName(), elapsed));
            area.roomCleared(lane, Room.SPRINT);
        }
    }

    List<Player> presentMembers(RobotSession.Lane lane) {
        return lane.members().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(area::admitted)
                .filter(area::inWorld)
                .toList();
    }

    private void sampleEntrance(RobotSession.Lane lane, int tick) {
        Room room = lane.run().room();
        if (room == Room.SLIDER) for (var station : lane.sliders()) station.maintain(tick);
        var present = presentMembers(lane);
        if (present.isEmpty()) return;
        var missing = new ArrayList<Player>();
        for (Player p : present) {
            int slot = lane.slotOf(p.getUniqueId());
            if (slot < 0) continue;
            Vector position = p.getLocation().toVector().subtract(lane.origin());
            if (area.course.entered(
                    room, slot, position, p.getBoundingBox().getMinZ() - lane.origin().getZ())) {
                lane.run().enterPuzzleRooms(slot);
                continue;
            }
            missing.add(p);
            if (!area.course.allows(room, slot, position, false)) area.restoreLane(p);
        }
        if (!missing.isEmpty()) {
            if (tick % 20 < 2) {
                String names =
                        String.join(
                                RobotSession.text("wait-separator"),
                                missing.stream().map(Player::getName).toList());
                for (Player p : present) {
                    String message =
                            missing.contains(p)
                                    ? RobotSession.text("approach-" + RobotSession.key(room))
                                    : RobotSession.text("wait-members", names);
                    CoreMessages.sendActionBar(p, LegacyText.component(message));
                }
            }
            return;
        }
        Room previous = room.previous();
        for (Player p : present) {
            if (area.course.gateOccupied(
                    previous,
                    p.getBoundingBox()
                            .shift(
                                    -lane.origin().getX(),
                                    -lane.origin().getY(),
                                    -lane.origin().getZ()))) return;
        }
        if (previous == Room.SLIDER) for (var station : lane.sliders()) station.finishRetirement();
        area.gate(lane, previous, false);
        if (!lane.run().begin()) return;
        switch (room) {
            case WAREHOUSE -> {
                lane.warehouse().open();
                reconcileWarehouse(lane, present);
            }
            case SLIDER -> {
                assignSliders(lane, present);
                for (var station : lane.sliders())
                    station.open(
                            () -> liveSlider(lane),
                            p ->
                                    area.admitted(p)
                                            && area.inWorld(p)
                                            && lane.assignment().track(p.getUniqueId())
                                                    == station.geometry.id()
                                            && station.column(p) >= 0);
            }
            case JOINT -> lane.joint().open();
            case PARK -> lane.park().open(present, tick);
        }
    }

    private void announceWarehouseRole(Player p, int slot) {
        String key =
                slot == 0
                        ? "games.IAmNotARobot.warehouse-material"
                        : slot == 3
                                ? "games.IAmNotARobot.warehouse-count"
                                : "games.IAmNotARobot.warehouse-miner";
        CoreMessages.sendActionBar(p, LegacyText.component(MessageConfig.codeText(key)));
    }

    void reconcileWarehouse(RobotSession.Lane lane, List<Player> present) {
        var roles = lane.warehouse().roles;
        var ids = present.stream().map(Player::getUniqueId).toList();
        if (!roles.update(ids, lane::slotOf)) return;
        for (Player p : present) {
            int slot = lane.warehouseSlot(p.getUniqueId());
            if (!WarehouseRoom.miner(slot)) lane.props().recover(p, RobotProps.Kind.WAREHOUSE_PICK);
            // Readers and miners occupy separate, walled-off rooms.
            if (!lane.warehouse().inRole(p, slot)) area.restoreLane(p);
            else equipMiner(lane, p, slot);
            announceWarehouseRole(p, slot);
        }
        sendUnoccupiedConsoleClues(lane, present);
    }

    void sendUnoccupiedConsoleClues(RobotSession.Lane lane, Collection<Player> recipients) {
        for (int consoleSlot : new int[] {0, 3}) {
            if (lane.members().stream()
                    .anyMatch(
                            id -> lane.warehouseSlot(id) == consoleSlot && area.activeInWorld(id)))
                continue;
            Component clue = lane.warehouse().consoleClue(consoleSlot);
            for (Player p : recipients) {
                if (p != null && area.admitted(p)) p.sendMessage(clue);
            }
        }
    }

    void equipMiner(RobotSession.Lane lane, Player p, int slot) {
        if (WarehouseRoom.miner(slot) && area.warehousePlayer(lane, p)) lane.warehouse().equip(p);
    }

    private void assignSliders(RobotSession.Lane lane, List<Player> present) {
        // Claim in roster order before announcing, so both halves of a pair see each other.
        for (Player p : present) {
            if (lane.assignment().track(p.getUniqueId()) == null) {
                var assigned = lane.assignment().claim(p.getUniqueId());
                lane.sliders().get(assigned.ordinal()).assign(p.getName());
                var partner = assigned.partner();
                UUID partnerId = lane.assignment().owner(partner);
                if (partnerId != null && area.announcedRooms.get(partnerId) == Room.SLIDER) {
                    Player teammate = Bukkit.getPlayer(partnerId);
                    if (teammate != null && area.admitted(teammate) && area.inWorld(teammate))
                        RobotSession.tell(
                                teammate,
                                "slider-partner",
                                partner.name(),
                                p.getName(),
                                assigned.name());
                }
            }
        }
        for (Player p : present) {
            if (area.announcedRooms.put(p.getUniqueId(), Room.SLIDER) == Room.SLIDER) continue;
            var hall = lane.assignment().track(p.getUniqueId());
            var station = lane.sliders().get(hall.ordinal());
            CoreMessages.sendActionBar(
                    p,
                    RobotSession.text(
                            "slider-assigned",
                            station.color(),
                            hall.name(),
                            RobotSession.text("slider-place-" + RobotSession.key(hall))));
            var partner = hall.partner();
            String name = lane.sliders().get(partner.ordinal()).ownerName();
            if (name == null)
                RobotSession.tell(p, "slider-no-partner", hall.name(), partner.name());
            else RobotSession.tell(p, "slider-partner", hall.name(), name, partner.name());
        }
    }

    private void sampleSlider(RobotSession.Lane lane, Player p, Vector position, int tick) {
        if (!liveSlider(lane)) return;
        var id = p.getUniqueId();
        if (area.announcedRooms.get(id) != Room.SLIDER) assignSliders(lane, presentMembers(lane));
        var assigned = lane.assignment().track(id);
        if (assigned == null) return;
        int x = position.getBlockX(), y = position.getBlockY(), z = position.getBlockZ();
        boolean done = lane.run().sliderDone(id);
        if (!done
                && tick % 20 < 2
                && area.course.slider().station(assigned).holdingColumn(x, y, z) < 0)
            CoreMessages.sendActionBar(
                    p,
                    LegacyText.component(
                            RobotSession.text(
                                    "slider-guide",
                                    assigned.name(),
                                    RobotSession.text("slider-place-" + RobotSession.key(assigned)),
                                    RobotSession.text(
                                            "slider-line-" + RobotSession.key(assigned)))));
        var hall = area.course.slider().station(x, y, z);
        if (hall != null)
            lane.sliders()
                    .get(hall.ordinal())
                    .sample(p, tick, area.required(lane) == 1, done, assigned);
    }

    private void sampleEntry(RobotSession.Lane lane, int tick) {
        for (int i = 0; i < lane.members().size(); i++) {
            int slot = lane.slots()[i];
            Player player = Bukkit.getPlayer(lane.members().get(i));
            if (player == null || !area.admitted(player) || !area.inWorld(player)) continue;
            Vector position = player.getLocation().toVector().subtract(lane.origin());
            EntryTrack track = area.course.tracks().get(slot);
            if (!track.area().contains(position)) {
                area.resetToCheckpoint(player, lane, slot);
            } else if (!lane.run().arrived(slot)) {
                int reached = track.checkpointAt(position);
                if (reached > 0 && lane.run().reachCheckpoint(slot, reached)) {
                    player.playSound(
                            player.getLocation(),
                            Sound.BLOCK_NOTE_BLOCK_CHIME,
                            SoundCategory.PLAYERS,
                            0.3f,
                            1.2f);
                    CoreMessages.sendActionBar(
                            player, LegacyText.component(RobotSession.text("checkpoint")));
                }
                if (track.finish().contains(position) && lane.run().arrive(slot, tick)) {
                    if (lane.run().room() != Room.WAREHOUSE)
                        player.playSound(
                                player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .2f, 1.25f);
                    area.teamMessage(
                            lane,
                            RobotSession.text(
                                    "arrival",
                                    player.getName(),
                                    lane.run().arrivalCount(),
                                    lane.members().size()));
                    if (lane.run().room() == Room.WAREHOUSE) {
                        area.opened(lane, Room.ENTRY);
                        return;
                    }
                }
            }
        }
    }

    boolean liveJoint(RobotSession.Lane lane) {
        return area.liveLane(lane) && lane.run().room() == Room.JOINT && lane.run().begun();
    }

    void removeJointTools(RobotSession.Lane lane) {
        for (UUID id : lane.members()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) lane.joint().tools.remove(p);
        }
    }

    boolean liveSlider(RobotSession.Lane lane) {
        return area.liveLane(lane) && lane.run().room() == Room.SLIDER && lane.run().begun();
    }

    void leaveStations(RobotSession.Lane lane, Player p) {
        for (var station : lane.sliders()) station.leave(p.getUniqueId(), p);
    }
}
