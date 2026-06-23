package dev.referralsplus.api;

public record SqwareAccountResponse(
        SqwareAccount account,
        SqwareConnections connections
) {
    public String minecraftName() {
        return connections == null ? "" : nullToEmpty(connections.minecraftName());
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
