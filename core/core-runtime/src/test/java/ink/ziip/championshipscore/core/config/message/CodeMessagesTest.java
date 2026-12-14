package ink.ziip.championshipscore.core.config.message;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

@ExtendWith(ConfigurationStateExtension.class)
class CodeMessagesTest {
    @Test
    void bossBarDurationTemplatesFollowReloadsAndDeletionRestoresBundledUnits() throws Exception {
        var config = config();
        var document = defaults();
        config.loadFromConfiguration(document);
        assertEquals("60秒", CoreMessages.bossBarTime(60));
        assertEquals("1分1秒", CoreMessages.bossBarTime(61));
        document.set("code-text.duration.seconds", "%seconds%s");
        document.set("code-text.duration.minutes-seconds", "%minutes%m %seconds%s");
        config.loadFromConfiguration(document);
        assertEquals("60s", CoreMessages.bossBarTime(60));
        assertEquals("1m 1s", CoreMessages.bossBarTime(61));
        document.set("code-text.duration", null);
        config.loadFromConfiguration(document);
        assertEquals("1分1秒", CoreMessages.bossBarTime(61));
    }

    private static final String KEY = "core-messages.format-admin-info-1";

    private static MessageConfig config() throws Exception {

        var plugin = allocate(TestPlugin.class);
        return new MessageConfig(plugin);
    }

    private static YamlConfiguration defaults() {
        return YamlConfiguration.loadConfiguration(
                new InputStreamReader(
                        CodeMessagesTest.class.getResourceAsStream("/message.yml"),
                        StandardCharsets.UTF_8));
    }

    @Test
    void defaultsAreAvailableBeforePluginBootstrapAndPreserveRawColours() {
        assertEquals(defaults().getString("code-text." + KEY), MessageConfig.codeText(KEY));
        assertEquals(
                defaults().getString("code-text." + KEY).replace("%arg1%", "hello"),
                MessageConfig.codeText(KEY, "hello"));
    }

    @Test
    void argumentsAreInsertedOnceWithoutInterpretingPlaceholderLikePlayerText() throws Exception {
        var config = config();
        var document = defaults();
        document.set("code-text." + KEY, "%arg2% %arg1% %arg2%");
        config.loadFromConfiguration(document);
        assertEquals("$1\\ %arg2% $1\\", MessageConfig.codeText(KEY, "%arg2%", "$1\\"));
        assertThrows(IllegalArgumentException.class, () -> MessageConfig.codeText(KEY, "only one"));
    }

    @Test
    void explicitEmptyTextIsPreservedAndMalformedReloadDoesNotPublishChanges() throws Exception {
        var config = config();
        var document = defaults();
        document.set("code-text." + KEY, "");
        config.loadFromConfiguration(document);
        assertEquals("", MessageConfig.codeText(KEY));
        document.set("code-text." + KEY, 123);
        assertThrows(IllegalArgumentException.class, () -> config.loadFromConfiguration(document));
        assertEquals("", MessageConfig.codeText(KEY));
        assertThrows(IllegalArgumentException.class, () -> MessageConfig.codeText("missing.key"));
    }

    @Test
    void nullArgumentsRetainJavaConcatenationBehaviour() throws Exception {
        var document = defaults();
        document.set("code-text." + KEY, "[%arg1%]");
        config().loadFromConfiguration(document);
        assertEquals("[null]", MessageConfig.codeText(KEY, (Object) null));
        Object noLabel =
                new Object() {
                    @Override
                    public String toString() {
                        return null;
                    }
                };
        assertEquals("[null]", MessageConfig.codeText(KEY, noLabel));
    }
}
