package dev.referralsplus.listener;

import dev.referralsplus.referral.ReferralService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

public final class PlayerJoinListener implements Listener {
    private final ReferralService service;

    public PlayerJoinListener(ReferralService service) {
        this.service = service;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        service.register(event.getPlayer());
    }
}
