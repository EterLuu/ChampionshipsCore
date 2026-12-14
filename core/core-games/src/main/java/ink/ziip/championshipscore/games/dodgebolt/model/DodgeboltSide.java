package ink.ziip.championshipscore.games.dodgebolt.model;

public enum DodgeboltSide {
    RIGHT,
    LEFT;

    public DodgeboltSide opposite() {
        return this == RIGHT ? LEFT : RIGHT;
    }
}
