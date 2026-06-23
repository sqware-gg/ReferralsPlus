package dev.referralsplus.referral;

public enum ReferralAcceptStatus {
    ACCEPTED,
    INVALID_CODE,
    SELF_REFERRAL,
    ALREADY_REFERRED,
    NOT_NEW_PLAYER,
    SAME_ADDRESS,
    DATABASE_ERROR
}
