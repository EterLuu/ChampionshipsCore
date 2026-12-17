package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.State;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestFloorPlan.SiteOverlay;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.NearbyParticles;
import ink.ziip.championshipscore.shared.presentation.DurationText;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.*;

import java.util.*;

final class ConquestObjectives {
    private final ConquestSession area;

    ConquestObjectives(ConquestSession area) {
        this.area = area;
    }

    void initializeMap() {
        var sites = new SiteOverlay[13];
        for (int i = 0; i < 13; i++)
            sites[i] =
                    area.floorPlan.site(
                            i,
                            area.objectives.get(i),
                            area.round.open(i, area.tick),
                            null,
                            false,
                            "");
        area.floorPlan.update(sites);
    }

    void createMarkers() {
        initializeMap();
        for (int i = 0; i < area.objectives.size(); i++) {
            Location center =
                    area.objectives.get(i).clone().add(i == 12 ? 4 : 0, i == 12 ? 1.8 : 3.8, 0);
            org.bukkit.entity.TextDisplay label =
                    center.getWorld()
                            .spawn(
                                    center,
                                    org.bukkit.entity.TextDisplay.class,
                                    d -> {
                                        d.setPersistent(false);
                                        d.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
                                        d.setSeeThrough(false);
                                    });
            area.markers.put(i, label);
            if (area.round.open(i, area.tick))
                area.works.showBeacon(i, area.objectives.get(i), null);
        }
    }

    boolean onSite(Location pos, int site) {
        var center = area.objectives.get(site);
        return Math.abs(pos.getY() - center.getY()) <= 2
                && ConquestSession.horizontal(pos, center)
                        <= Math.pow(ConquestRound.radius(site), 2);
    }

    ConquestSession.Phase phase() {
        if (area.round.overtime()) return ConquestSession.Phase.OVERTIME;
        if (area.tick >= area.round.timing.fast()) return ConquestSession.Phase.FAST;
        if (area.tick >= area.round.timing.core()) return ConquestSession.Phase.CENTRAL;
        if (area.tick >= area.round.timing.seal()) return ConquestSession.Phase.INNER;
        return ConquestSession.Phase.OUTER;
    }

    private int phaseSeconds() {
        return (phase().endTick(area.round.timing) - area.tick + 19) / 20;
    }

    private int nextEventSeconds() {
        return Math.min(area.remainingSeconds(), phaseSeconds());
    }

    private String nextEventName() {
        return area.remainingSeconds() < phaseSeconds()
                ? MessageConfig.legacyText("games.FrostbiteConquest.next-end")
                : MessageConfig.legacyText(phase().next);
    }

    String nextEventLine() {
        return area.inProgress()
                ? nextEventName() + " " + DurationText.minutesSeconds(nextEventSeconds())
                : "—";
    }

    void updateActions(
            ConquestSession.Phase phase, boolean started, Map<Integer, String> previous) {
        String action = "";
        if (started && phase.chat != null) {
            area.slot().audience().message(MessageConfig.codeText(phase.chat));
            action = MessageConfig.codeText(phase.action);
            area.slot().audience().title(MessageConfig.codeText(phase.boss), action);
            Sound phaseSound =
                    phase == ConquestSession.Phase.FAST || phase == ConquestSession.Phase.OVERTIME
                            ? Sound.EVENT_RAID_HORN
                            : Sound.BLOCK_BEACON_ACTIVATE;
            float phasePitch = phase == ConquestSession.Phase.OVERTIME ? 1.2f : 1.0f;
            area.slot().audience().participantSound(phaseSound, 0.7f, phasePitch);
        } else {
            int seconds = nextEventSeconds();
            if (seconds >= 1 && seconds <= 10) {
                action =
                        MessageConfig.codeText(
                                "games.FrostbiteConquest.countdown", nextEventName(), seconds);
                area.slot()
                        .audience()
                        .participantSound(
                                seconds <= 3
                                        ? Sound.BLOCK_NOTE_BLOCK_PLING
                                        : Sound.BLOCK_NOTE_BLOCK_HAT,
                                0.35f,
                                seconds <= 3 ? 1.3f : 1.0f);
            }
        }
        for (UUID id : area.participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !area.eligible(player)) continue;
            var seat = area.round.seat(id);
            String personal = area.playerSiteActions.getOrDefault(id, "");
            String capture =
                    personal.isEmpty() ? area.captureActions.getOrDefault(seat.team, "") : personal;
            if (seat.cooling()
                    || !action.isEmpty()
                    || !capture.isEmpty()
                    || previous.containsKey(seat.team)) sendStatus(player, seat, action, capture);
        }
        if (!action.isEmpty()) area.slot().audience().spectatorActionBar(action);
    }

    void sendStatus(Player player, ConquestRound.Seat seat, String phase, String capture) {
        String status =
                seat.cooling()
                        ? MessageConfig.codeText(
                                seat.state() == State.FROZEN
                                        ? "games.FrostbiteConquest.frozen-countdown"
                                        : "games.FrostbiteConquest.border-countdown",
                                String.format(
                                        Locale.ROOT, "%.1f", seat.coldRemaining(area.tick) / 20.0))
                        : phase;
        if (!capture.isEmpty())
            status = status.isEmpty() ? capture : status + " <muted>• " + capture;
        CoreMessages.sendActionBar(player, LegacyText.component(status));
    }

    String siteName(int site) {
        if (site < 8) return MessageConfig.codeText("games.FrostbiteConquest.outer-site", site + 1);
        if (site < 12)
            return MessageConfig.codeText("games.FrostbiteConquest.inner-site", site - 7);
        return MessageConfig.codeText("games.FrostbiteConquest.core");
    }

    void scoreObjectives() {
        Map<Integer, StringJoiner> captured = new HashMap<>();
        Map<UUID, String> personalActions = new HashMap<>();
        var sites = new SiteOverlay[13];
        int[][] counts = new int[13][area.teams.size()];
        List<List<Player>> siteOccupants = new ArrayList<>(13);
        for (int i = 0; i < 13; i++) siteOccupants.add(new ArrayList<>());
        for (UUID id : area.participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !area.eligible(p) || !area.round.seat(id).canCapture(area.tick))
                continue;
            Location pos = p.getLocation();
            for (int site = 0; site < 13; site++) {
                if (area.round.open(site, area.tick) && onSite(pos, site)) {
                    counts[site][area.round.seat(id).team]++;
                    siteOccupants.get(site).add(p);
                }
            }
        }
        for (int site = 0; site < 13; site++) {
            if (!area.round.open(site, area.tick)) {
                if (area.pointLabels[site] != null && area.markers.containsKey(site))
                    area.markers.get(site).text(null);
                area.works.closeBeacon(site);
                sites[site] =
                        area.floorPlan.site(
                                site, area.objectives.get(site), false, null, false, "");
                area.pointLabels[site] = null;
                area.previousOwners[site] = -1;
                continue;
            }
            var control = area.round.capture(site, counts[site], area.tick);
            int ownerTeam = control.team();
            var owner = ownerTeam < 0 ? null : area.teams.get(ownerTeam);
            int prevOwner = area.previousOwners[site];
            area.previousOwners[site] = ownerTeam;

            area.works.showBeacon(site, area.objectives.get(site), owner);
            String name = siteName(site);
            String rateUnit =
                    "+"
                            + control.rate()
                            + (site < 12
                                            && area.tick >= area.round.timing.core()
                                            && area.teams.size() > 8
                                    ? "/2s"
                                    : "/s");
            Location center = area.objectives.get(site);
            var particles = new NearbyParticles(center);
            int totalOnSite = Arrays.stream(counts[site]).sum();
            sites[site] =
                    area.floorPlan.site(
                            site,
                            center,
                            true,
                            owner,
                            totalOnSite > 0
                                    && (owner == null || totalOnSite > counts[site][ownerTeam]),
                            rateUnit);
            // Ownership transition feedback (capture / flip / lost)
            if (ownerTeam != prevOwner) {
                if (ownerTeam >= 0) {
                    area.milestone(
                            ownerTeam,
                            "games.FrostbiteConquest.capture-notice",
                            Map.of("site", name));
                    Color dustColor = teamParticleColor(owner);
                    particles.emit(
                            Particle.DUST,
                            1.5,
                            8,
                            1.2,
                            1.0,
                            1.2,
                            0,
                            new Particle.DustOptions(dustColor, 1.4f));
                    particles.emit(Particle.FIREWORK, 2.0, 4, .6, .6, .6, .08);
                }
                if (prevOwner >= 0) {
                    teamSound(prevOwner, Sound.BLOCK_NOTE_BLOCK_HAT, .18f, 1.05f);
                    String lostMsg =
                            owner != null
                                    ? MessageConfig.codeText(
                                            "games.FrostbiteConquest.site-lost",
                                            name,
                                            owner.getColoredName())
                                    : MessageConfig.codeText(
                                            "games.FrostbiteConquest.site-contested-lost", name);
                    teamMessage(prevOwner, lostMsg);
                }
            }
            if (owner != null) {
                captured.computeIfAbsent(ownerTeam, ignored -> new StringJoiner("、"))
                        .add(name + " (" + rateUnit + ")");
            }
            // Per-occupant real-time feedback (score tick, contested, outnumbered)
            for (Player occupant : siteOccupants.get(site)) {
                int occupantTeam = area.round.seat(occupant.getUniqueId()).team;
                if (ownerTeam == occupantTeam) {
                    float pitch = site == 12 ? 1.8f : site >= 8 ? 1.55f : 1.35f;
                    occupant.playSound(
                            occupant.getLocation(),
                            Sound.ENTITY_EXPERIENCE_ORB_PICKUP,
                            0.22f,
                            pitch);
                } else if (ownerTeam < 0 && totalOnSite > 0) {
                    occupant.playSound(
                            occupant.getLocation(), Sound.BLOCK_NOTE_BLOCK_SNARE, 0.28f, 0.95f);
                    personalActions.put(
                            occupant.getUniqueId(),
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.site-contesting-action", name));
                } else if (owner != null) {
                    personalActions.put(
                            occupant.getUniqueId(),
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.site-outnumbered-action",
                                    name,
                                    owner.getColoredName()));
                }
            }
            String state =
                    ownerTeam < 0
                            ? totalOnSite == 0
                                    ? MessageConfig.codeText("games.FrostbiteConquest.vacant")
                                    : MessageConfig.codeText("games.FrostbiteConquest.contested")
                            : area.teams.get(ownerTeam).getName() + " " + rateUnit;
            String label = name + " " + state;
            if (!label.equals(area.pointLabels[site]) && area.markers.containsKey(site))
                area.markers.get(site).text(LegacyText.component("<info>" + label));
            area.pointLabels[site] = label;
            particles.emit(Particle.END_ROD, 2.5, 3, .3, .6, .3, 0);
            Color ringColor =
                    owner != null
                            ? teamParticleColor(owner)
                            : totalOnSite > 0
                                    ? Color.fromRGB(0xFF, 0xB8, 0x30)
                                    : Color.fromRGB(0x9E, 0xD8, 0xFF);
            spawnSiteRing(particles, ConquestRound.radius(site), ringColor);
        }
        area.floorPlan.update(sites);
        area.playerSiteActions = personalActions;
        Map<Integer, String> actions = new HashMap<>();
        for (int t = 0; t < area.teams.size(); t++) {
            int band = area.round.score(t) / 100;
            if (band > area.scoreBands[t]) {
                area.scoreBands[t] = band;
                area.milestone(
                        t, "games.FrostbiteConquest.score-milestone", Map.of("score", band * 100));
            }
        }
        captured.forEach(
                (team, names) ->
                        actions.put(
                                team,
                                MessageConfig.codeText(
                                        "games.FrostbiteConquest.capturing", names.toString())));
        area.captureActions = actions;
    }

    private void spawnSiteRing(NearbyParticles audience, double radius, Color color) {
        if (audience.empty()) return;
        var dust = new Particle.DustOptions(color, 1.1f);
        for (int i = 0; i < 16; i++) {
            double angle = 2 * Math.PI * i / 16;
            audience.dust(radius * Math.cos(angle), 0.35, radius * Math.sin(angle), dust);
        }
    }

    private Color teamParticleColor(ChampionshipTeam team) {
        if (team == null || team.getColorName() == null) return Color.WHITE;
        return switch (team.getColorName().toUpperCase(Locale.ROOT)) {
            case "RED" -> Color.fromRGB(0xFF, 0x55, 0x55);
            case "ORANGE" -> Color.fromRGB(0xFF, 0x88, 0x20);
            case "YELLOW" -> Color.fromRGB(0xFF, 0xF5, 0x66);
            case "LIME" -> Color.fromRGB(0x55, 0xFF, 0x55);
            case "GREEN" -> Color.fromRGB(0x31, 0xE0, 0x61);
            case "CYAN", "AQUA" -> Color.fromRGB(0x24, 0xAB, 0xFF);
            case "LIGHT_BLUE" -> Color.fromRGB(0x5E, 0xE7, 0xFF);
            case "BLUE" -> Color.fromRGB(0x45, 0x7B, 0xFF);
            case "PURPLE" -> Color.fromRGB(0x8A, 0x70, 0xFF);
            case "MAGENTA", "PINK" -> Color.fromRGB(0xFF, 0x77, 0xD4);
            default -> Color.WHITE;
        };
    }

    private void teamSound(int teamIndex, Sound sound, float volume, float pitch) {
        if (teamIndex < 0 || teamIndex >= area.members.size()) return;
        for (UUID id : area.members.get(teamIndex)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) p.playSound(p.getLocation(), sound, volume, pitch);
        }
    }

    private void teamMessage(int teamIndex, String message) {
        if (teamIndex < 0 || teamIndex >= area.members.size()) return;
        var component = LegacyText.component(message);
        for (UUID id : area.members.get(teamIndex)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) p.sendMessage(component);
        }
    }

    void updateRanking() {
        var ranked =
                java.util.stream.IntStream.range(0, area.teams.size())
                        .boxed()
                        .sorted(Comparator.comparingInt(area.round::score).reversed())
                        .toList();
        List<String> rows = new ArrayList<>();
        int rank = 0, lastScore = -1;
        for (int i = 0; i < ranked.size(); i++) {
            int team = ranked.get(i), score = area.round.score(team);
            if (score != lastScore) rank = i + 1;
            lastScore = score;
            String entry =
                    MessageConfig.legacyText(
                            "games.FrostbiteConquest.rank-entry",
                            rank,
                            area.teams.get(team).getColoredName(),
                            score);
            // A vanilla sidebar has 15 visible rows. Pair entries when all 16 teams play.
            if (ranked.size() > 15 && i % 2 == 1)
                rows.set(rows.size() - 1, rows.getLast() + "    " + entry);
            else rows.add(entry);
        }
        area.rankingRows = List.copyOf(rows);
    }
}
