package dev.referralsplus.command;

import dev.referralsplus.referral.ReferralService;
import dev.referralsplus.website.WebsiteLinkService;
import java.util.List;
import java.util.Map;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

public final class WebsiteCommand implements CommandExecutor, TabCompleter {
    private final ReferralService messages;
    private final WebsiteLinkService websiteLinks;

    public WebsiteCommand(ReferralService messages, WebsiteLinkService websiteLinks) {
        this.messages = messages;
        this.websiteLinks = websiteLinks;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("referralsplus.website")) {
            messages.send(sender, "no-permission", Map.of());
            return true;
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "players-only", Map.of());
            return true;
        }
        if (args.length != 1) {
            messages.send(player, "website-usage", Map.of());
            return true;
        }
        websiteLinks.submit(player, args[0]);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
