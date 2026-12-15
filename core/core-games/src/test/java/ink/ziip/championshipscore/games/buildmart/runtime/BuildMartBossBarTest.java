package ink.ziip.championshipscore.games.buildmart.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.BuildMartMessages;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprint;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

@ExtendWith(ConfigurationStateExtension.class)
class BuildMartBossBarTest {
    @Test
    void actualRoundAndGoldenWindowTitlesBothUseMinutesWithoutDuplicatingUnits() throws Exception {
        var document =
                YamlConfiguration.loadConfiguration(
                        new InputStreamReader(
                                getClass().getResourceAsStream("/message.yml"),
                                StandardCharsets.UTF_8));
        BuildMartMessages.BUILD_MART_BOSSBAR_TITLE = document.getString("buildmart.bossbar.title");
        BuildMartMessages.BUILD_MART_BOSSBAR_GOLDEN_NONE =
                document.getString("buildmart.bossbar.golden-none");
        BuildMartMessages.BUILD_MART_BOSSBAR_GOLDEN_ACTIVE =
                document.getString("buildmart.bossbar.golden-active");
        var config = new BuildMartConfig(allocate(TestPlugin.class), "test");
        config.setTimer(900);
        config.setGoldenRefreshSeconds(180);
        var area = InstanceFixture.isolated(BuildMartSession.class);
        InstanceFixture.configure(area, config);
        ink.ziip.championshipscore.core.game.instance.InstanceFixture.remaining(area.slot(), 700);
        var blueprint = allocate(BuildMartBlueprint.class);
        set(blueprint, "displayName", "桥");
        set(area, "currentGolden", blueprint);
        var title = BuildMartSession.class.getDeclaredMethod("bossBarTitle");
        title.setAccessible(true);
        assertEquals(
                "&#fff566匹配赛建 &#bababa•&#ededed 剩余 &#ff6b2611分40秒 &#bababa•&#ededed"
                        + " &#ffd866黄金：&#ededed桥 &#bababa（2分40秒）",
                title.invoke(area));
        ink.ziip.championshipscore.core.game.instance.InstanceFixture.remaining(area.slot(), 60);
        assertEquals(
                "&#fff566匹配赛建 &#bababa•&#ededed 剩余 &#ff6b2660秒 &#bababa•&#ededed"
                        + " &#ffd866黄金：&#ededed桥 &#bababa（60秒）",
                title.invoke(area));
        set(area, "currentGolden", null);
        assertEquals(
                "&#fff566匹配赛建 &#bababa•&#ededed 剩余 &#ff6b2660秒 &#bababa•&#ededed"
                        + " &#696969黄金：&#ededed无",
                title.invoke(area));
    }
}
