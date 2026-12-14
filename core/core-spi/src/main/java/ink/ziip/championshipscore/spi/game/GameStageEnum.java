package ink.ziip.championshipscore.spi.game;

public enum GameStageEnum {
    WAITING,
    LOADING,
    PREPARATION,
    COUNTDOWN,
    PROGRESS,
    STOPPING,
    END;

    public boolean allows(GameStageEnum to) {
        if (this == to) return true;
        return switch (this) {
            case WAITING ->
                    to == GameStageEnum.END
                            || to == GameStageEnum.LOADING
                            || to == GameStageEnum.PREPARATION;
            case LOADING ->
                    to == GameStageEnum.PREPARATION
                            || to == GameStageEnum.END
                            || to == GameStageEnum.WAITING;
            case PREPARATION -> to == GameStageEnum.COUNTDOWN || to == GameStageEnum.END;
            case COUNTDOWN ->
                    to == GameStageEnum.STOPPING
                            || to == GameStageEnum.PROGRESS
                            || to == GameStageEnum.END;
            case PROGRESS ->
                    to == GameStageEnum.COUNTDOWN
                            || to == GameStageEnum.STOPPING
                            || to == GameStageEnum.END;
            case STOPPING -> to == GameStageEnum.COUNTDOWN || to == GameStageEnum.END;
            case END -> to == GameStageEnum.LOADING || to == GameStageEnum.WAITING;
        };
    }

    @Override
    public String toString() {
        var label = GameLabels.PROVIDER.stage(this);
        return label == null ? name() : label;
    }
}
