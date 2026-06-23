package dev.referralsplus.api;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import dev.referralsplus.config.ReferralsPlusConfig;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import dev.referralsplus.data.ReferralBaselinePayload;
import org.bukkit.plugin.java.JavaPlugin;

public final class SqwareInternalApiClient {
    private static final String WEBSITE_CODE_PATH = "/api/internal/account/website-code";
    private static final String LINK_MINECRAFT_PATH = "/api/internal/account/link-minecraft";
    private static final String REFERRAL_BASELINE_PATH = "/api/internal/account/referral-baseline";

    private final JavaPlugin plugin;
    private final ReferralsPlusConfig config;
    private final Gson gson = new Gson();

    public SqwareInternalApiClient(JavaPlugin plugin, ReferralsPlusConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    public SqwareApiResult resolveWebsiteCode(String code) {
        return get(WEBSITE_CODE_PATH + "?code=" + encode(code));
    }

    public SqwareApiResult linkMinecraft(String websiteCode, String minecraftName) {
        String body = gson.toJson(Map.of(
                "websiteCode", websiteCode,
                "minecraftName", minecraftName
        ));
        return post(LINK_MINECRAFT_PATH, body);
    }

    public SqwareApiResult sendReferralBaseline(ReferralBaselinePayload payload) {
        String body = gson.toJson(Map.of(
                "referrerUuid", payload.referrerUuid().toString(),
                "referrerName", payload.referrerName(),
                "referredUuid", payload.referredUuid().toString(),
                "referredName", payload.referredName(),
                "activeMs", payload.activeMs(),
                "referredAt", payload.referredAt(),
                "source", payload.source()
        ));
        return post(REFERRAL_BASELINE_PATH, body, true);
    }

    private SqwareApiResult get(String pathAndQuery) {
        try {
            HttpRequest.Builder request = baseRequest(pathAndQuery).GET();
            return send(request);
        } catch (IllegalArgumentException e) {
            return new SqwareApiResult(SqwareApiStatus.MISCONFIGURED, 0, null, "", e.getMessage());
        }
    }

    private SqwareApiResult post(String path, String body) {
        return post(path, body, false);
    }

    private SqwareApiResult post(String path, String body, boolean okOnlyResponse) {
        try {
            HttpRequest.Builder request = baseRequest(path)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            return send(request, okOnlyResponse);
        } catch (IllegalArgumentException e) {
            return new SqwareApiResult(SqwareApiStatus.MISCONFIGURED, 0, null, "", e.getMessage());
        }
    }

    private HttpRequest.Builder baseRequest(String pathAndQuery) {
        validateSettings();
        return HttpRequest.newBuilder(URI.create(config.internalApiBaseUrl() + pathAndQuery))
                .timeout(Duration.ofMillis(config.internalApiTimeoutMillis()))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + config.internalApiKey());
    }

    private SqwareApiResult send(HttpRequest.Builder request) {
        return send(request, false);
    }

    private SqwareApiResult send(HttpRequest.Builder request, boolean okOnlyResponse) {
        if (!config.internalApiEnabled()) {
            return new SqwareApiResult(SqwareApiStatus.MISCONFIGURED, 0, null, "", "Internal API disabled.");
        }

        int attempts = config.internalApiMaxRetries() + 1;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofMillis(config.internalApiTimeoutMillis()))
                        .build();
                HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                SqwareApiResult result = okOnlyResponse
                        ? parseOkResponse(response.statusCode(), response.body())
                        : parse(response.statusCode(), response.body());
                if (attempt < attempts && retryable(result.httpStatus())) {
                    continue;
                }
                return result;
            } catch (IllegalArgumentException e) {
                return new SqwareApiResult(SqwareApiStatus.MISCONFIGURED, 0, null, "", e.getMessage());
            } catch (IOException e) {
                if (attempt < attempts) {
                    continue;
                }
                return new SqwareApiResult(SqwareApiStatus.UNAVAILABLE, 0, null, "", e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new SqwareApiResult(SqwareApiStatus.UNAVAILABLE, 0, null, "", e.getMessage());
            }
        }
        return new SqwareApiResult(SqwareApiStatus.UNAVAILABLE, 0, null, "", "No API response.");
    }

    private SqwareApiResult parseOkResponse(int statusCode, String body) {
        if (statusCode == 401 || statusCode == 403) {
            return new SqwareApiResult(SqwareApiStatus.UNAUTHORIZED, statusCode, null, body, "Unauthorized.");
        }
        if (statusCode >= 500) {
            return new SqwareApiResult(SqwareApiStatus.UNAVAILABLE, statusCode, null, body, "Backend unavailable.");
        }
        if (statusCode < 200 || statusCode >= 300) {
            return new SqwareApiResult(SqwareApiStatus.ERROR, statusCode, null, body, "Unexpected API status.");
        }
        try {
            JsonObject root = JsonParser.parseString(body == null || body.isBlank() ? "{}" : body).getAsJsonObject();
            if (root.has("ok") && root.get("ok").getAsBoolean()) {
                return new SqwareApiResult(SqwareApiStatus.SUCCESS, statusCode, null, body, "");
            }
            return new SqwareApiResult(SqwareApiStatus.ERROR, statusCode, null, body, "Response ok was not true.");
        } catch (IllegalStateException | JsonSyntaxException e) {
            plugin.getLogger().warning("Could not parse Sqware baseline API response: " + e.getMessage());
            return new SqwareApiResult(SqwareApiStatus.ERROR, statusCode, null, body, "Invalid JSON response.");
        }
    }

    private SqwareApiResult parse(int statusCode, String body) {
        if (statusCode == 401 || statusCode == 403) {
            return new SqwareApiResult(SqwareApiStatus.UNAUTHORIZED, statusCode, null, body, "Unauthorized.");
        }
        if (statusCode == 404) {
            return new SqwareApiResult(SqwareApiStatus.NOT_FOUND, statusCode, null, body, "Not found.");
        }
        if (statusCode >= 500) {
            return new SqwareApiResult(SqwareApiStatus.UNAVAILABLE, statusCode, null, body, "Backend unavailable.");
        }
        if (statusCode < 200 || statusCode >= 300) {
            return new SqwareApiResult(SqwareApiStatus.ERROR, statusCode, null, body, "Unexpected API status.");
        }

        try {
            JsonObject root = JsonParser.parseString(body == null || body.isBlank() ? "{}" : body).getAsJsonObject();
            if (!root.has("account") || root.get("account").isJsonNull()) {
                return new SqwareApiResult(SqwareApiStatus.NOT_FOUND, statusCode, null, body, "Account not found.");
            }
            SqwareAccountResponse response = gson.fromJson(root, SqwareAccountResponse.class);
            if (response == null || response.account() == null) {
                return new SqwareApiResult(SqwareApiStatus.NOT_FOUND, statusCode, null, body, "Account not found.");
            }
            return new SqwareApiResult(SqwareApiStatus.SUCCESS, statusCode, response, body, "");
        } catch (IllegalStateException | JsonSyntaxException e) {
            plugin.getLogger().warning("Could not parse Sqware internal API response: " + e.getMessage());
            return new SqwareApiResult(SqwareApiStatus.ERROR, statusCode, null, body, "Invalid JSON response.");
        }
    }

    private void validateSettings() {
        if (config.internalApiKey().isBlank()) {
            throw new IllegalArgumentException("internal-api.internal-api-key is blank.");
        }
        URI uri = URI.create(config.internalApiBaseUrl());
        if (config.internalApiStrictLocalhostOnly() && !localHost(uri.getHost())) {
            throw new IllegalArgumentException("strict-localhost-only is enabled but base-url is not localhost.");
        }
    }

    private boolean retryable(int statusCode) {
        return statusCode == 0 || statusCode == 502 || statusCode == 503 || statusCode == 504;
    }

    private boolean localHost(String host) {
        return host != null && (host.equalsIgnoreCase("localhost")
                || host.equals("127.0.0.1")
                || host.equals("::1")
                || host.equals("[::1]"));
    }

    private String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
