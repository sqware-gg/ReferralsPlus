package dev.referralsplus.command;

import dev.referralsplus.referral.ReferralService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

public final class ReferralCommand implements CommandExecutor, TabCompleter {
    private static final List<String> PLAYER_SUBCOMMANDS = List.of("help");
    private static final List<String> ADMIN_SUBCOMMANDS = List.of("help", "info", "list", "reload");

    private final ReferralService service;
    private final Runnable reloadAction;

    public ReferralCommand(ReferralService service, Runnable reloadAction) {
        this.service = service;
        this.reloadAction = reloadAction;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("referralsplus.use")) {
            service.send(sender, "no-permission", Map.of());
            return true;
        }

        if (args.length == 0) {
            info(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help" -> help(sender);
            case "reload" -> reload(sender);
            case "info" -> lookup(sender, args);
            case "list" -> list(sender, args);
            default -> accept(sender, args[0]);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("referralsplus.use")) {
            return List.of();
        }
        if (args.length == 1) {
            List<String> source = sender.hasPermission("referralsplus.admin") ? ADMIN_SUBCOMMANDS : PLAYER_SUBCOMMANDS;
            return filter(source, args[0]);
        }
        return List.of();
    }

    private void info(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            service.send(sender, "players-only", Map.of());
            return;
        }
        service.sendOwnInfo(player);
    }

    private void accept(CommandSender sender, String code) {
        if (!(sender instanceof Player player)) {
            service.send(sender, "players-only", Map.of());
            return;
        }
        service.accept(player, code);
    }

    private void help(CommandSender sender) {
        service.send(sender, "usage", Map.of());
        if (sender.hasPermission("referralsplus.admin")) {
            service.send(sender, "admin-usage", Map.of());
        }
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission("referralsplus.admin")) {
            service.send(sender, "no-permission", Map.of());
            return;
        }
        reloadAction.run();
        service.send(sender, "reloaded", Map.of());
    }

    private void lookup(CommandSender sender, String[] args) {
        if (!sender.hasPermission("referralsplus.admin")) {
            service.send(sender, "no-permission", Map.of());
            return;
        }
        if (args.length < 2) {
            service.send(sender, "admin-usage", Map.of());
            return;
        }
        service.lookup(sender, args[1]);
    }

    private void list(CommandSender sender, String[] args) {
        if (!sender.hasPermission("referralsplus.admin")) {
            service.send(sender, "no-permission", Map.of());
            return;
        }
        if (args.length < 2) {
            service.send(sender, "admin-usage", Map.of());
            return;
        }
        service.listReferrals(sender, args[1]);
    }

    private List<String> filter(List<String> values, String token) {
        String lower = token == null ? "" : token.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String value : values) {
            if (value.startsWith(lower)) {
                matches.add(value);
            }
        }
        return matches;
    }
}
