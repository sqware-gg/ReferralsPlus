package dev.referralsplus.referral;

import dev.referralsplus.data.ExternalReferralRecord;
import dev.referralsplus.data.ReferralPlayer;

public record ExternalReferralAcceptResult(
        ReferralAcceptStatus status,
        ReferralPlayer referred,
        ExternalReferralRecord record
) {
    public static ExternalReferralAcceptResult status(ReferralAcceptStatus status, ReferralPlayer referred,
                                                      ExternalReferralRecord record) {
        return new ExternalReferralAcceptResult(status, referred, record);
    }
}
