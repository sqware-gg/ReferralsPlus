package dev.referralsplus.referral;

import dev.referralsplus.config.ReferralsPlusConfig;
import dev.referralsplus.data.ReferralBaselinePayload;
import dev.referralsplus.data.ReferralPlayer;
import dev.referralsplus.data.ReferralRecord;
import dev.referralsplus.data.ReferralStore;
import dev.referralsplus.playtime.PlaytimeActiveTimeProvider;
import dev.referralsplus.util.Text;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class ReferralService {
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final JavaPlugin plugin;
    private final ReferralsPlusConfig config;
    private final ReferralStore store;
    private final PlaytimeActiveTimeProvider playtimeProvider;
    private final ReferralBaselineSyncService baselineSyncService;

    public ReferralService(JavaPlugin plugin, ReferralsPlusConfig config, ReferralStore store,
                           PlaytimeActiveTimeProvider playtimeProvider,
                           ReferralBaselineSyncService baselineSyncService) {
        this.plugin = plugin;
        this.config = config;
        this.store = store;
        this.playtimeProvider = playtimeProvider;
        this.baselineSyncService = baselineSyncService;
    }

    public ReferralsPlusConfig config() {
        return config;
    }

    public ReferralStore store() {
        return store;
    }

    public void register(Player player) {
        try {
            store.ensurePlayer(player);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not register referral profile for " + player.getName() + ": "
                    + e.getMessage());
        }
    }

    public void accept(Player player, String code) {
        String normalizedCode = normalizeReferralCode(code);
        if (!matches(config.referralCodePattern(), normalizedCode)) {
            send(player, "invalid-referral-format", Map.of());
            return;
        }

        long activeMs = playtimeProvider.activeMillis(player).orElse(-1L);
        if (activeMs < 0L) {
            send(player, "playtime-unavailable", Map.of());
            return;
        }

        ReferralAcceptResult result;
        try {
            result = store.accept(player, normalizedCode);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not accept referral for " + player.getName() + ": " + e.getMessage());
            send(player, "database-error", Map.of());
            return;
        }

        switch (result.status()) {
            case ACCEPTED -> accepted(player, result, activeMs);
            case INVALID_CODE -> send(player, "invalid-code", Map.of());
            case SELF_REFERRAL -> send(player, "self-referral", Map.of());
            case ALREADY_REFERRED -> send(player, "already-referred", Map.of());
            case NOT_NEW_PLAYER -> send(player, "not-new-player", Map.of(
                    "minutes", String.valueOf(config.acceptanceWindowMillis() / 60_000L)
            ));
            case SAME_ADDRESS -> send(player, "same-address", Map.of());
            case DATABASE_ERROR -> send(player, "database-error", Map.of());
        }
    }

    public void sendOwnInfo(Player player) {
        ReferralPlayer profile;
        try {
            profile = store.ensurePlayer(player);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not load referral profile for " + player.getName() + ": "
                    + e.getMessage());
            send(player, "database-error", Map.of());
            return;
        }
        sendProfile(player, profile, "your-info");
    }

    public void lookup(CommandSender sender, String query) {
        ReferralPlayer profile = findProfile(sender, query);
        if (profile == null) {
            return;
        }
        sendProfile(sender, profile, "lookup");
    }

    public void listReferrals(CommandSender sender, String query) {
        ReferralPlayer profile = findProfile(sender, query);
        if (profile == null) {
            return;
        }
        List<ReferralRecord> referrals;
        int count;
        try {
            referrals = store.referralsBy(profile.uuid(), 25);
            count = store.countReferrals(profile.uuid());
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not list referrals for " + profile.name() + ": " + e.getMessage());
            send(sender, "database-error", Map.of());
            return;
        }

        if (referrals.isEmpty()) {
            send(sender, "list-empty", Map.of("player", profile.name()));
            return;
        }
        send(sender, "list-header", Map.of(
                "player", profile.name(),
                "count", String.valueOf(count)
        ));
        for (ReferralRecord referral : referrals) {
            send(sender, "list-entry", Map.of(
                    "referred", referral.referredName(),
                    "code", referral.codeUsed(),
                "date", DATE_FORMAT.format(Instant.ofEpochMilli(referral.referredAtMillis()))
            ));
        }
    }

    public void send(CommandSender sender, String key, Map<String, String> placeholders) {
        String message = config.message(key);
        if (message == null || message.isBlank()) {
            return;
        }
        String rendered = Text.render(config.prefix() + message, placeholders);
        for (String line : rendered.split("\\R", -1)) {
            if (!line.isBlank()) {
                sender.sendMessage(Text.component(line));
            }
        }
    }

    private void accepted(Player player, ReferralAcceptResult result, long activeMs) {
        ReferralPlayer referred = result.referred();
        ReferralPlayer referrer = result.referrer();
        Map<String, String> placeholders = referralPlaceholders(referred, referrer);
        send(player, "accepted", placeholders);
        baselineSyncService.enqueueAndSync(new ReferralBaselinePayload(
                referrer.uuid(),
                referrer.name(),
                referred.uuid(),
                referred.name(),
                activeMs,
                result.existingReferral() == null ? System.currentTimeMillis() : result.existingReferral().referredAtMillis(),
                "minecraft",
                0,
                0L
        ));
        runRewardCommands(placeholders);

        Player onlineReferrer = Bukkit.getPlayer(referrer.uuid());
        if (onlineReferrer != null && onlineReferrer.isOnline()) {
            send(onlineReferrer, "referrer-online-notify", placeholders);
        }
    }

    private Map<String, String> referralPlaceholders(ReferralPlayer referred, ReferralPlayer referrer) {
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("referrer", referrer.name());
        placeholders.put("referrer_name", referrer.name());
        placeholders.put("referrer_uuid", referrer.uuid().toString());
        placeholders.put("referee", referred.name());
        placeholders.put("referee_name", referred.name());
        placeholders.put("referee_uuid", referred.uuid().toString());
        placeholders.put("referred", referred.name());
        placeholders.put("referred_name", referred.name());
        placeholders.put("referred_uuid", referred.uuid().toString());
        placeholders.put("player", referred.name());
        placeholders.put("player_name", referred.name());
        placeholders.put("player_uuid", referred.uuid().toString());
        placeholders.put("code", referrer.code());
        placeholders.put("referral_code", referrer.code());
        return Map.copyOf(placeholders);
    }

    private void runRewardCommands(Map<String, String> placeholders) {
        if (!config.rewardCommandsEnabled()) {
            return;
        }
        runRewardCommands("referee", config.refereeRewardCommands(), placeholders);
        runRewardCommands("referrer", config.referrerRewardCommands(), placeholders);
    }

    private void runRewardCommands(String target, List<String> commands, Map<String, String> placeholders) {
        if (commands.isEmpty()) {
            return;
        }
        ConsoleCommandSender console = Bukkit.getConsoleSender();
        for (String command : commands) {
            String rendered = Text.render(command, placeholders).trim();
            if (rendered.startsWith("/")) {
                rendered = rendered.substring(1).trim();
            }
            if (rendered.isBlank()) {
                continue;
            }
            boolean handled = Bukkit.dispatchCommand(console, rendered);
            if (!handled) {
                plugin.getLogger().warning("Referral " + target + " reward command was not handled: " + rendered);
            }
        }
    }

    private void sendProfile(CommandSender sender, ReferralPlayer profile, String messageKey) {
        ReferralRecord referral;
        int count;
        try {
            referral = store.referralFor(profile.uuid());
            count = store.countReferrals(profile.uuid());
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not read referral profile for " + profile.name() + ": " + e.getMessage());
            send(sender, "database-error", Map.of());
            return;
        }

        String referredBy = referral == null ? "None" : referral.referrerName();
        String code = profile.code();
        send(sender, messageKey, Map.of(
                "name", profile.name(),
                "uuid", profile.uuid().toString(),
                "code", code,
                "referred_by", referredBy,
                "referral_count", String.valueOf(count)
        ));
    }

    private ReferralPlayer findProfile(CommandSender sender, String query) {
        ReferralPlayer profile;
        try {
            profile = store.findPlayer(query);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not search referral profile '" + query + "': " + e.getMessage());
            send(sender, "database-error", Map.of());
            return null;
        }
        if (profile == null) {
            send(sender, "unknown-player", Map.of());
        }
        return profile;
    }

    private String normalizeReferralCode(String code) {
        return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
    }

    private boolean matches(String pattern, String value) {
        try {
            return Pattern.compile(pattern).matcher(value == null ? "" : value).matches();
        } catch (PatternSyntaxException e) {
            plugin.getLogger().warning("Invalid configured validation pattern: " + e.getMessage());
            return false;
        }
    }
}
