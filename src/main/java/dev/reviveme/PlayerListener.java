package dev.reviveme;

import java.util.Locale;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.projectiles.ProjectileSource;
import org.spigotmc.event.entity.EntityDismountEvent;

public final class PlayerListener implements Listener {

    private final ReviveMe plugin;
    private final DownedManager mgr;

    public PlayerListener(ReviveMe plugin, DownedManager mgr) {
        this.plugin = plugin;
        this.mgr = mgr;
    }

    // ------------------------------------------------------------ damage

    /** Downed players cannot hurt anyone. Runs before the victim handler. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttackerDowned(EntityDamageByEntityEvent e) {
        Entity damager = e.getDamager();
        if (damager instanceof Player && mgr.isDowned((Player) damager)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getEntity();
        DamageCause cause = e.getCause();
        if (cause == DamageCause.VOID || cause == DamageCause.SUICIDE) {
            return;
        }

        DownedState s = mgr.get(p);
        if (s != null) {
            // Downed: ignore environment damage. Entity hits are blocked while
            // invulnerable and finish the player once the window is over.
            e.setCancelled(true);
            if (e instanceof EntityDamageByEntityEvent && !s.isInvulnerable()) {
                mgr.kill(p);
            }
            return;
        }

        if (!mgr.canBeDowned(p)) {
            return;
        }
        double hp = p.getHealth() + p.getAbsorptionAmount();
        if (e.getFinalDamage() < hp) {
            return;
        }
        if (plugin.getConfig().getBoolean("totem-first", false) && holdsTotem(p)) {
            return;
        }
        e.setCancelled(true);
        mgr.down(p, killerOf(e));
    }

    private static boolean holdsTotem(Player p) {
        return p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING
                || p.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING;
    }

    private static Player killerOf(EntityDamageEvent e) {
        if (!(e instanceof EntityDamageByEntityEvent)) {
            return null;
        }
        Entity d = ((EntityDamageByEntityEvent) e).getDamager();
        if (d instanceof Projectile) {
            ProjectileSource src = ((Projectile) d).getShooter();
            return src instanceof Player ? (Player) src : null;
        }
        return d instanceof Player ? (Player) d : null;
    }

    // ------------------------------------------------------------ restrictions

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (mgr.isDowned(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        if (mgr.isDowned(p)) {
            e.setCancelled(true);
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Player)) {
            return;
        }
        Player victim = (Player) e.getRightClicked();
        if (!mgr.isDowned(victim)) {
            return;
        }
        FileConfiguration c = plugin.getConfig();
        if (!c.getBoolean("itemSteal", false)) {
            return;
        }
        if (c.getBoolean("permissions.itemStealPlayer", false) && !p.hasPermission("reviveme.itemsteal")) {
            return;
        }
        e.setCancelled(true);
        p.openInventory(victim.getInventory());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (mgr.isBarrier(e.getBlock()) || mgr.isDowned(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (mgr.isDowned(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (mgr.isDowned(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!mgr.isDowned(p)) {
            return;
        }
        String root = e.getMessage().substring(1).split("\\s+")[0].toLowerCase(Locale.ROOT);
        if (root.equals("reviveme") || root.equals("reviveme:reviveme")
                || root.equals("menyerah") || root.equals("reviveme:menyerah")) {
            return;
        }
        for (String blocked : plugin.getConfig().getStringList("commandBlacklist")) {
            if (blocked.equals("*") || blocked.equalsIgnoreCase(root)) {
                e.setCancelled(true);
                p.sendMessage(plugin.msg("blockedCommand"));
                return;
            }
        }
    }

    /** Drinking milk would remove the blindness. */
    @EventHandler(ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        if (mgr.isDowned(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    /** Keep the crawl barrier right above the player while crawling around. */
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        if (!mgr.isDowned(p)) {
            return;
        }
        if (e.getTo() == null || (e.getFrom().getBlockX() == e.getTo().getBlockX()
                && e.getFrom().getBlockY() == e.getTo().getBlockY()
                && e.getFrom().getBlockZ() == e.getTo().getBlockZ())) {
            return;
        }
        mgr.refreshBarrier(p);
    }

    /** A carried (/gendong) downed player cannot climb off by himself. */
    @EventHandler(ignoreCancelled = true)
    public void onDismount(EntityDismountEvent e) {
        if (e.getEntity() instanceof Player && mgr.isCarried((Player) e.getEntity())) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------ lifecycle

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        mgr.cleanupLeftover(e.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        mgr.forget(e.getEntity());
    }

    /** Leaving while down counts as dying: no escaping the death timer. */
    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        mgr.releaseCarried(e.getPlayer());
        mgr.kill(e.getPlayer());
    }
}
