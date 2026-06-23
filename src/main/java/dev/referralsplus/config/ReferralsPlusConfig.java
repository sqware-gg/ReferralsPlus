package dev.referralsplus.config;

import java.util.List;
import java.util.Locale;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class ReferralsPlusConfig {
    private final JavaPlugin plugin;
    private FileConfiguration config;

    public ReferralsPlusConfig(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        plugin.reloadConfig();
        config = plugin.getConfig();
    }

    public int codeLength() {
        return Math.max(4, Math.min(32, config.getInt("codes.length", 8)));
    }

    public String codeCharacters() {
        String characters = config.getString("codes.characters", "ABCDEFGHJKLMNPQRSTUVWXYZ23456789");
        characters = characters == null ? "" : characters.trim();
        return characters.length() < 8 ? "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" : characters;
    }

    public boolean caseSensitiveCodes() {
        return config.getBoolean("codes.case-sensitive", false);
    }

    public long acceptanceWindowMillis() {
        long minutes = Math.max(0L, config.getLong("acceptance.new-player-window-minutes", 1440L));
        return minutes * 60_000L;
    }

    public boolean blockSameAddress() {
        return config.getBoolean("acceptance.block-same-address", true);
    }

    public boolean rewardCommandsEnabled() {
        return config.getBoolean("rewards.enabled", false);
    }

    public List<String> refereeRewardCommands() {
        return List.copyOf(config.getStringList("rewards.referee-commands"));
    }

    public List<String> referrerRewardCommands() {
        return List.copyOf(config.getStringList("rewards.referrer-commands"));
    }

    public String databaseFileName() {
        String value = config.getString("database.file-name", "referrals.db");
        if (value == null || value.isBlank() || value.contains("/") || value.contains("\\")) {
            return "referrals.db";
        }
        return value;
    }

    public int busyTimeoutMillis() {
        return Math.max(1000, config.getInt("database.busy-timeout-millis", 5000));
    }

    public String synchronousMode() {
        String value = config.getString("database.synchronous", "FULL");
        value = value == null ? "FULL" : value.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "OFF", "NORMAL", "FULL", "EXTRA" -> value;
            default -> "FULL";
        };
    }

    public boolean internalApiEnabled() {
        return config.getBoolean("internal-api.enabled", true);
    }

    public String internalApiBaseUrl() {
        String value = config.getString("internal-api.base-url", "http://127.0.0.1:3010");
        if (value == null || value.isBlank()) {
            return "http://127.0.0.1:3010";
        }
        return value.trim().replaceAll("/+$", "");
    }

    public String internalApiKey() {
        String value = config.getString("internal-api.internal-api-key", "");
        if (value != null && !value.isBlank()) {
            return value.trim();
        }
        String environment = System.getenv("SQWARE_INTERNAL_API_KEY");
        return environment == null ? "" : environment.trim();
    }

    public int internalApiTimeoutMillis() {
        return Math.max(1000, Math.min(30000, config.getInt("internal-api.timeout-millis", 3000)));
    }

    public int internalApiMaxRetries() {
        return Math.max(0, Math.min(3, config.getInt("internal-api.max-retries", 1)));
    }

    public boolean internalApiStrictLocalhostOnly() {
        return config.getBoolean("internal-api.strict-localhost-only", false);
    }

    public String websiteCodePattern() {
        String value = config.getString("internal-api.website-code-pattern", "^WEB-[A-Z0-9]{8}$");
        return value == null || value.isBlank() ? "^WEB-[A-Z0-9]{8}$" : value;
    }

    public String referralCodePattern() {
        String value = config.getString("internal-api.referral-code-pattern", "^[A-Z0-9]{4,32}$");
        return value == null || value.isBlank() ? "^[A-Z0-9]{4,32}$" : value;
    }

    public String minecraftNamePattern() {
        String value = config.getString("internal-api.minecraft-name-pattern", "^[A-Za-z0-9_]{1,16}$");
        return value == null || value.isBlank() ? "^[A-Za-z0-9_]{1,16}$" : value;
    }

    public long baselineRetryIntervalTicks() {
        long seconds = Math.max(60L, Math.min(300L, config.getLong("internal-api.baseline-retry-interval-seconds", 120L)));
        return seconds * 20L;
    }

    public String prefix() {
        return message("prefix");
    }

    public String message(String key) {
        return config.getString("messages." + key, "");
    }
}
