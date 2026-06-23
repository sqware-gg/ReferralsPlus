package dev.referralsplus.referral;

import dev.referralsplus.data.ReferralPlayer;
import dev.referralsplus.data.ReferralRecord;

public record ReferralAcceptResult(
        ReferralAcceptStatus status,
        ReferralPlayer referred,
        ReferralPlayer referrer,
        ReferralRecord existingReferral
) {
    public static ReferralAcceptResult status(ReferralAcceptStatus status, ReferralPlayer referred,
                                              ReferralPlayer referrer, ReferralRecord existingReferral) {
        return new ReferralAcceptResult(status, referred, referrer, existingReferral);
    }
}
