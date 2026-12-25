package ink.ziip.championshipscore.protocol.codec;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ProtocolSupport {
    public static final int MAX_COLLECTION_SIZE = 16_384;

    static int checkedSize(int size) {
        if (size < 0 || size > MAX_COLLECTION_SIZE)
            throw new IllegalArgumentException("Invalid collection size " + size);
        return size;
    }

    private ProtocolSupport() {}

    public static <T> T required(T value, String name) {
        return Objects.requireNonNull(value, name);
    }

    public static String nonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value;
    }

    public static <T> List<T> immutableList(List<T> values, String name) {
        Objects.requireNonNull(values, name);
        if (values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(name + " must not contain null values");
        }
        return List.copyOf(values);
    }

    public static <T> List<List<T>> immutableNestedList(List<List<T>> values, String name) {
        Objects.requireNonNull(values, name);
        return values.stream().map(section -> immutableList(section, name + " section")).toList();
    }

    public static Map<String, String> immutableAttributes(Map<String, String> attributes) {
        Objects.requireNonNull(attributes, "attributes");
        checkedSize(attributes.size());
        LinkedHashMap<String, String> copy = new LinkedHashMap<>();
        attributes.forEach(
                (key, value) ->
                        copy.put(
                                nonBlank(key, "attribute key"),
                                required(value, "attribute value")));
        return Map.copyOf(copy);
    }
}
