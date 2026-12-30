package ink.ziip.championshipscore.games.iamnotarobot.model;

public enum SliderStationId {
    A,
    B,
    C,
    D;

    public SliderStationId partner() {
        return switch (this) {
            case A -> C;
            case C -> A;
            case B -> D;
            case D -> B;
        };
    }
}
