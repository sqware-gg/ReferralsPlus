package dev.referralsplus.referral;

import dev.referralsplus.api.SqwareApiResult;
import dev.referralsplus.api.SqwareInternalApiClient;
import dev.referralsplus.config.ReferralsPlusConfig;
import dev.referralsplus.data.ReferralBaselinePayload;
import dev.referralsplus.data.ReferralStore;
import java.sql.SQLException;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class ReferralBaselineSyncService {
    private final JavaPlugin plugin;
    private final ReferralsPlusConfig config;
    private final ReferralStore store;
    private final SqwareInternalApiClient apiClient;
    private BukkitTask task;

    public ReferralBaselineSyncService(JavaPlugin plugin, ReferralsPlusConfig config, ReferralStore store,
                                       SqwareInternalApiClient apiClient) {
        this.plugin = plugin;
        this.config = config;
        this.store = store;
        this.apiClient = apiClient;
    }

    public void start() {
        syncQueuedSoon();
        task = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::syncQueued,
                config.baselineRetryIntervalTicks(), config.baselineRetryIntervalTicks());
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    public void reload() {
        stop();
        start();
    }

    public void enqueueAndSync(ReferralBaselinePayload payload) {
        try {
            store.queueReferralBaseline(payload);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not queue referral baseline for " + payload.referredName() + ": "
                    + e.getMessage());
            return;
        }
        syncQueuedSoon();
    }

    private void syncQueuedSoon() {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, this::syncQueued);
    }

    private void syncQueued() {
        try {
            for (ReferralBaselinePayload payload : store.queuedReferralBaselines(25)) {
                SqwareApiResult result = apiClient.sendReferralBaseline(payload);
                if (result.success()) {
                    store.deleteReferralBaseline(payload);
                    continue;
                }
                store.markReferralBaselineAttempt(payload, System.currentTimeMillis());
                plugin.getLogger().warning("Referral baseline sync failed for " + payload.referredName()
                        + " -> " + payload.referrerName() + ": " + result.status() + " HTTP " + result.httpStatus());
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not process referral baseline queue: " + e.getMessage());
        }
    }
}
