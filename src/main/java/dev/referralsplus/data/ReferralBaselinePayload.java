package dev.referralsplus.data;

import java.util.UUID;

public record ReferralBaselinePayload(
        UUID referrerUuid,
        String referrerName,
        UUID referredUuid,
        String referredName,
        long activeMs,
        long referredAt,
        String source,
        int attempts,
        long lastAttemptAt
) {
}
