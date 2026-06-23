package dev.referralsplus.data;

import java.util.UUID;

public record AccountLink(
        UUID playerUuid,
        String playerName,
        long accountId,
        String username,
        String websiteCode,
        String referralCode,
        long linkedAtMillis,
        String responseBody
) {
}
