package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.JointPlaza;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderHall;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse.Room;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
import ink.ziip.championshipscore.games.iamnotarobot.model.JointRigState.Phase;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderAssignment;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.*;
import org.bukkit.Location;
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
                    lane.props().recover(p, RobotProps.Kind.WAREHOUSE_PICK);
                    leaveStations(lane, p);
                }
                continue;
            }
            Vector position = p.getLocation().toVector().subtract(lane.origin());
            Room room = run.room();
            int z = position.getBlockZ();
            if (room != Room.JOINT || z < JointPlaza.MIN_Z) lane.joint().tools.remove(p);
            if (room != Room.WAREHOUSE || z < WarehouseRoom.MIN_Z || z > WarehouseRoom.END_Z)
                lane.props().recover(p, RobotProps.Kind.WAREHOUSE_PICK);
            if (!room.allows(slot, position, true)) {
                area.restoreLane(p);
                continue;
            }
            switch (room) {
                case WAREHOUSE -> {
                    if (run.onEntryTrack(slot) || tick % 20 < 2) {
                        run.enterPuzzleRooms(slot);
                        equipMiner(lane, p, slot);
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
                    if (position.getBlockZ() >= VerificationCourse.FINISH) atFinish++;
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
            for (Player player : presentMembers(lane)) {
                player.playSound(
                        player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9F, 1.1F);
                Location loc = player.getLocation();
                if (loc.getWorld() != null) {
                    loc.getWorld()
                            .spawnParticle(
                                    Particle.FIREWORK,
                                    loc.clone().add(0, 1, 0),
                                    28,
                                    0.5,
                                    0.6,
                                    0.5,
                                    0.12);
                }
                player.showTitle(
                        Title.title(
                                LegacyText.component(
                                        MessageConfig.codeText("games.IAmNotARobot.finish-title")),
                                LegacyText.component(
                                        MessageConfig.codeText(
                                                "games.IAmNotARobot.finish-sub", elapsed))));
            }
        }
    }

    private List<Player> presentMembers(RobotSession.Lane lane) {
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
            if (room.entered(slot, position, p.getBoundingBox().getMinZ() - lane.origin().getZ())) {
                lane.run().enterPuzzleRooms(slot);
                continue;
            }
            missing.add(p);
            if (!room.allows(slot, position, false)) area.restoreLane(p);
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
                    p.sendActionBar(LegacyText.component(message));
                }
            }
            return;
        }
        Room previous = room.previous();
        for (Player p : present) {
            if (VerificationCourse.gateOccupied(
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
                for (Player p : present) {
                    int slot = lane.slotOf(p.getUniqueId());
                    equipMiner(lane, p, slot);
                    announceWarehouseRole(p, slot);
                }
                sendUnoccupiedConsoleClues(lane, present);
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
                                                    == station.hall
                                            && station.column(p) >= 0);
            }
            case JOINT -> lane.joint().open();
        }
    }

    private void announceWarehouseRole(Player p, int slot) {
        String key =
                slot == 0
                        ? "games.IAmNotARobot.warehouse-material"
                        : slot == 3
                                ? "games.IAmNotARobot.warehouse-count"
                                : "games.IAmNotARobot.warehouse-miner";
        p.sendActionBar(LegacyText.component(MessageConfig.codeText(key)));
    }

    void sendUnoccupiedConsoleClues(RobotSession.Lane lane, Collection<Player> recipients) {
        for (int consoleSlot : new int[] {0, 3}) {
            if (lane.hasSlot(consoleSlot)) continue;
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
                var partner = SliderAssignment.partner(assigned);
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
            p.showTitle(
                    Title.title(
                            LegacyText.component(RobotSession.text("slider")),
                            LegacyText.component(
                                    RobotSession.text(
                                            "slider-assigned",
                                            station.color(),
                                            hall.name(),
                                            RobotSession.text(
                                                    "slider-place-" + RobotSession.key(hall))))));
            var partner = SliderAssignment.partner(hall);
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
        if (!done && tick % 20 < 2 && assigned.holdingColumn(x, y, z) < 0)
            p.sendActionBar(
                    LegacyText.component(
                            RobotSession.text(
                                    "slider-guide",
                                    assigned.name(),
                                    RobotSession.text("slider-place-" + RobotSession.key(assigned)),
                                    RobotSession.text(
                                            "slider-line-" + RobotSession.key(assigned)))));
        var hall = SliderHall.station(x, y, z);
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
            Vector position = player.getLocation().toVector().subtract(lane.entryOrigin());
            int x = position.getBlockX(), y = position.getBlockY(), z = position.getBlockZ();
            EntryTrack track = EntryTrack.forSlot(slot);
            if (!track.contains(x, y, z)) {
                area.resetToCheckpoint(player, lane, slot);
            } else if (!lane.run().arrived(slot)) {
                int reached = track.checkpointAt(x, y, z);
                if (reached > 0 && lane.run().reachCheckpoint(slot, reached)) {
                    player.playSound(
                            player.getLocation(),
                            Sound.BLOCK_NOTE_BLOCK_CHIME,
                            SoundCategory.PLAYERS,
                            0.8f,
                            1.0f + 0.15f * reached);
                    RobotSession.tell(player, "checkpoint");
                }
                if (track.atFinish(x, y, z) && lane.run().arrive(slot, tick)) {
                    player.playSound(
                            player.getLocation(),
                            Sound.ENTITY_PLAYER_LEVELUP,
                            SoundCategory.PLAYERS,
                            0.6f,
                            1.25f);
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
