package dev.reviveme;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

public final class ReviveCommand implements CommandExecutor, TabCompleter {

    private final ReviveMe plugin;
    private final DownedManager mgr;

    public ReviveCommand(ReviveMe plugin, DownedManager mgr) {
        this.plugin = plugin;
        this.mgr = mgr;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (name.equals("menyerah")) {
            giveUp(sender);
            return true;
        }
        if (name.equals("gendong")) {
            carry(sender);
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            for (String line : plugin.getConfig().getStringList("messages.help")) {
                sender.sendMessage(ReviveMe.color(line));
            }
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload":
                if (!sender.hasPermission("reviveme.reload")) {
                    sender.sendMessage(plugin.msg("noPermission"));
                    return true;
                }
                plugin.reloadConfig();
                sender.sendMessage(plugin.msg("reload"));
                return true;
            case "revive":
                revive(sender, args);
                return true;
            default:
                sender.sendMessage(plugin.msg("usage"));
                return true;
        }
    }

    /** /menyerah: a downed player gives up and dies. */
    private void giveUp(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(plugin.msg("playersOnly"));
            return;
        }
        Player p = (Player) sender;
        if (!mgr.isDowned(p)) {
            sender.sendMessage(plugin.msg("menyerah.notDowned"));
            return;
        }
        p.sendMessage(plugin.msg("menyerah.done"));
        mgr.kill(p);
    }

    /** /gendong: pick up the nearest downed player, or put down the one being carried. */
    private void carry(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(plugin.msg("playersOnly"));
            return;
        }
        Player p = (Player) sender;
        if (!p.hasPermission("reviveme.carry")) {
            p.sendMessage(plugin.msg("noPermission"));
            return;
        }
        if (mgr.isDowned(p)) {
            p.sendMessage(plugin.msg("gendong.selfDowned"));
            return;
        }
        Player carried = mgr.carriedBy(p);
        if (carried != null) {
            mgr.release(carried);
            p.sendMessage(plugin.msg("gendong.released", "<VICTIM>", carried.getName()));
            carried.sendMessage(plugin.msg("gendong.releasedVictim", "<PLAYER>", p.getName()));
            return;
        }
        double range = plugin.getConfig().getDouble("carryRange", 3.0);
        Player target = mgr.nearestCarryable(p, range);
        if (target == null) {
            p.sendMessage(plugin.msg("gendong.noTarget"));
            return;
        }
        if (!mgr.carry(p, target)) {
            p.sendMessage(plugin.msg("gendong.failed"));
            return;
        }
        p.sendMessage(plugin.msg("gendong.carrying", "<VICTIM>", target.getName()));
        target.sendMessage(plugin.msg("gendong.carriedVictim", "<PLAYER>", p.getName()));
    }

    private void revive(CommandSender sender, String[] args) {
        Player target;
        if (args.length >= 2) {
            if (!sender.hasPermission("reviveme.revive.others")) {
                sender.sendMessage(plugin.msg("noPermission"));
                return;
            }
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(plugin.msg("playerNotFound", "<PLAYER>", args[1]));
                return;
            }
        } else {
            if (!(sender instanceof Player)) {
                sender.sendMessage(plugin.msg("usage"));
                return;
            }
            if (!sender.hasPermission("reviveme.revive")) {
                sender.sendMessage(plugin.msg("noPermission"));
                return;
            }
            target = (Player) sender;
        }

        Player reviver = (sender instanceof Player && sender != target) ? (Player) sender : null;
        if (!mgr.revive(target, reviver)) {
            sender.sendMessage(plugin.msg("notDowned", "<PLAYER>", target.getName()));
            return;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage(plugin.msg("revivedByCommandSender", "<VICTIM>", target.getName()));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!cmd.getName().equalsIgnoreCase("reviveme")) {
            return out;
        }
        if (args.length == 1) {
            for (String s : Arrays.asList("help", "reload", "revive")) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("revive")) {
            for (Player p : mgr.downedPlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    out.add(p.getName());
                }
            }
        }
        return out;
    }
}
