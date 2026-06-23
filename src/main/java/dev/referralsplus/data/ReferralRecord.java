package dev.referralsplus.data;

import java.util.UUID;

public record ReferralRecord(
        UUID referredUuid,
        String referredName,
        UUID referrerUuid,
        String referrerName,
        String codeUsed,
        long referredAtMillis,
        String referredAddress,
        String referrerAddress
) {
}
