package dev.referralsplus.api;

public record SqwareAccount(
        long id,
        String username,
        String websiteCode,
        String referralCode
) {
}
