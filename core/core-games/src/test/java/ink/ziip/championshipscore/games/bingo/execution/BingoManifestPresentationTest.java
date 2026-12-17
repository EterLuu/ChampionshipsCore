package ink.ziip.championshipscore.games.bingo.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.protocol.BingoDifficulty;
import ink.ziip.championshipscore.protocol.BingoMode;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.BingoVariantRules;
import ink.ziip.championshipscore.shared.presentation.BingoCardPresentation;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestObjects;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class BingoManifestPresentationTest {
    @Test
    void eachRunModeFreezesConfiguredTimeUnitsAcrossLaterReloads() throws Exception {
        var plugin = TestObjects.allocate(TestPlugin.class);
        var config = new MessageConfig(plugin);
        var document = BundledYaml.load("message.yml");
        var language = BundledYaml.load("bingo/lang/zh_CN.yml");
        var service = TestObjects.allocate(MessageService.class);
        TestObjects.set(service, "current", language);
        TestObjects.set(service, "fallback", language);
        TestObjects.set(service, "log", Logger.getAnonymousLogger());
        var global = TestObjects.field(MessageService.class, "instance");
        Object previous = global.get(null);
        global.set(null, service);
        try {
            var gui = BundledYaml.load("gui.yml");
            TestObjects.field(GuiConfig.class, "active").set(null, gui);
            var factory = new BingoManifestFactory(plugin);
            var vote =
                    new BingoVariantRules(
                            BingoMode.SPEEDRUN, BingoDifficulty.LITE, 4, BingoRemix.NONE);
            for (var mode : GameRunMode.values()) {
                document.set("presentation.player.prefix", "custom %label%");
                document.set("games.Bingo.action-bar-count-down-pvp", "PvP %time%");
                document.set("games.Bingo.action-bar-count-down-protection", "%grace% / %time%");
                document.set("presentation.duration.seconds", "%seconds%s");
                document.set("presentation.duration.minutes-seconds", "%minutes%m %seconds%s");
                config.loadFromConfiguration(document);
                gui.set(
                        "games.bingo.menus.card.items.info.lore",
                        java.util.List.of("before", "%win-hint%", "after"));
                gui.set(
                        "spectator.menus.player-teleport-selector.items.player.lore",
                        java.util.List.of("first", "%player%", "last"));
                gui.set(
                        "games.bingo.menus.teammate-teleport.items.teammate.lore",
                        java.util.List.of("first", "%player%", "last"));
                gui.set(
                        "games.bingo.menus.card.items.task.states.completed.lore",
                        java.util.List.of("first", "%player%", "last"));
                language.set("card.win_hint.speedrun", "Reach %arg1% lines");
                var original = factory.presentation(mode, vote);
                document.set("presentation.player.prefix", "");
                document.set("games.Bingo.action-bar-count-down-pvp", "");
                document.set("games.Bingo.action-bar-count-down-protection", "changed %time%");
                document.set("presentation.duration.seconds", "%seconds% sec");
                config.loadFromConfiguration(document);
                gui.set("games.bingo.menus.card.items.info.lore", java.util.List.of());
                gui.set(
                        "spectator.menus.player-teleport-selector.items.player.lore",
                        java.util.List.of());
                gui.set(
                        "games.bingo.menus.teammate-teleport.items.teammate.lore",
                        java.util.List.of());
                gui.set(
                        "games.bingo.menus.card.items.task.states.completed.lore",
                        java.util.List.of());
                language.set("card.win_hint.speedrun", "New goal {0}");
                var newer = factory.presentation(mode, vote);
                assertEquals("Reach 4 lines", original.message("card.win_hint"));
                assertEquals("New goal 4", newer.message("card.win_hint"));
                assertEquals(
                        3,
                        BingoTaskPresentation.from(original)
                                .states()
                                .get(BingoTaskPresentation.State.COMPLETED)
                                .lore()
                                .size());
                assertTrue(
                        BingoTaskPresentation.from(newer)
                                .states()
                                .get(BingoTaskPresentation.State.COMPLETED)
                                .lore()
                                .isEmpty());
                assertEquals(
                        3,
                        ink.ziip.championshipscore.shared.presentation.PlayerListPresentation
                                .teammates(original)
                                .items()
                                .get("player")
                                .lore()
                                .size());
                assertEquals(
                        0,
                        ink.ziip.championshipscore.shared.presentation.PlayerListPresentation
                                .teammates(newer)
                                .items()
                                .get("player")
                                .lore()
                                .size());
                assertEquals(
                        3,
                        ink.ziip.championshipscore.shared.presentation.PlayerListPresentation
                                .spectator(original)
                                .items()
                                .get("player")
                                .lore()
                                .size());
                assertEquals(
                        0,
                        ink.ziip.championshipscore.shared.presentation.PlayerListPresentation
                                .spectator(newer)
                                .items()
                                .get("player")
                                .lore()
                                .size());
                assertEquals(
                        "custom %label%",
                        ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                                        original.messages())
                                .prefix());
                assertEquals(
                        "",
                        ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                                        newer.messages())
                                .prefix());
                assertEquals(3, BingoCardPresentation.from(original).info().lore().size());
                assertEquals(0, BingoCardPresentation.from(newer).info().lore().size());
                assertEquals("PvP %time%", original.message("bingo.timer-pvp"), mode.name());
                assertEquals(
                        "%grace% / %time%",
                        original.message("bingo.timer-protection"), mode.name());
                assertEquals("", newer.message("bingo.timer-pvp"), mode.name());
                assertEquals(
                        "changed %time%", newer.message("bingo.timer-protection"), mode.name());
                assertEquals("%seconds%s", original.message("duration.seconds"), mode.name());
                assertEquals(
                        "%minutes%m %seconds%s",
                        original.message("duration.minutes-seconds"), mode.name());
                assertEquals("%seconds% sec", newer.message("duration.seconds"), mode.name());
            }
        } finally {
            global.set(null, previous);
        }
    }
}
