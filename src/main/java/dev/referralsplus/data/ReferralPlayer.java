package dev.referralsplus.data;

import java.util.UUID;

public record ReferralPlayer(
        UUID uuid,
        String name,
        String code,
        long firstSeenMillis,
        long lastSeenMillis,
        String firstAddress,
        String lastAddress
) {
}
