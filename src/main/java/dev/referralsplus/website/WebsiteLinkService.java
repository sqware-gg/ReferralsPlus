package dev.referralsplus.website;

import dev.referralsplus.api.SqwareAccount;
import dev.referralsplus.api.SqwareApiResult;
import dev.referralsplus.api.SqwareApiStatus;
import dev.referralsplus.api.SqwareInternalApiClient;
import dev.referralsplus.config.ReferralsPlusConfig;
import dev.referralsplus.data.ReferralStore;
import dev.referralsplus.referral.ReferralService;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class WebsiteLinkService {
    private final JavaPlugin plugin;
    private final ReferralsPlusConfig config;
    private final ReferralStore store;
    private final ReferralService messages;
    private final SqwareInternalApiClient apiClient;

    public WebsiteLinkService(JavaPlugin plugin, ReferralsPlusConfig config, ReferralStore store,
                              ReferralService messages, SqwareInternalApiClient apiClient) {
        this.plugin = plugin;
        this.config = config;
        this.store = store;
        this.messages = messages;
        this.apiClient = apiClient;
    }

    public void submit(Player player, String rawCode) {
        if (!config.internalApiEnabled()) {
            messages.send(player, "website-disabled", Map.of());
            return;
        }

        String code = normalizeCode(rawCode);
        if (!validInput(player, code)) {
            return;
        }

        try {
            store.ensurePlayer(player);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not load referral profile before website link for "
                    + player.getName() + ": " + e.getMessage());
            messages.send(player, "database-error", Map.of());
            return;
        }

        messages.send(player, "website-submitting", Map.of());
        UUID playerUuid = player.getUniqueId();
        String playerName = player.getName();

        Bukkit.getScheduler().runTaskAsynchronously(plugin,
                () -> submitAsync(playerUuid, playerName, code));
    }

    private void submitAsync(UUID playerUuid, String playerName, String code) {
        long requestedAt = System.currentTimeMillis();
        SqwareApiResult result = apiClient.linkMinecraft(code, playerName);
        String status = result.accountSuccess() ? "linked" : result.status().name().toLowerCase(Locale.ROOT);
        recordAttempt(playerUuid, playerName, code, requestedAt, status, result.httpStatus(), result.rawBody());
        SqwareApiResult finalResult = result;

        Bukkit.getScheduler().runTask(plugin, () -> complete(playerUuid, playerName, code, requestedAt, finalResult));
    }

    private void complete(UUID playerUuid, String playerName, String code, long requestedAt, SqwareApiResult result) {
        Player player = Bukkit.getPlayer(playerUuid);
        if (result.accountSuccess()) {
            SqwareAccount account = result.response().account();
            try {
                store.saveAccountLink(playerUuid, playerName, account.id(), account.username(), account.websiteCode(),
                        account.referralCode(), requestedAt, result.rawBody());
            } catch (SQLException e) {
                plugin.getLogger().warning("Could not save website account link for " + playerName + ": "
                        + e.getMessage());
                if (player != null && player.isOnline()) {
                    messages.send(player, "database-error", Map.of());
                }
                return;
            }
            if (player != null && player.isOnline()) {
                messages.send(player, "website-success", Map.of(
                        "username", account.username(),
                        "website_code", code,
                        "referral_code", account.referralCode()
                ));
            }
            return;
        }

        if (player == null || !player.isOnline()) {
            return;
        }
        switch (result.status()) {
            case NOT_FOUND -> messages.send(player, "website-failed", Map.of());
            case UNAUTHORIZED, MISCONFIGURED -> messages.send(player, "website-not-configured", Map.of());
            case UNAVAILABLE, ERROR -> messages.send(player, "website-api-error", Map.of());
            case SUCCESS -> messages.send(player, "website-api-error", Map.of());
        }
    }

    private boolean validInput(Player player, String code) {
        if (!matches(config.minecraftNamePattern(), player.getName())) {
            messages.send(player, "website-not-configured", Map.of());
            plugin.getLogger().warning("Player name failed configured minecraft-name-pattern: " + player.getName());
            return false;
        }
        if (!matches(config.websiteCodePattern(), code)) {
            messages.send(player, "website-invalid-code", Map.of());
            return false;
        }
        return true;
    }

    private boolean matches(String pattern, String value) {
        try {
            return Pattern.compile(pattern).matcher(value == null ? "" : value).matches();
        } catch (PatternSyntaxException e) {
            plugin.getLogger().warning("Invalid internal API validation pattern: " + e.getMessage());
            return false;
        }
    }

    private void recordAttempt(UUID playerUuid, String playerName, String code, long requestedAt, String status,
                               Integer httpStatus, String responseBody) {
        try {
            store.recordWebsiteLinkAttempt(playerUuid, playerName, code, requestedAt, status, httpStatus, responseBody);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not record website link attempt for " + playerName + ": "
                    + e.getMessage());
        }
    }

    private String normalizeCode(String rawCode) {
        return rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
    }
}
