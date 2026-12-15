package ink.ziip.championshipscore.games.prepare.gui;

import static ink.ziip.championshipscore.games.prepare.gui.StudioSetting.*;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.prepare.step.CountdownBlockDisappearanceStep;
import ink.ziip.championshipscore.games.prepare.tgttos.TGTTOSAreaTypeStep;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class MapSettingsTab {
    private MapSettingsTab() {}

    static List<StudioSetting> settings(BaseGameConfig config) {
        var items = new ArrayList<StudioSetting>();
        items.add(
                integer(
                        "timer",
                        GuiConfig.text("map-editor.menus.step-list.labels.timer"),
                        config::getTimer,
                        config::setTimer,
                        10,
                        Integer.MAX_VALUE,
                        15,
                        () -> config.setTimer(null)));
        switch (config) {
            case AceRaceConfig c -> {
                items.add(
                        number(
                                "laps",
                                GuiConfig.text("map-editor.menus.step-list.labels.laps"),
                                c::getLaps,
                                c::setLaps,
                                1,
                                10));
                items.add(
                        number(
                                "start-line.fall-y",
                                GuiConfig.text("map-editor.menus.step-list.labels.fall-y"),
                                c::getStartFallY,
                                c::setStartFallY,
                                -2048,
                                2048));
            }
            case TGTTOSConfig c -> {
                items.add(
                        choice(
                                "area-type",
                                GuiConfig.text("map-editor.menus.step-list.labels.area-type"),
                                c::getAreaType,
                                c::setAreaType,
                                TGTTOSAreaTypeStep.options().stream()
                                        .map(TGTTOSAreaTypeStep.Option::value)
                                        .toList()));
                items.add(
                        choice(
                                "countdown-block-disappearance.mode",
                                GuiConfig.text("map-editor.menus.step-list.labels.disappearance"),
                                c::getCountdownBlockDisappearanceMode,
                                c::setCountdownBlockDisappearanceMode,
                                Arrays.stream(CountdownBlockDisappearanceStep.Mode.values())
                                        .map(CountdownBlockDisappearanceStep.Mode::value)
                                        .toList()));
            }
            case SkyIslandConfig c -> {
                items.add(
                        number(
                                "boundary.radius",
                                GuiConfig.text("map-editor.menus.step-list.labels.radius"),
                                c::getBoundaryRadius,
                                c::setBoundaryRadius,
                                1,
                                30000000));
                items.add(
                        number(
                                "boundary.default-height",
                                GuiConfig.text("map-editor.menus.step-list.labels.default-height"),
                                c::getBoundaryDefaultHeight,
                                c::setBoundaryDefaultHeight,
                                -2048,
                                2048));
                items.add(
                        number(
                                "boundary.middle-height",
                                GuiConfig.text("map-editor.menus.step-list.labels.middle-height"),
                                c::getBoundaryMiddleHeight,
                                c::setBoundaryMiddleHeight,
                                -2048,
                                2048));
                items.add(
                        number(
                                "boundary.lowest-height",
                                GuiConfig.text("map-editor.menus.step-list.labels.lowest-height"),
                                c::getBoundaryLowestHeight,
                                c::setBoundaryLowestHeight,
                                -2048,
                                2048));
                items.add(
                        number(
                                "time.disable-health-regain",
                                GuiConfig.text("map-editor.menus.step-list.labels.health-regain"),
                                c::getTimeDisableHealthRegain,
                                c::setTimeDisableHealthRegain,
                                0,
                                86400));
                items.add(
                        integer(
                                "time.spawn-happy-ghast",
                                GuiConfig.text("map-editor.menus.step-list.labels.ghast"),
                                c::getSpawnHappyGhast,
                                c::setSpawnHappyGhast,
                                1,
                                c.getTimer(),
                                1,
                                c.getGame() == GameTypeEnum.SkyWars
                                        ? () -> c.setSpawnHappyGhast(null)
                                        : null));
                for (int index = 0; index <= c.getShrinkTime().size(); index++)
                    items.add(phase(c, index));
            }
            case DodgeboltConfig c -> {
                items.add(
                        number(
                                "round-restart-delay",
                                GuiConfig.text("map-editor.menus.step-list.labels.restart-delay"),
                                c::getRoundRestartDelay,
                                c::setRoundRestartDelay,
                                1,
                                3600));
                items.add(
                        number(
                                "shots-per-shrink",
                                GuiConfig.text("map-editor.menus.step-list.labels.shots"),
                                c::getShotsPerShrink,
                                c::setShotsPerShrink,
                                1,
                                1000));
                items.add(
                        number(
                                "max-shrink-levels",
                                GuiConfig.text("map-editor.menus.step-list.labels.shrink-levels"),
                                c::getMaxShrinkLevels,
                                c::setMaxShrinkLevels,
                                0,
                                1000));
            }
            case SulfurSoccerConfig c -> {
                items.add(
                        number(
                                "goals-to-win",
                                GuiConfig.text("map-editor.menus.step-list.labels.goals"),
                                c::getGoalsToWin,
                                c::setGoalsToWin,
                                1,
                                1000));
                items.add(
                        number(
                                "kickoff-countdown",
                                GuiConfig.text("map-editor.menus.step-list.labels.kickoff"),
                                c::getKickoffCountdown,
                                c::setKickoffCountdown,
                                1,
                                60));
            }
            case BuildMartConfig c -> {
                items.add(
                        number(
                                "golden-refresh-seconds",
                                GuiConfig.text("map-editor.menus.step-list.labels.golden-refresh"),
                                c::getGoldenRefreshSeconds,
                                c::setGoldenRefreshSeconds,
                                1,
                                86400));
                items.add(
                        number(
                                "portal-cooldown-millis",
                                GuiConfig.text("map-editor.menus.step-list.labels.cooldown"),
                                c::getPortalCooldownMillis,
                                n -> c.setPortalCooldownMillis(n),
                                0,
                                Integer.MAX_VALUE));
            }
            case CraftingFeastConfig c -> {
                items.add(
                        toggle(
                                "tutorial-enabled",
                                GuiConfig.text("map-editor.menus.step-list.labels.tutorial"),
                                c::isTutorialEnabled,
                                c::setTutorialEnabled));
                items.add(
                        number(
                                "arrival-seconds",
                                GuiConfig.text("map-editor.menus.step-list.labels.arrival"),
                                c::getArrivalSeconds,
                                c::setArrivalSeconds,
                                5,
                                86400));
                items.add(
                        number(
                                "patience-seconds",
                                GuiConfig.text("map-editor.menus.step-list.labels.patience"),
                                c::getPatienceSeconds,
                                c::setPatienceSeconds,
                                10,
                                86400));
                items.add(
                        number(
                                "maximum-tip",
                                GuiConfig.text("map-editor.menus.step-list.labels.tip"),
                                c::getMaximumTip,
                                c::setMaximumTip,
                                0,
                                1000));
                items.add(
                        number(
                                "vip-every",
                                GuiConfig.text("map-editor.menus.step-list.labels.vip-every"),
                                c::getVipEvery,
                                c::setVipEvery,
                                0,
                                100));
                items.add(
                        number(
                                "vip-bonus-percent",
                                GuiConfig.text("map-editor.menus.step-list.labels.vip-bonus"),
                                c::getVipBonusPercent,
                                c::setVipBonusPercent,
                                0,
                                300));
                items.add(
                        number(
                                "delivery-bonus-percent",
                                GuiConfig.text("map-editor.menus.step-list.labels.delivery-bonus"),
                                c::getDeliveryBonusPercent,
                                c::setDeliveryBonusPercent,
                                0,
                                300));
            }
            case TNTRunConfig c ->
                    items.add(
                            new StudioSetting(
                                    "elimination-y",
                                    GuiConfig.text(
                                            "map-editor.menus.step-list.labels.elimination-y"),
                                    () ->
                                            String.valueOf(
                                                    c.getEliminationY() == null
                                                            ? c.getDefaultEliminationY()
                                                            : c.getEliminationY()),
                                    v -> c.setEliminationY(Double.valueOf(v)),
                                    List.of(),
                                    1,
                                    -2048,
                                    2048,
                                    c::inheritEliminationHeight));
            case HotyCodyDuskyConfig c -> {
                items.add(
                        toggle(
                                "extended-items",
                                GuiConfig.text("map-editor.menus.step-list.labels.extended"),
                                c::isExtendedItems,
                                c::setExtendedItems));
                items.add(
                        integer(
                                "safe-floor-offset",
                                GuiConfig.text("map-editor.menus.step-list.labels.floor-offset"),
                                c::getSafeFloorOffset,
                                c::setSafeFloorOffset,
                                -2048,
                                2048,
                                1,
                                () -> c.setSafeFloorOffset(null)));
                items.add(
                        integer(
                                "ceiling-offset",
                                GuiConfig.text("map-editor.menus.step-list.labels.ceiling-offset"),
                                c::getCeilingOffset,
                                c::setCeilingOffset,
                                -2048,
                                2048,
                                1,
                                () -> c.setCeilingOffset(null)));
            }
            case BingoConfig c -> {
                items.add(
                        number(
                                "scatter-radius",
                                GuiConfig.text("map-editor.menus.step-list.labels.scatter-radius"),
                                c::getScatterRadius,
                                c::setScatterRadius,
                                1,
                                30000000));
                items.add(
                        number(
                                "scatter-jitter",
                                GuiConfig.text("map-editor.menus.step-list.labels.scatter-jitter"),
                                c::getScatterJitter,
                                c::setScatterJitter,
                                0,
                                30000000));
                items.add(
                        number(
                                "scatter-max-tries",
                                GuiConfig.text("map-editor.menus.step-list.labels.scatter-tries"),
                                c::getScatterMaxTries,
                                c::setScatterMaxTries,
                                1,
                                10000));
            }
            default -> {}
        }
        return items;
    }

    private static StudioSetting phase(SkyIslandConfig c, int i) {
        boolean add = i == c.getShrinkTime().size();
        return new StudioSetting(
                "shrink-time",
                add
                        ? GuiConfig.text("map-editor.menus.step-list.labels.add-phase")
                        : GuiConfig.text("map-editor.menus.step-list.labels.phase") + (i + 1),
                () -> add ? "" : c.getShrinkTime().get(i),
                text -> {
                    var rows = new ArrayList<>(c.getShrinkTime());
                    if (add) rows.add(text);
                    else rows.set(i, text);
                    c.setShrinkTime(rows);
                },
                List.of(),
                0,
                0,
                0,
                add || c.getShrinkTime().size() == 1
                        ? null
                        : () -> {
                            var rows = new ArrayList<>(c.getShrinkTime());
                            rows.remove(i);
                            c.setShrinkTime(rows);
                        });
    }
}
