package ink.ziip.championshipscore.games.prepare.gui;

import ink.ziip.championshipscore.core.config.message.GuiConfig;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Values are bound to the editor's typed config, never the live map or a global default. */
record StudioSetting(
        String key,
        String name,
        Supplier<String> current,
        Consumer<String> write,
        List<String> choices,
        int step,
        int min,
        int max,
        Runnable reset) {
    static StudioSetting number(
            String key,
            String name,
            Supplier<? extends Number> read,
            Consumer<Integer> write,
            int min,
            int max) {
        return integer(key, name, read, write, min, max, 1, null);
    }

    static StudioSetting integer(
            String key,
            String name,
            Supplier<? extends Number> read,
            Consumer<Integer> write,
            int min,
            int max,
            int step,
            Runnable reset) {
        return new StudioSetting(
                key,
                name,
                () -> String.valueOf(read.get()),
                s -> write.accept(Integer.valueOf(s)),
                List.of(),
                step,
                min,
                max,
                reset);
    }

    static StudioSetting choice(
            String key,
            String name,
            Supplier<String> read,
            Consumer<String> write,
            List<String> choices) {
        return new StudioSetting(key, name, read, write, choices, 0, 0, 0, null);
    }

    static StudioSetting toggle(
            String key, String name, Supplier<Boolean> read, Consumer<Boolean> write) {
        return choice(
                key,
                name,
                () -> read.get().toString(),
                value -> write.accept(Boolean.parseBoolean(value)),
                List.of("true", "false"));
    }

    boolean text() {
        return choices.isEmpty() && step == 0;
    }

    boolean decimal() {
        return key.equals("elimination-y");
    }

    String value() {
        var v = current.get();
        if ("true".equals(v)) return GuiConfig.text("map-editor.menus.step-list.labels.enabled");
        if ("false".equals(v)) return GuiConfig.text("map-editor.menus.step-list.labels.disabled");
        return v == null || "null".equals(v)
                ? GuiConfig.text("map-editor.menus.step-list.labels.unset")
                : v;
    }

    void adjust(boolean right) {
        String raw = current.get();
        int direction = right ? -1 : 1;
        if (!choices.isEmpty()) {
            write.accept(
                    choices.get(
                            Math.floorMod(
                                    choices.indexOf(java.util.Objects.toString(raw, ""))
                                            + direction,
                                    choices.size())));
        } else {
            double n = "null".equals(raw) ? 0 : Double.parseDouble(raw);
            exact(
                    decimal()
                            ? Double.toString(n + direction * step)
                            : Long.toString((long) n + direction * step));
        }
    }

    void exact(String input) {
        if (text()) write.accept(input);
        else if (decimal()) {
            double value = Double.parseDouble(input);
            if (!Double.isFinite(value)) throw new NumberFormatException();
            write.accept(Double.toString(Math.clamp(value, min, max)));
        } else write.accept(Integer.toString(Math.clamp(Long.parseLong(input), min, max)));
    }
}
