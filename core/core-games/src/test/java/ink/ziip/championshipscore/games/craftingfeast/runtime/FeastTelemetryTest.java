package ink.ziip.championshipscore.games.craftingfeast.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastGuest;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class FeastTelemetryTest {
    private static final FeastRequest BREAD =
            new FeastRequest("bread", "Bread", Material.BREAD, 2, 100);

    private final List<String> lines = new ArrayList<>();
    private int now;
    private final FeastTelemetry telemetry =
            new FeastTelemetry(
                    3,
                    () -> now,
                    (key, arguments) ->
                            lines.add(
                                    key.substring(key.lastIndexOf('.') + 1)
                                            + "|"
                                            + MessageConfig.logText(key, arguments)));

    private static FeastGuest guest(int ticket, boolean vip) {
        return new FeastGuest(ticket, BREAD, vip, null);
    }

    private static FeastDelivery.Order order(int number) {
        return new FeastDelivery.Order(number, BREAD);
    }

    @Test
    void aVisitIsWrittenOnceWithEveryTimestamp() {
        var visit = telemetry.admitted(guest(5, true));
        now = 12;
        telemetry.ordering(visit);
        now = 25;
        telemetry.seated(visit);
        now = 40;
        telemetry.finished(visit, FeastTelemetry.Visit.SERVED, 37, 190);
        telemetry.finished(visit, FeastTelemetry.Visit.OPEN, 37, 0);
        assertEquals(
                List.of(
                        "guest|顾客 餐厅=3 顾客=5 类型=VIP 订单=bread 数量=2 基础分=100 结果=SERVED"
                                + " 到店=0 点餐=12 入座=25 结束=40 剩余耐心=37 营业额=190"),
                lines);
    }

    @Test
    void aRaceOrderIsWrittenOnceWithItsPlace() {
        now = 30;
        telemetry.issued(order(1));
        now = 71;
        telemetry.delivered(2, 183);
        telemetry.missedDelivery();
        now = 140;
        telemetry.issued(order(2));
        now = 230;
        telemetry.missedDelivery();
        assertEquals(
                List.of(
                        "delivery|外卖 餐厅=3 单号=W1 订单=bread 数量=2 基础分=100 结果=SERVED 名次=2"
                                + " 开抢=30 结束=71 营业额=183",
                        "delivery|外卖 餐厅=3 单号=W2 订单=bread 数量=2 基础分=100 结果=LOST 名次=-"
                                + " 开抢=140 结束=230 营业额=0"),
                lines);
    }

    @Test
    void theSummaryReconcilesGuestsRevenueAndBookedPoints() {
        telemetry.turnedAway(1);
        telemetry.finished(
                telemetry.admitted(guest(1, false)), FeastTelemetry.Visit.SERVED, 10, 120);
        telemetry.finished(telemetry.admitted(guest(2, false)), FeastTelemetry.Visit.LOST, 0, 0);
        var open = telemetry.admitted(guest(3, false));
        telemetry.issued(order(1));
        telemetry.delivered(1, 80);

        telemetry.summary("T", 4, 3, 200, 30, 30);
        assertTrue(lines.getLast().endsWith("对账=MISMATCH"), "an unrecorded guest must show");
        telemetry.finished(open, FeastTelemetry.Visit.OPEN, 60, 0);
        telemetry.summary("T", 4, 3, 200, 30, 30);
        assertEquals(
                "summary|汇总 餐厅=3 队伍=T 在线=3/4 到店=3 未接待=1 完成=1 流失=1 受阻=0 未完=1"
                        + " 外卖完成=1 落空=0 首名=1 堂食营业额=120 外卖营业额=80"
                        + " 队伍得分=30.00 对账=OK",
                lines.getLast());
        telemetry.summary("T", 4, 3, 201, 30, 30);
        assertTrue(lines.getLast().endsWith("对账=MISMATCH"));
        telemetry.summary("T", 4, 3, 200, 30, 22.5);
        assertTrue(lines.getLast().endsWith("对账=MISMATCH"));
    }

    @Test
    void aFailingLogNeverReachesTheGame() {
        int[] calls = {0};
        var broken =
                new FeastTelemetry(
                        0,
                        () -> 0,
                        (key, arguments) -> {
                            calls[0]++;
                            throw new IllegalStateException("log is down");
                        });
        assertDoesNotThrow(
                () -> {
                    broken.turnedAway(1);
                    broken.turnedAway(1);
                    broken.summary("T", 1, 1, 0, 0, 0);
                });
        assertEquals(1, calls[0]);
    }
}
