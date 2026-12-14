package ink.ziip.championshipscore.games.sulfursoccer.model;

public enum SulfurSoccerSide {
    RIGHT,
    LEFT;

    public SulfurSoccerSide opposite() {
        return this == RIGHT ? LEFT : RIGHT;
    }
}
