package ink.ziip.championshipscore.api.game.spi;

public interface CustomAdmissionRules {

    default void validateStartTarget() {}

    default boolean hasDailyCapacity() {
        return true;
    }
}
