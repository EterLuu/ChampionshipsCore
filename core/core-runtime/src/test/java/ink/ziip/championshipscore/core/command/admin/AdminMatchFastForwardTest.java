package ink.ziip.championshipscore.core.command.admin;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class AdminMatchFastForwardTest {
    @Test
    void requiresExactConfirmationAndNonnegativeSeconds() {
        for (String cmd :
                new String[] {
                    "end-round",
                    "end-round yes",
                    "timer set -1",
                    "timer set 99999999999",
                    "skip-intro now"
                }) assertNull(AdminMatchSubCommand.parse(cmd.split(" ")));
        for (String cmd :
                new String[] {
                    "end-round --confirm",
                    "skip-intro",
                    "skip-countdown",
                    "timer set 0",
                    "timer set 10"
                }) assertNotNull(AdminMatchSubCommand.parse(cmd.split(" ")));
    }
}
