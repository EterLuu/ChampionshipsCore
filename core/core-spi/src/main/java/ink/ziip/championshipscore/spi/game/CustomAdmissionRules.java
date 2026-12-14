package ink.ziip.championshipscore.spi.game;

public interface CustomAdmissionRules {

    default void validateStartTarget() {}

    default boolean hasDailyCapacity() {
        return true;
    }
}
