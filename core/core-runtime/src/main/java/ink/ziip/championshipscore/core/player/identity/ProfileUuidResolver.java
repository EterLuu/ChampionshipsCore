package ink.ziip.championshipscore.core.player.identity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * Resolves the standard Yggdrasil/Mojang name-profile response without creating a login session.
 */
public final class ProfileUuidResolver implements AutoCloseable {
    private static final int MAX_RESPONSE_BYTES = 16 * 1024;

    private final HttpClient client;
    private final Duration requestTimeout;

    public ProfileUuidResolver(Duration connectTimeout, Duration requestTimeout) {
        this.client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        this.requestTimeout = requestTimeout;
    }

    public @NotNull UUID resolve(@NotNull String baseUrl, @NotNull String username)
            throws PlayerUuidLookupException {
        if (!username.matches("[A-Za-z0-9_]{3,16}")) {
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.INVALID_USERNAME,
                    "Invalid Minecraft username: " + username);
        }
        final URI base;
        try {
            base = validatedBaseUri(baseUrl);
        } catch (RuntimeException exception) {
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.CONFIGURATION,
                    "Invalid profile API base URL",
                    exception);
        }
        HttpRequest request =
                HttpRequest.newBuilder(URI.create(base + "/users/profiles/minecraft/" + username))
                        .timeout(requestTimeout)
                        .header("Accept", "application/json")
                        .GET()
                        .build();
        final HttpResponse<InputStream> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.SERVICE_UNAVAILABLE,
                    "Profile API request was interrupted",
                    exception);
        } catch (IOException exception) {
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.SERVICE_UNAVAILABLE,
                    "Profile API is unavailable",
                    exception);
        }
        if (response.statusCode() == 204 || response.statusCode() == 404) {
            closeQuietly(response.body());
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.PLAYER_NOT_FOUND,
                    "Profile API has no player named " + username);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            closeQuietly(response.body());
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.SERVICE_UNAVAILABLE,
                    "Profile API returned HTTP " + response.statusCode());
        }
        final byte[] body;
        try (InputStream input = response.body()) {
            body = input.readNBytes(MAX_RESPONSE_BYTES + 1);
        } catch (IOException exception) {
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.SERVICE_UNAVAILABLE,
                    "Unable to read profile API response",
                    exception);
        }
        if (body.length > MAX_RESPONSE_BYTES) {
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.INVALID_RESPONSE,
                    "Profile API response is too large");
        }
        String json = new String(body, StandardCharsets.UTF_8);
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = JsonParser.parseReader(reader);
            if (!root.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT)
                throw new IllegalArgumentException("Expected one profile object");
            var profile = root.getAsJsonObject();
            String name = requiredString(profile, "name");
            if (!name.matches("[A-Za-z0-9_]{3,16}") || !username.equalsIgnoreCase(name))
                throw new IllegalArgumentException("Profile API returned a different player name");
            return parseUuid(requiredString(profile, "id"));
        } catch (JsonParseException | IllegalArgumentException | IOException exception) {
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.INVALID_RESPONSE,
                    "Invalid profile API response",
                    exception);
        }
    }

    private static String requiredString(JsonObject profile, String key) {
        var value = profile.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Expected profile string: " + key);
        return value.getAsString();
    }

    private static void closeQuietly(InputStream input) {
        if (input == null) return;
        try {
            input.close();
        } catch (IOException ignored) {
        }
    }

    static @NotNull UUID parseUuid(@NotNull String value) {
        if (value.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
            return UUID.fromString(value);
        if (!value.matches("[0-9a-fA-F]{32}"))
            throw new IllegalArgumentException("Invalid profile UUID");
        return UUID.fromString(
                value.substring(0, 8)
                        + "-"
                        + value.substring(8, 12)
                        + "-"
                        + value.substring(12, 16)
                        + "-"
                        + value.substring(16, 20)
                        + "-"
                        + value.substring(20));
    }

    /**
     * A PROFILE_UUID endpoint must be a plain HTTP(S) Yggdrasil/Mojang-compatible base URL. Queries
     * and fragments are rejected because Core appends the standard name-profile path.
     */
    static void validateBaseUrl(String baseUrl) {
        validatedBaseUri(baseUrl);
    }

    private static @NotNull URI validatedBaseUri(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank())
            throw new IllegalArgumentException("Profile API URL is blank");
        String normalized =
                baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        URI base = URI.create(normalized);
        if (!"http".equalsIgnoreCase(base.getScheme())
                && !"https".equalsIgnoreCase(base.getScheme())) {
            throw new IllegalArgumentException("Profile API URL must use HTTP or HTTPS");
        }
        if (base.getHost() == null || base.getHost().isBlank()) {
            throw new IllegalArgumentException("Profile API URL must include a host");
        }
        if (base.getRawQuery() != null || base.getRawFragment() != null) {
            throw new IllegalArgumentException(
                    "Profile API URL must not include a query or fragment");
        }
        return base;
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
