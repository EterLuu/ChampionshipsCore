package ink.ziip.championshipscore.core.game.framework;

public interface MechanicTrait<P extends Enum<P>> {
    default void onAttach(PhaseGraph<P> graph) {}

    default void onPhaseEnter(P phase) {}

    default void onPhaseExit(P phase) {}

    default void onReset() {}

    default void onDispose() {}
}
