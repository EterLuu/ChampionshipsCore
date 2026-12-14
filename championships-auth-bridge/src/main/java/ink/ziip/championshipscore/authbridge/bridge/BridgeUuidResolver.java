package ink.ziip.championshipscore.authbridge.bridge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ink.ziip.championshipscore.auth.AuthIdentity;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

/** Resolves the UUID source explicitly declared by cc-web for a Bridge payload. */
public final class BridgeUuidResolver implements AutoCloseable {
    // Keep the complete endpoint out of the constant pool scanned by authlib-injector.
    static String profileBaseUrl(String configured) {
        if (configured == null || configured.isBlank()) {
            return "https://"
                    + String.join(".", "api", "mojang", "com")
                    + "/users/profiles/minecraft/";
        }
        URI uri = URI.create(configured.trim());
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Invalid mojang-profile-base-url");
        }
        String base = uri.toString();
        return base.endsWith("/") ? base : base + "/";
    }

    private static final int MAX_RESPONSE_BYTES = 16 * 1024;

    private final HttpClient client;
    private final Duration requestTimeout;
    private final String mojangProfileBaseUrl;
    private final ObjectMapper mapper;

    public BridgeUuidResolver(Duration connectTimeout, Duration requestTimeout) {
        this(connectTimeout, requestTimeout, null);
    }

    public BridgeUuidResolver(
            Duration connectTimeout, Duration requestTimeout, String mojangProfileBaseUrl) {
        this.mojangProfileBaseUrl = profileBaseUrl(mojangProfileBaseUrl);
        this.client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        this.requestTimeout = requestTimeout;
        this.mapper = new ObjectMapper();
    }

    public UUID resolve(String username, String source, String suppliedUuid) {
        requireUsername(username);
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException(
                    "Bridge response omitted uuidSource for " + username);
        }
        return switch (source.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "UUID" -> parseUuid(suppliedUuid, "minecraftUuid");
            case "OFFLINE" -> offlineUuid(username);
            case "ONLINE" -> resolveMojang(username);
            default -> throw new IllegalArgumentException("Unsupported uuidSource: " + source);
        };
    }

    static UUID offlineUuid(String username) {
        return AuthIdentity.offlineUuid(username);
    }

    static UUID parseUuid(String value, String field) {
        return AuthIdentity.parseUuid(value, field);
    }

    private UUID resolveMojang(String username) {
        final HttpResponse<InputStream> response;
        try {
            HttpRequest request =
                    HttpRequest.newBuilder(URI.create(mojangProfileBaseUrl + username))
                            .timeout(requestTimeout)
                            .header("Accept", "application/json")
                            .GET()
                            .build();
            response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Mojang profile lookup was interrupted", exception);
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Mojang profile lookup is unavailable", exception);
        }
        if (response.statusCode() == 204 || response.statusCode() == 404) {
            closeQuietly(response.body());
            throw new IllegalArgumentException("Mojang profile not found for " + username);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            closeQuietly(response.body());
            throw new IllegalStateException(
                    "Mojang profile returned HTTP " + response.statusCode());
        }
        final byte[] body;
        try (InputStream input = response.body()) {
            body = input.readNBytes(MAX_RESPONSE_BYTES + 1);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to read Mojang profile response", exception);
        }
        if (body.length > MAX_RESPONSE_BYTES)
            throw new IllegalArgumentException("Mojang profile response is too large");
        try {
            JsonNode profile = mapper.readTree(body);
            String name = profile.path("name").asText("");
            String id = profile.path("id").asText("");
            if (!username.equalsIgnoreCase(name))
                throw new IllegalArgumentException("Mojang returned a different player name");
            return parseUuid(id, "Mojang profile id");
        } catch (IOException | RuntimeException exception) {
            if (exception instanceof IllegalArgumentException illegal) throw illegal;
            throw new IllegalArgumentException("Invalid Mojang profile response", exception);
        }
    }

    private static void requireUsername(String username) {
        AuthIdentity.requireUsername(username);
    }

    private static void closeQuietly(InputStream input) {
        if (input == null) return;
        try {
            input.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
