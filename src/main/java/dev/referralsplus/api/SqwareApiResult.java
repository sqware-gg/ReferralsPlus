package dev.referralsplus.api;

public record SqwareApiResult(
        SqwareApiStatus status,
        int httpStatus,
        SqwareAccountResponse response,
        String rawBody,
        String errorMessage
) {
    public boolean success() {
        return status == SqwareApiStatus.SUCCESS;
    }

    public boolean accountSuccess() {
        return success() && response != null && response.account() != null;
    }
}
