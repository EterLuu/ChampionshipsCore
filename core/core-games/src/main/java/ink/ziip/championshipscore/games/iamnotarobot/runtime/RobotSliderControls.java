package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.games.iamnotarobot.model.SliderAssignment;

import org.bukkit.*;
import org.bukkit.entity.Player;

import java.util.*;

final class RobotSliderControls {
    private final RobotSession area;

    RobotSliderControls(RobotSession area) {
        this.area = area;
    }

    void releaseHandle(Player p) {
        var lane = area.lane(p.getUniqueId());
        if (!area.sampling.liveSlider(lane) || !area.admitted(p) || !area.inWorld(p)) return;
        for (var station : lane.sliders()) {
            if (!p.getUniqueId().equals(station.state.holder())) continue;
            if (station.column(p) < 0) {
                station.leave(p.getUniqueId(), p);
                return;
            }
            int tick = area.elapsed();
            if (!station.submit(p, tick)) return;
            var opposite = SliderAssignment.partner(station.hall);
            var partner =
                    lane.assignment().owner(opposite) == null
                            ? null
                            : lane.sliders().get(opposite.ordinal());
            if (partner != null) confirmSlider(lane, partner, station, tick);
            confirmSlider(lane, station, partner, tick);
            return;
        }
    }

    private void confirmSlider(
            RobotSession.Lane lane, SliderStation station, SliderStation partner, int tick) {
        if (!station.confirm(partner, tick)) return;
        int duration = station.state.solveDuration();
        int total = area.sliderTimes.size();
        String rank =
                total == 0
                        ? RobotSession.text("slider-first")
                        : RobotSession.text(
                                "slider-percent",
                                100L
                                        * area.sliderTimes.stream()
                                                .filter(t -> t > duration)
                                                .count()
                                        / total);
        area.sliderTimes.add(duration);
        var owner = lane.assignment().owner(station.hall);
        int personal = lane.run().passSlider(owner);
        if (lane.run().sliderDone(owner)) station.updateNameplate(true);
        area.teamMessage(
                lane,
                RobotSession.text(
                        "slider-result",
                        station.ownerName(),
                        station.hall.name(),
                        station.state.round(),
                        String.format(Locale.ROOT, "%.1f", duration / 20.0),
                        rank,
                        personal));
    }
}
