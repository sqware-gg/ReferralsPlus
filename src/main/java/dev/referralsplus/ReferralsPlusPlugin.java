package dev.referralsplus;

import dev.referralsplus.api.SqwareInternalApiClient;
import dev.referralsplus.command.ReferralCommand;
import dev.referralsplus.command.WebsiteCommand;
import dev.referralsplus.config.ConfigReferenceWriter;
import dev.referralsplus.config.ReferralsPlusConfig;
import dev.referralsplus.data.ReferralStore;
import dev.referralsplus.listener.PlayerJoinListener;
import dev.referralsplus.playtime.PlaytimeActiveTimeProvider;
import dev.referralsplus.referral.ReferralBaselineSyncService;
import dev.referralsplus.referral.ReferralService;
import dev.referralsplus.website.WebsiteLinkService;
import java.sql.SQLException;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class ReferralsPlusPlugin extends JavaPlugin {
    private ReferralsPlusConfig config;
    private ReferralStore store;
    private ReferralService service;
    private WebsiteLinkService websiteLinks;
    private SqwareInternalApiClient apiClient;
    private ReferralBaselineSyncService baselineSyncService;

    @Override
    public void onEnable() {
        ConfigReferenceWriter.saveDefaultAndReferenceIfNeeded(this);

        config = new ReferralsPlusConfig(this);
        store = new ReferralStore(this, config);
        try {
            store.open();
        } catch (SQLException e) {
            getLogger().severe("Could not open referral database: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        apiClient = new SqwareInternalApiClient(this, config);
        baselineSyncService = new ReferralBaselineSyncService(this, config, store, apiClient);
        service = new ReferralService(this, config, store, new PlaytimeActiveTimeProvider(this), baselineSyncService);
        websiteLinks = new WebsiteLinkService(this, config, store, service, apiClient);
        registerCommands();
        getServer().getPluginManager().registerEvents(new PlayerJoinListener(service), this);
        baselineSyncService.start();

        try {
            getLogger().info("Loaded " + store.countPlayers() + " referral profiles.");
        } catch (SQLException e) {
            getLogger().warning("Could not count referral profiles: " + e.getMessage());
        }
    }

    @Override
    public void onDisable() {
        if (baselineSyncService != null) {
            baselineSyncService.stop();
        }
        if (store != null) {
            store.close();
        }
    }

    private void registerCommands() {
        ReferralCommand referralCommand = new ReferralCommand(service, this::reloadReferralsPlus);
        PluginCommand refer = getCommand("refer");
        if (refer != null) {
            refer.setExecutor(referralCommand);
            refer.setTabCompleter(referralCommand);
        }

        WebsiteCommand websiteCommand = new WebsiteCommand(service, websiteLinks);
        PluginCommand website = getCommand("website");
        if (website != null) {
            website.setExecutor(websiteCommand);
            website.setTabCompleter(websiteCommand);
        }
    }

    private void reloadReferralsPlus() {
        config.reload();
        try {
            store.reload(config);
        } catch (SQLException e) {
            getLogger().warning("Could not apply referral database settings after reload: " + e.getMessage());
        }
        if (baselineSyncService != null) {
            baselineSyncService.reload();
        }
    }
}
