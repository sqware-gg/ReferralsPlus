package dev.referralsplus.data;

import java.util.UUID;

public record ExternalReferralRecord(
        UUID referredUuid,
        String referredName,
        long referrerAccountId,
        String referrerUsername,
        String referrerMinecraftName,
        String referralCode,
        long referredAtMillis,
        String status,
        String responseBody
) {
}
