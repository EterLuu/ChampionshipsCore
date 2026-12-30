package ink.ziip.championshipscore.spi.game;

public interface CustomAdmissionRules {

    default boolean hasDailyCapacity() {
        return true;
    }
}
