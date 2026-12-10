package dev.reviveme;

import org.bukkit.ChatColor;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class ReviveMe extends JavaPlugin {

    private DownedManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new DownedManager(this);
        getServer().getPluginManager().registerEvents(new PlayerListener(this, manager), this);

        ReviveCommand command = new ReviveCommand(this, manager);
        for (String name : new String[] {"reviveme", "menyerah", "gendong"}) {
            PluginCommand pc = getCommand(name);
            if (pc != null) {
                pc.setExecutor(command);
                pc.setTabCompleter(command);
            }
        }
        manager.start();
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.shutdown();
        }
    }

    public static String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }

    /** Replace placeholder pairs (key, value, key, value, ...) then apply color codes. */
    public static String fill(String s, String... pairs) {
        if (s == null) {
            s = "";
        }
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            s = s.replace(pairs[i], pairs[i + 1]);
        }
        return color(s);
    }

    /** Message from config path "messages.<path>". */
    public String msg(String path, String... pairs) {
        return fill(getConfig().getString("messages." + path, ""), pairs);
    }
}
