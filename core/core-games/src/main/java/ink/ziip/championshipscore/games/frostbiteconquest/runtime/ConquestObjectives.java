package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.SiteStatus;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.State;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestFloorPlan;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestFloorPlan.SiteOverlay;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;
import ink.ziip.championshipscore.shared.presentation.DurationText;

import org.bukkit.*;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;

import java.util.*;

final class ConquestObjectives {
    private final ConquestSession area;
    private final Map<UUID, int[]> playerSiteDwell = new HashMap<>();

    ConquestObjectives(ConquestSession area) {
        this.area = area;
    }

    void resetDwell() {
        playerSiteDwell.clear();
    }

    void clearPlayerDwell(UUID player) {
        playerSiteDwell.remove(player);
    }

    void initializeMap() {
        pushOverlaysToPlan(area.floorPlan);
        if (area.useHalfMaps) {
            pushOverlaysToPlan(area.halfPlans[0]);
            pushOverlaysToPlan(area.halfPlans[1]);
        }
    }

    private void pushOverlaysToPlan(ConquestFloorPlan plan) {
        var sites = new SiteOverlay[ConquestRound.SITE_COUNT];
        for (int i = 0; i < ConquestRound.SITE_COUNT; i++) {
            sites[i] =
                    plan.site(
                            i,
                            area.objectives.get(i),
                            area.round.open(i, area.tick),
                            area.round.preview(i, area.tick),
                            null,
                            false,
                            "");
        }
        plan.update(sites);
    }

    void createMarkers() {
        initializeMap();
        for (int i = 0; i < area.objectives.size(); i++) {
            Location center = area.objectives.get(i).clone().add(0, 3.6, 0);
            TextDisplay label =
                    center.getWorld()
                            .spawn(
                                    center,
                                    TextDisplay.class,
                                    d -> {
                                        d.setPersistent(false);
                                        d.setBillboard(Display.Billboard.CENTER);
                                        d.setSeeThrough(false);
                                    });
            area.markers.put(i, label);
            if (area.round.open(i, area.tick)) {
                area.works.showBeacon(i, area.objectives.get(i), null);
            }
        }
    }

    boolean onSite(Location pos, int site) {
        var center = area.objectives.get(site);
        return Math.abs(pos.getY() - center.getY()) <= 3.5
                && ConquestSession.horizontal(pos, center)
                        <= Math.pow(ConquestRound.radius(site), 2);
    }

    boolean teamEligibleForSite(int team, int site) {
        if (!area.dualHarborLayout()) return true;
        if (area.round.dualHalfActive()
                && ConquestRound.siteHalf(site) != area.round.halfOfTeam(team)) {
            return false;
        }
        if (!area.round.bridgesOpen(area.tick) && area.round.teamCount() >= 6 && site < 12) {
            return (site / 3) == area.round.sectorOfTeam(team);
        }
        return true;
    }

    int activeSiteAt(Location pos, int team) {
        for (int site = 0; site < ConquestRound.SITE_COUNT; site++) {
            if (area.round.open(site, area.tick)
                    && teamEligibleForSite(team, site)
                    && onSite(pos, site)) {
                return site;
            }
        }
        return -1;
    }

    ConquestSession.Phase phase() {
        int t = area.tick;
        var timing = area.round.timing;
        if (t >= timing.core()) return ConquestSession.Phase.OVERDRIVE;
        if (t >= timing.seal()) return ConquestSession.Phase.HARBOR;
        if (t >= timing.rollout()) return ConquestSession.Phase.SECTOR;
        return ConquestSession.Phase.ROLLOUT;
    }

    int nextTransitionTick() {
        return area.round.timing.nextTransitionTick(area.tick);
    }

    private int nextEventSeconds() {
        int nextTick = Math.min(area.round.timing.limit(), nextTransitionTick());
        return Math.max(0, (nextTick - area.tick + 19) / 20);
    }

    private String nextEventName() {
        int nextTick = nextTransitionTick();
        var timing = area.round.timing;
        if (nextTick <= timing.rollout())
            return MessageConfig.legacyText("games.FrostbiteConquest.next-rollout");
        if (nextTick == timing.seal())
            return MessageConfig.legacyText("games.FrostbiteConquest.next-harbor");
        if (nextTick == timing.core())
            return MessageConfig.legacyText("games.FrostbiteConquest.next-overdrive");
        if (nextTick < timing.limit())
            return MessageConfig.legacyText("games.FrostbiteConquest.next-rotate");
        return MessageConfig.legacyText("games.FrostbiteConquest.next-end");
    }

    String nextEventLine() {
        return area.inProgress()
                ? nextEventName() + " " + DurationText.minutesSeconds(nextEventSeconds())
                : "-";
    }

    String siteName(int site) {
        if (!area.dualHarborLayout()) {
            if (site < 8)
                return MessageConfig.codeText("games.FrostbiteConquest.legacy-outer", site + 1);
            if (site < 12)
                return MessageConfig.codeText("games.FrostbiteConquest.legacy-inner", site - 7);
            return MessageConfig.codeText("games.FrostbiteConquest.legacy-core");
        }
        if (site < 3)
            return MessageConfig.codeText(
                    "games.FrostbiteConquest.district-oil", String.valueOf((char) ('A' + site)));
        if (site < 6)
            return MessageConfig.codeText(
                    "games.FrostbiteConquest.district-boiler",
                    String.valueOf((char) ('A' + (site - 3))));
        if (site < 9)
            return MessageConfig.codeText(
                    "games.FrostbiteConquest.district-shipyard",
                    String.valueOf((char) ('A' + (site - 6))));
        if (site < 12)
            return MessageConfig.codeText(
                    "games.FrostbiteConquest.district-town",
                    String.valueOf((char) ('A' + (site - 9))));
        if (site == 12) return MessageConfig.codeText("games.FrostbiteConquest.port-core");
        return MessageConfig.codeText("games.FrostbiteConquest.starboard-core");
    }

    /** Advances 1-tick dwell counters, plurality takeovers, and 20-tick energy production. */
    void tickObjectives() {
        int teamCount = area.teams.size();
        int[][] realVotes = new int[ConquestRound.SITE_COUNT][teamCount];
        List<List<Player>> siteOccupants = new ArrayList<>(ConquestRound.SITE_COUNT);
        for (int i = 0; i < ConquestRound.SITE_COUNT; i++) siteOccupants.add(new ArrayList<>());

        for (UUID id : area.participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !area.eligible(p) || !area.round.seat(id).canCapture(area.tick)) {
                playerSiteDwell.remove(id);
                continue;
            }
            int[] dwell =
                    playerSiteDwell.computeIfAbsent(
                            id, ignored -> new int[ConquestRound.SITE_COUNT]);
            Location pos = p.getLocation();
            int team = area.round.seat(id).team;
            for (int site = 0; site < ConquestRound.SITE_COUNT; site++) {
                if (area.round.open(site, area.tick)
                        && teamEligibleForSite(team, site)
                        && onSite(pos, site)) {
                    dwell[site] = Math.min(200, dwell[site] + 1);
                    siteOccupants.get(site).add(p);
                    if (dwell[site] >= ConquestRound.DWELL_TICKS) {
                        realVotes[site][team]++;
                    }
                } else {
                    dwell[site] = 0;
                }
            }
        }

        boolean visualBeat = (area.tick % 20 == 0);
        Map<Integer, StringJoiner> captured = visualBeat ? new HashMap<>() : null;
        Map<UUID, String> personalActions = visualBeat ? new HashMap<>() : null;
        SiteOverlay[] fullOverlays = visualBeat ? new SiteOverlay[ConquestRound.SITE_COUNT] : null;
        SiteOverlay[] westOverlays =
                visualBeat && area.useHalfMaps ? new SiteOverlay[ConquestRound.SITE_COUNT] : null;
        SiteOverlay[] eastOverlays =
                visualBeat && area.useHalfMaps ? new SiteOverlay[ConquestRound.SITE_COUNT] : null;

        for (int site = 0; site < ConquestRound.SITE_COUNT; site++) {
            boolean open = area.round.open(site, area.tick);
            boolean preview = area.round.preview(site, area.tick);
            Location center = area.objectives.get(site);
            if (!open) {
                area.round.stepSite(site, realVotes[site], area.tick, 1);
                if (visualBeat) {
                    if (preview) {
                        area.works.emitPreviewPulse(center);
                        String previewLabel = siteName(site);
                        if (!previewLabel.equals(area.pointLabels[site])
                                && area.markers.containsKey(site)) {
                            area.markers
                                    .get(site)
                                    .text(LegacyText.component("<accent>▶ " + previewLabel));
                            area.pointLabels[site] = previewLabel;
                        }
                    } else if (area.pointLabels[site] != null && area.markers.containsKey(site)) {
                        area.markers.get(site).text(null);
                        area.pointLabels[site] = null;
                    }
                    area.works.closeBeacon(site);
                    area.previousOwners[site] = -1;
                    area.previousProducing[site] = false;
                    fullOverlays[site] =
                            area.floorPlan.site(site, center, false, preview, null, false, "");
                    if (area.useHalfMaps) {
                        westOverlays[site] =
                                area.halfPlans[0].site(
                                        site, center, false, preview, null, false, "");
                        eastOverlays[site] =
                                area.halfPlans[1].site(
                                        site, center, false, preview, null, false, "");
                    }
                }
                continue;
            }

            int[] effectiveVotes = new int[teamCount];
            int totalVotes = 0;
            for (int t = 0; t < teamCount; t++) {
                int v = realVotes[site][t];
                if (v > 0 && teamEligibleForSite(t, site)) {
                    v = Math.min(4, v + area.powerUps().snowmanVotes(site, t));
                }
                effectiveVotes[t] = v;
                totalVotes += v;
            }

            int prevOwner = area.previousOwners[site];
            SiteStatus status = area.round.stepSite(site, effectiveVotes, area.tick, 1);
            int ownerTeam = status.ownerTeam();
            ChampionshipTeam owner = ownerTeam < 0 ? null : area.teams.get(ownerTeam);
            String name = siteName(site);
            String rateUnit = "+" + status.rate() + "/s";

            if (ownerTeam != prevOwner) {
                area.previousOwners[site] = ownerTeam;
                area.works.showBeacon(site, center, owner);
                var particles = new NearbyParticles(center);
                if (ownerTeam >= 0) {
                    area.milestone(
                            ownerTeam,
                            "games.FrostbiteConquest.capture-notice",
                            Map.of("site", name));
                    Color dustColor = teamParticleColor(owner);
                    particles.emit(
                            Particle.DUST,
                            1.5,
                            12,
                            1.4,
                            1.0,
                            1.4,
                            0,
                            new Particle.DustOptions(dustColor, 1.45f));
                    particles.emit(Particle.FIREWORK, 2.0, 6, 0.7, 0.7, 0.7, 0.08);
                }
                if (prevOwner >= 0 && ownerTeam >= 0) {
                    teamSound(prevOwner, Sound.BLOCK_NOTE_BLOCK_HAT, 0.25f, 0.95f);
                    teamMessage(
                            prevOwner,
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.site-lost",
                                    name,
                                    owner.getColoredName()));
                }
            }

            if (status.pulsedTeam() >= 0) {
                area.milestone(
                        status.pulsedTeam(),
                        "games.FrostbiteConquest.pulse-notice",
                        Map.of("site", name));
            }

            if (!visualBeat) continue;

            area.works.showBeacon(site, center, owner);
            boolean producingNow = status.producing();
            boolean pausedByTie = ownerTeam >= 0 && status.tied();
            if (area.previousProducing[site] && pausedByTie) {
                teamSound(ownerTeam, Sound.BLOCK_NOTE_BLOCK_SNARE, 0.28f, 0.95f);
                teamMessage(
                        ownerTeam,
                        MessageConfig.codeText(
                                "games.FrostbiteConquest.site-contested-lost", name));
            }
            area.previousProducing[site] = producingNow;

            fullOverlays[site] =
                    area.floorPlan.site(
                            site, center, true, false, owner, status.contested(), rateUnit);
            if (area.useHalfMaps) {
                westOverlays[site] =
                        area.halfPlans[0].site(
                                site, center, true, false, owner, status.contested(), rateUnit);
                eastOverlays[site] =
                        area.halfPlans[1].site(
                                site, center, true, false, owner, status.contested(), rateUnit);
            }

            if (owner != null && producingNow) {
                captured.computeIfAbsent(ownerTeam, ignored -> new StringJoiner(" · "))
                        .add(name + " (" + rateUnit + ")");
            }

            for (Player occupant : siteOccupants.get(site)) {
                int occTeam = area.round.seat(occupant.getUniqueId()).team;
                if (status.claimingTeam() == occTeam) {
                    String sec =
                            String.format(Locale.ROOT, "%.1f", status.claimRemainingTicks() / 20.0);
                    personalActions.put(
                            occupant.getUniqueId(),
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.site-claiming-action", name, sec));
                    occupant.playSound(
                            occupant.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.25f, 1.25f);
                } else if (ownerTeam == occTeam && producingNow) {
                    float pitch = site >= 12 ? 1.8f : 1.45f;
                    occupant.playSound(
                            occupant.getLocation(),
                            Sound.ENTITY_EXPERIENCE_ORB_PICKUP,
                            0.22f,
                            pitch);
                } else if (status.tied() && totalVotes > 0) {
                    occupant.playSound(
                            occupant.getLocation(), Sound.BLOCK_NOTE_BLOCK_SNARE, 0.28f, 0.95f);
                    personalActions.put(
                            occupant.getUniqueId(),
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.site-contesting-action", name));
                } else {
                    int leadTeam = status.claimingTeam() >= 0 ? status.claimingTeam() : ownerTeam;
                    if (leadTeam >= 0 && leadTeam != occTeam) {
                        personalActions.put(
                                occupant.getUniqueId(),
                                MessageConfig.codeText(
                                        "games.FrostbiteConquest.site-outnumbered-action",
                                        name,
                                        area.teams.get(leadTeam).getColoredName()));
                    }
                }
            }

            String stateLabel;
            if (status.claimingTeam() >= 0) {
                String sec =
                        String.format(Locale.ROOT, "%.1f", status.claimRemainingTicks() / 20.0);
                stateLabel =
                        area.teams.get(status.claimingTeam()).getName()
                                + " "
                                + MessageConfig.codeText("games.FrostbiteConquest.claiming", sec);
            } else if (ownerTeam < 0) {
                stateLabel =
                        totalVotes == 0
                                ? MessageConfig.codeText("games.FrostbiteConquest.vacant")
                                : MessageConfig.codeText("games.FrostbiteConquest.contested");
            } else if (pausedByTie) {
                stateLabel =
                        area.teams.get(ownerTeam).getName()
                                + " "
                                + MessageConfig.codeText("games.FrostbiteConquest.contested");
            } else {
                stateLabel = area.teams.get(ownerTeam).getName() + " " + rateUnit;
            }
            String label = name + " " + stateLabel;
            if (!label.equals(area.pointLabels[site]) && area.markers.containsKey(site)) {
                area.markers.get(site).text(LegacyText.component("<info>" + label));
            }
            area.pointLabels[site] = label;

            var particles = new NearbyParticles(center);
            particles.emit(Particle.END_ROD, 2.5, 3, 0.3, 0.6, 0.3, 0);
            Color ringColor =
                    status.claimingTeam() >= 0
                            ? teamParticleColor(area.teams.get(status.claimingTeam()))
                            : owner != null && producingNow
                                    ? teamParticleColor(owner)
                                    : totalVotes > 0
                                            ? Color.fromRGB(0xFF, 0xB8, 0x30)
                                            : Color.fromRGB(0x9E, 0xD8, 0xFF);
            spawnSiteRing(particles, ConquestRound.radius(site), ringColor);
        }

        if (!visualBeat) return;

        area.floorPlan.update(fullOverlays);
        if (area.useHalfMaps) {
            area.halfPlans[0].update(westOverlays);
            area.halfPlans[1].update(eastOverlays);
        }
        area.playerSiteActions = personalActions;
        for (int t = 0; t < teamCount; t++) {
            int band = area.round.score(t) / 40;
            if (band > area.scoreBands[t]) {
                area.scoreBands[t] = band;
                area.milestone(
                        t, "games.FrostbiteConquest.score-milestone", Map.of("score", band * 40));
            }
        }
        Map<Integer, String> actions = new HashMap<>();
        captured.forEach(
                (team, names) ->
                        actions.put(
                                team,
                                MessageConfig.codeText(
                                        "games.FrostbiteConquest.capturing", names.toString())));
        area.captureActions = actions;
    }

    void updateActions(ConquestSession.Phase phase, Map<Integer, String> previous) {
        var timing = area.round.timing;
        int t = area.tick;
        String action = "";

        if (t == timing.rollout()) {
            action = MessageConfig.codeText("games.FrostbiteConquest.phase-sector");
            area.slot().audience().title(MessageConfig.codeText(phase.boss), action);
            area.slot().audience().participantSound(Sound.BLOCK_BEACON_ACTIVATE, 0.75f, 1.0f);
        } else if (t == timing.seal()) {
            area.slot()
                    .audience()
                    .message(MessageConfig.codeText("games.FrostbiteConquest.chat-harbor"));
            action = MessageConfig.codeText("games.FrostbiteConquest.phase-harbor");
            area.slot().audience().title(MessageConfig.codeText(phase.boss), action);
            area.slot().audience().participantSound(Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.05f);
        } else if (t == timing.core()) {
            area.slot()
                    .audience()
                    .message(MessageConfig.codeText("games.FrostbiteConquest.chat-overdrive"));
            action = MessageConfig.codeText("games.FrostbiteConquest.phase-overdrive");
            area.slot().audience().title(MessageConfig.codeText(phase.boss), action);
            area.slot().audience().participantSound(Sound.EVENT_RAID_HORN, 0.8f, 1.0f);
        } else if (t == timing.p1Mid() || t == timing.p2Mid() || t == timing.p3Mid()) {
            area.slot()
                    .audience()
                    .message(MessageConfig.codeText("games.FrostbiteConquest.chat-rotate"));
            action = MessageConfig.codeText("games.FrostbiteConquest.phase-rotate");
            area.slot().audience().participantSound(Sound.BLOCK_BEACON_POWER_SELECT, 0.75f, 1.15f);
        } else {
            int nextTick = nextTransitionTick();
            if (nextTick < timing.limit() && nextTick - t == ConquestRound.PREVIEW_TICKS) {
                broadcastHalfPreviews();
            }
            int seconds = nextEventSeconds();
            if (seconds >= 1 && seconds <= 8) {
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
                    || previous.containsKey(seat.team)) {
                sendStatus(player, seat, action, capture);
            }
        }
        if (!action.isEmpty()) area.slot().audience().spectatorActionBar(action);
    }

    private void broadcastHalfPreviews() {
        for (int half = 0; half < 2; half++) {
            if (!area.round.halfActive(half)) continue;
            StringJoiner names = new StringJoiner(" / ");
            for (int site = 0; site < ConquestRound.SITE_COUNT; site++) {
                boolean inHalf = !area.dualHarborLayout() || ConquestRound.siteHalf(site) == half;
                if (inHalf && area.round.preview(site, area.tick)) {
                    names.add(siteName(site));
                }
            }
            if (names.length() == 0) continue;
            var msg =
                    LegacyText.component(
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.preview-notice", names.toString()));
            for (int t = 0; t < area.teams.size(); t++) {
                if (area.round.halfOfTeam(t) != half) continue;
                for (UUID id : area.members.get(t)) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline()) {
                        p.sendMessage(msg);
                        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.25f);
                    }
                }
            }
        }
    }

    void sendStatus(Player player, ConquestRound.Seat seat, String phase, String capture) {
        String status;
        if (seat.state() == State.FROZEN) {
            status =
                    MessageConfig.codeText(
                            "games.FrostbiteConquest.frozen-countdown",
                            String.format(
                                    Locale.ROOT, "%.1f", seat.solidRemaining(area.tick) / 20.0));
        } else if (seat.state() == State.CRAWLING) {
            String tip =
                    area.hasActiveSpawnfire(player.getUniqueId())
                            ? MessageConfig.codeText("games.FrostbiteConquest.crawl-campfire-tip")
                            : "";
            status =
                    MessageConfig.codeText(
                            "games.FrostbiteConquest.crawl-countdown",
                            String.format(
                                    Locale.ROOT, "%.1f", seat.coldRemaining(area.tick) / 20.0),
                            tip);
        } else {
            status = phase;
        }
        if (!capture.isEmpty()) {
            status = status.isEmpty() ? capture : status + " <muted>• " + capture;
        }
        if (!status.isEmpty()) {
            CoreMessages.sendActionBar(player, LegacyText.component(status));
        }
    }

    private void spawnSiteRing(NearbyParticles audience, double radius, Color color) {
        if (audience.empty()) return;
        var dust = new Particle.DustOptions(color, 1.15f);
        for (int i = 0; i < 20; i++) {
            double angle = 2 * Math.PI * i / 20;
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
            if (ranked.size() > 15 && i % 2 == 1)
                rows.set(rows.size() - 1, rows.getLast() + "    " + entry);
            else rows.add(entry);
        }
        area.rankingRows = List.copyOf(rows);
    }
}
