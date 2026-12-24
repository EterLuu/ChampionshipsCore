package ink.ziip.championshipscore.core.event;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import ink.ziip.championshipscore.auth.SignedRequests;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

/** Tournament requests always target the configured cc-web host. */
public final class WebEventApiClient implements AutoCloseable {
    private static final String IMPORT_PREFIX = "/api/internal/championships/team-import/";
    private static final String RESULTS_PATH = "/api/internal/championships/results";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{40,80}");
    private final URI baseUri;
    private final Duration requestTimeout;
    private final HttpClient client;
    private final SignedRequests requests;
    private final Gson gson = new Gson();

    public WebEventApiClient(
            @NotNull String baseUrl,
            boolean allowInsecurePrivateHttp,
            long connectTimeoutSeconds,
            long requestTimeoutSeconds) {
        this(
                baseUrl,
                "",
                "",
                allowInsecurePrivateHttp,
                connectTimeoutSeconds,
                requestTimeoutSeconds);
    }

    public WebEventApiClient(
            @NotNull String baseUrl,
            @NotNull String keyId,
            @NotNull String secret,
            boolean allowInsecurePrivateHttp,
            long connectTimeoutSeconds,
            long requestTimeoutSeconds) {
        this.baseUri = SignedRequests.baseUri(baseUrl, allowInsecurePrivateHttp);
        requestTimeout = Duration.ofSeconds(Math.max(1, requestTimeoutSeconds));
        this.requests =
                keyId == null
                                || keyId.isBlank()
                                || secret == null
                                || secret.getBytes(StandardCharsets.UTF_8).length < 32
                        ? null
                        : new SignedRequests(keyId, secret);
        client =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(Math.max(1, connectTimeoutSeconds)))
                        .build();
    }

    public boolean hasCredentials() {
        return requests != null;
    }

    /** Uploads an exported result file using the shared HMAC bridge contract. */
    public void submitResults(@NotNull Path exported) throws Exception {
        if (requests == null)
            throw new IllegalStateException("Event result upload credentials are not configured");
        String body = normalizeResultWireBody(Files.readString(exported, StandardCharsets.UTF_8));
        HttpRequest request = requests.post(baseUri.resolve(RESULTS_PATH), requestTimeout, body);
        HttpResponse<String> response =
                client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() == 409) throw new ResultsAlreadyPublished();
        requireSuccess(response, "Event results upload");
    }

    public @NotNull EventTeamImport fetchTeamImport(@NotNull String rawLinkOrToken)
            throws Exception {
        String token = importToken(rawLinkOrToken);
        URI target = baseUri.resolve(IMPORT_PREFIX + token);
        HttpRequest request =
                requests == null
                        ? HttpRequest.newBuilder(target)
                                .timeout(requestTimeout)
                                .header("Accept", "application/json")
                                .GET()
                                .build()
                        : requests.get(target, requestTimeout);
        return fetch(request);
    }

    public @NotNull EventTeamImport fetchEventRoster(@NotNull String eventId) throws Exception {
        if (eventId.length() != 36
                || !UUID.fromString(eventId).toString().equalsIgnoreCase(eventId))
            throw new IllegalArgumentException("Invalid event UUID");
        if (requests == null)
            throw new IllegalStateException("Event roster credentials are not configured");
        URI target = baseUri.resolve("/api/internal/championships/events/" + eventId + "/roster");
        EventTeamImport roster = fetch(requests.get(target, requestTimeout));
        if (!eventId.equalsIgnoreCase(roster.event().id()))
            throw new IllegalStateException("Event roster response belongs to a different event");
        return roster;
    }

    private EventTeamImport fetch(HttpRequest request) throws Exception {
        HttpResponse<String> response =
                client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        requireSuccess(response, "Team import");
        try {
            EventTeamImport imported = gson.fromJson(response.body(), EventTeamImport.class);
            if (imported == null
                    || imported.event() == null
                    || imported.teams() == null
                    || imported.teams().isEmpty()
                    || imported.event().id() == null
                    || imported.event().id().isBlank()
                    || imported.event().id().length() > 64
                    || imported.event().slug() == null
                    || imported.event().title() == null
                    || imported.event().title().length() > 255
                    || imported.event().games() == null
                    || imported.event().games().isEmpty()
                    || imported.event().roundMultipliers() == null)
                throw new IllegalStateException("Team import response is incomplete");
            return imported;
        } catch (JsonParseException failure) {
            throw new IllegalStateException("Team import response is invalid JSON", failure);
        }
    }

    private static String importToken(String input) {
        if (TOKEN.matcher(input).matches()) return input;
        URI link;
        try {
            link = URI.create(input);
        } catch (IllegalArgumentException invalid) {
            // URI exceptions include the original input, which may contain a bearer token.
            throw new IllegalArgumentException("Invalid team import link");
        }
        if (!("http".equalsIgnoreCase(link.getScheme())
                        || "https".equalsIgnoreCase(link.getScheme()))
                || link.getHost() == null
                || link.getRawUserInfo() != null
                || link.getPort() > 65535
                || link.getRawQuery() != null
                || link.getRawFragment() != null
                || !link.getRawPath().startsWith(IMPORT_PREFIX))
            throw new IllegalArgumentException("Invalid team import link");
        String token = link.getRawPath().substring(IMPORT_PREFIX.length());
        if (!TOKEN.matcher(token).matches())
            throw new IllegalArgumentException("Import link token is invalid");
        return token;
    }

    private static void requireSuccess(HttpResponse<String> response, String operation) {
        if (response.statusCode() < 200 || response.statusCode() >= 300)
            throw new IllegalStateException(
                    operation + " API returned HTTP " + response.statusCode());
    }

    /** Normalizes per-score game keys only; top-level fields such as {@code games} pass through. */
    static String normalizeResultWireBody(String raw) {
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
        for (String collection : new String[] {"teams", "players"}) {
            JsonArray rows = root.getAsJsonArray(collection);
            if (rows == null) continue;
            for (JsonElement row : rows) {
                JsonArray scores = row.getAsJsonObject().getAsJsonArray("gameScores");
                if (scores == null) continue;
                for (JsonElement score : scores) {
                    JsonObject value = score.getAsJsonObject();
                    JsonElement key = value.get("gameKey");
                    if (key != null && key.isJsonPrimitive()) {
                        GameTypeEnum game = GameTypeEnum.fromCommand(key.getAsString());
                        if (game != null) value.addProperty("gameKey", game.name());
                    }
                    // Version selection is owned by cc-web's event catalog.
                    value.remove("variantKey");
                }
            }
        }
        return new Gson().toJson(root);
    }

    @Override
    public void close() {
        client.shutdownNow();
    }

    public static final class ResultsAlreadyPublished extends IllegalStateException {
        ResultsAlreadyPublished() {
            super("HTTP 409: results already published on cc-web. Retrying will not change them.");
        }
    }
}
