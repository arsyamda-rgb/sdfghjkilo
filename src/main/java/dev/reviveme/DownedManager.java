package dev.reviveme;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

public final class DownedManager {

    private static final long PERIOD_TICKS = 5L;
    private static final double DT = PERIOD_TICKS / 20.0;

    private final ReviveMe plugin;
    private final Map<UUID, DownedState> states = new HashMap<>();
    private final Set<Block> barriers = new HashSet<>();
    private BukkitTask task;

    public DownedManager(ReviveMe plugin) {
        this.plugin = plugin;
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, PERIOD_TICKS, PERIOD_TICKS);
    }

    public void shutdown() {
        if (task != null) {
            task.cancel();
        }
        for (UUID id : new ArrayList<>(states.keySet())) {
            drop(id, Bukkit.getPlayer(id));
        }
        for (Block b : new ArrayList<>(barriers)) {
            if (b.getType() == Material.BARRIER) {
                b.setType(Material.AIR, false);
            }
        }
        barriers.clear();
    }

    // ---------------------------------------------------------------- queries

    public boolean isDowned(Player p) {
        return states.containsKey(p.getUniqueId());
    }

    public DownedState get(Player p) {
        return states.get(p.getUniqueId());
    }

    public boolean isBarrier(Block b) {
        return barriers.contains(b);
    }

    public Collection<Player> downedPlayers() {
        List<Player> out = new ArrayList<>();
        for (UUID id : states.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }

    public boolean canBeDowned(Player p) {
        FileConfiguration c = plugin.getConfig();
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        if (p.hasPermission("reviveme.shutdown")) {
            return false;
        }
        String world = p.getWorld().getName();
        if (c.getBoolean("enableWorldsEnable") && !c.getStringList("enableWorlds").contains(world)) {
            return false;
        }
        if (c.getBoolean("disableWorldsEnable") && c.getStringList("disableWorlds").contains(world)) {
            return false;
        }
        if (c.getBoolean("permissions.reviveVictimEnablePermission") && !p.hasPermission("reviveme.victim")) {
            return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- actions

    /** Put a player into the downed state. Caller must have cancelled the lethal damage. */
    public void down(Player victim, Player killer) {
        if (isDowned(victim)) {
            return;
        }
        FileConfiguration c = plugin.getConfig();
        DownedState s = new DownedState(victim.getUniqueId());
        s.deathLeft = Math.max(1, c.getInt("delays.deathDelay", 90));
        s.invulnLeft = Math.max(0, c.getInt("delays.invulnerabilityDelay", 30));
        s.oldWalkSpeed = victim.getWalkSpeed();
        s.oldBoard = victim.getScoreboard();
        s.oldBlindness = victim.getPotionEffect(PotionEffectType.BLINDNESS);
        states.put(victim.getUniqueId(), s);

        // A player who goes down can no longer carry anyone.
        releaseCarried(victim);
        if (victim.isInsideVehicle()) {
            victim.leaveVehicle();
        }

        victim.closeInventory();
        victim.setHealth(Math.min(1.0, maxHealth(victim)));
        victim.setFireTicks(0);
        victim.setFallDistance(0f);
        victim.setSprinting(false);
        victim.setWalkSpeed((float) Math.max(0.0, Math.min(1.0, c.getDouble("playersConfig.speed", 0.04))));

        if (killer != null) {
            killer.sendMessage(plugin.msg("shotDown.player", "<VICTIM>", victim.getName()));
            victim.sendMessage(plugin.msg("shotDown.victim", "<PLAYER>", killer.getName()));
        }
        victim.sendMessage(plugin.msg("downed"));

        applyBlindness(victim);
        updateBarrier(victim, s);
        updateHud(victim, s);
    }

    /** Revive a downed player. reviver may be null (command / console). */
    public boolean revive(Player victim, Player reviver) {
        if (!isDowned(victim)) {
            return false;
        }
        drop(victim.getUniqueId(), victim);

        double max = maxHealth(victim);
        double cfg = plugin.getConfig().getDouble("relivedHealth", 0.5);
        double hp = cfg <= 1.0 ? max * cfg : cfg;
        victim.setHealth(Math.max(1.0, Math.min(max, hp)));
        victim.setFireTicks(0);

        if (reviver != null) {
            reviver.sendMessage(plugin.msg("revivedSuccessfully.player", "<VICTIM>", victim.getName()));
            victim.sendMessage(plugin.msg("revivedSuccessfully.victim", "<PLAYER>", reviver.getName()));
        } else {
            victim.sendMessage(plugin.msg("revivedByCommand"));
        }
        return true;
    }

    /** End the downed state and kill the player for real. */
    public void kill(Player p) {
        if (!isDowned(p)) {
            return;
        }
        drop(p.getUniqueId(), p);
        p.setHealth(0.0);
    }

    /** End the downed state without touching health (death already happening). */
    public void forget(Player p) {
        drop(p.getUniqueId(), p);
    }

    private void drop(UUID id, Player p) {
        DownedState s = states.remove(id);
        if (s == null) {
            return;
        }
        removeBarrier(s);
        if (p != null && p.isOnline()) {
            if (s.carrier != null && p.isInsideVehicle()) {
                p.leaveVehicle();
            }
            p.setWalkSpeed(s.oldWalkSpeed);
            p.setScoreboard(s.oldBoard != null ? s.oldBoard : Bukkit.getScoreboardManager().getMainScoreboard());
            p.removePotionEffect(PotionEffectType.BLINDNESS);
            if (s.oldBlindness != null) {
                p.addPotionEffect(s.oldBlindness, true);
            }
            clearTitle(p);
        }
    }

    /** Remove the title completely (no fade, nothing left on screen). */
    private static void clearTitle(Player p) {
        p.sendTitle("", "", 0, 1, 0);
        p.resetTitle();
    }

    // ---------------------------------------------------------------- blindness

    private void applyBlindness(Player p) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, Integer.MAX_VALUE, 0, false, false, false), true);
    }

    /** Safety net: removes a leftover infinite blindness (e.g. after a crash while down). */
    public void cleanupLeftover(Player p) {
        if (isDowned(p)) {
            return;
        }
        PotionEffect e = p.getPotionEffect(PotionEffectType.BLINDNESS);
        if (e != null && e.getDuration() > 1_000_000) {
            p.removePotionEffect(PotionEffectType.BLINDNESS);
        }
    }

    // ---------------------------------------------------------------- ticking

    private void tick() {
        FileConfiguration c = plugin.getConfig();
        boolean forceDeath = c.getBoolean("EnableForceDeath", true);
        double holdTime = c.getDouble("forceDeathHoldTime", 3.0);

        for (UUID id : new ArrayList<>(states.keySet())) {
            DownedState s = states.get(id);
            Player p = Bukkit.getPlayer(id);
            if (s == null) {
                continue;
            }
            if (p == null || !p.isOnline() || p.isDead()) {
                drop(id, p);
                continue;
            }
            s.deathLeft -= DT;
            if (s.invulnLeft > 0) {
                s.invulnLeft -= DT;
            }
            if (s.deathLeft <= 0) {
                kill(p);
                continue;
            }
            if (forceDeath && p.isSneaking()) {
                s.sneakHeld += DT;
                if (s.sneakHeld >= holdTime) {
                    kill(p);
                    continue;
                }
            } else {
                s.sneakHeld = 0;
            }
            p.setSprinting(false);
            if (!p.hasPotionEffect(PotionEffectType.BLINDNESS)) {
                applyBlindness(p);
            }
            if (s.carrier != null) {
                Player carrier = Bukkit.getPlayer(s.carrier);
                if (carrier == null || !carrier.isOnline() || carrier.isDead() || !p.isInsideVehicle()
                        || !carrier.getPassengers().contains(p)) {
                    // Carrier left / died / was teleported: the victim is no longer carried.
                    s.carrier = null;
                    if (p.isInsideVehicle()) {
                        s.allowDismount = true;
                        p.leaveVehicle();
                        s.allowDismount = false;
                    }
                }
            }
            updateBarrier(p, s);
        }

        processRevivers();

        for (UUID id : new ArrayList<>(states.keySet())) {
            DownedState s = states.get(id);
            Player p = Bukkit.getPlayer(id);
            if (s != null && p != null) {
                updateHud(p, s);
            }
        }
    }

    private void processRevivers() {
        FileConfiguration c = plugin.getConfig();
        double need = Math.max(0.5, c.getDouble("relivingTime", 10));
        double range = c.getDouble("reviveRange", 2.0);

        Set<UUID> busy = new HashSet<>();
        for (DownedState s : states.values()) {
            if (s.reviver != null) {
                busy.add(s.reviver);
            }
        }

        for (UUID id : new ArrayList<>(states.keySet())) {
            DownedState s = states.get(id);
            Player v = Bukkit.getPlayer(id);
            if (s == null || v == null) {
                continue;
            }

            if (s.reviver != null) {
                UUID oldId = s.reviver;
                Player r = Bukkit.getPlayer(oldId);
                if (validReviver(r, v, range)) {
                    s.progress += DT;
                    if (s.progress >= need) {
                        revive(v, r);
                    }
                    continue;
                }
                busy.remove(oldId);
                if (r != null) {
                    r.sendMessage(plugin.msg("cancelReliving.player", "<VICTIM>", v.getName()));
                }
                v.sendMessage(plugin.msg("cancelReliving.victim", "<PLAYER>", r != null ? r.getName() : "?"));
                s.reviver = null;
                s.progress = 0;
            }

            for (Player r : v.getWorld().getPlayers()) {
                if (busy.contains(r.getUniqueId()) || !validReviver(r, v, range)) {
                    continue;
                }
                s.reviver = r.getUniqueId();
                s.progress = 0;
                busy.add(r.getUniqueId());
                r.sendMessage(plugin.msg("reliving.player", "<VICTIM>", v.getName()));
                v.sendMessage(plugin.msg("reliving.victim", "<PLAYER>", r.getName()));
                break;
            }
        }
    }

    private boolean validReviver(Player r, Player victim, double range) {
        if (r == null || !r.isOnline() || r.isDead() || !r.isSneaking() || isDowned(r)) {
            return false;
        }
        if (r.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        if (!r.getWorld().equals(victim.getWorld())) {
            return false;
        }
        if (r.getLocation().distanceSquared(victim.getLocation()) > range * range) {
            return false;
        }
        return !plugin.getConfig().getBoolean("permissions.revivePlayerEnablePermission")
                || r.hasPermission("reviveme.reviving");
    }

    // ---------------------------------------------------------------- crawl pose

    /**
     * The crawl pose is forced by an invisible barrier one block above the player's feet: the
     * standing and crouching hitboxes no longer fit, so the game puts the player in the crawl pose.
     * Passable blocks (tall grass, flowers, snow layer...) are temporarily replaced and restored.
     */
    private void updateBarrier(Player p, DownedState s) {
        if (s.carrier != null) {
            removeBarrier(s);
            return;
        }
        Block target = p.getLocation().getBlock().getRelative(BlockFace.UP);
        if (s.barrier != null) {
            if (s.barrier.equals(target) && s.barrier.getType() == Material.BARRIER) {
                return;
            }
            removeBarrier(s);
        }
        if (barriers.contains(target)) {
            return; // another downed player's barrier already forces the pose here
        }
        if (target.isEmpty() || (target.isPassable() && !target.isLiquid())) {
            s.barrierOld = target.isEmpty() ? null : target.getBlockData();
            target.setType(Material.BARRIER, false);
            s.barrier = target;
            barriers.add(target);
        }
    }

    /** Called when a downed player moves to a new block so the pose does not flicker. */
    public void refreshBarrier(Player p) {
        DownedState s = states.get(p.getUniqueId());
        if (s != null) {
            updateBarrier(p, s);
        }
    }

    private void removeBarrier(DownedState s) {
        if (s.barrier == null) {
            return;
        }
        if (s.barrier.getType() == Material.BARRIER) {
            BlockData old = s.barrierOld;
            if (old != null) {
                s.barrier.setBlockData(old, false);
            } else {
                s.barrier.setType(Material.AIR, false);
            }
        }
        barriers.remove(s.barrier);
        s.barrier = null;
        s.barrierOld = null;
    }

    // ---------------------------------------------------------------- carrying (/gendong)

    /** Nearest downed, not-yet-carried player within range of the carrier, or null. */
    public Player nearestCarryable(Player carrier, double range) {
        Player best = null;
        double bestDist = range * range;
        for (Map.Entry<UUID, DownedState> en : states.entrySet()) {
            if (en.getValue().carrier != null) {
                continue;
            }
            Player v = Bukkit.getPlayer(en.getKey());
            if (v == null || v.equals(carrier) || !v.getWorld().equals(carrier.getWorld())) {
                continue;
            }
            double d = v.getLocation().distanceSquared(carrier.getLocation());
            if (d <= bestDist) {
                bestDist = d;
                best = v;
            }
        }
        return best;
    }

    /** The downed player this player is carrying, or null. */
    public Player carriedBy(Player carrier) {
        for (Map.Entry<UUID, DownedState> en : states.entrySet()) {
            if (carrier.getUniqueId().equals(en.getValue().carrier)) {
                return Bukkit.getPlayer(en.getKey());
            }
        }
        return null;
    }

    /** Is this downed player currently being carried (dismounting must be blocked)? */
    public boolean isCarried(Player p) {
        DownedState s = states.get(p.getUniqueId());
        return s != null && s.carrier != null && !s.allowDismount;
    }

    public boolean carry(Player carrier, Player victim) {
        DownedState s = states.get(victim.getUniqueId());
        if (s == null || s.carrier != null || isDowned(carrier)) {
            return false;
        }
        if (carrier.isInsideVehicle() || victim.isInsideVehicle()) {
            return false;
        }
        removeBarrier(s);
        s.carrier = carrier.getUniqueId();
        s.reviver = null;
        s.progress = 0;
        if (!carrier.addPassenger(victim)) {
            s.carrier = null;
            return false;
        }
        return true;
    }

    public void release(Player victim) {
        DownedState s = states.get(victim.getUniqueId());
        if (s == null || s.carrier == null) {
            return;
        }
        s.carrier = null;
        if (victim.isInsideVehicle()) {
            s.allowDismount = true;
            victim.leaveVehicle();
            s.allowDismount = false;
        }
    }

    /** Drop everyone this player is carrying. */
    public void releaseCarried(Player carrier) {
        Player v = carriedBy(carrier);
        if (v != null) {
            release(v);
            v.sendMessage(plugin.msg("gendong.releasedVictim", "<PLAYER>", carrier.getName()));
        }
    }

    // ---------------------------------------------------------------- HUD

    private void updateHud(Player p, DownedState s) {
        FileConfiguration c = plugin.getConfig();
        double need = Math.max(0.5, c.getDouble("relivingTime", 10));
        boolean reviving = s.reviver != null;

        String status = ReviveMe.color(c.getString(reviving ? "scoreboard.reliving" : "scoreboard.waiting", ""));
        String death = ReviveMe.fill(c.getString("scoreboard.deathIn", ""), "<TIME>", secs(s.deathLeft));
        String inv = s.invulnLeft > 0
                ? ReviveMe.fill(c.getString("scoreboard.invulnerableFor", ""), "<TIME>", secs(s.invulnLeft))
                : ReviveMe.color(c.getString("scoreboard.vulnerable", ""));

        if (c.getBoolean("info.scoreboard", true)) {
            String l1 = cut(ReviveMe.color(c.getString("scoreboard.status", "&fStatus: ")) + status, 40);
            String l2 = cut(death, 40);
            String l3 = cut(inv, 40);

            if (s.board == null) {
                s.board = Bukkit.getScoreboardManager().getNewScoreboard();
                Objective o = s.board.registerNewObjective("reviveme", "dummy",
                        cut(ReviveMe.color(c.getString("scoreboard.title", "ReviveMe")), 32));
                o.setDisplaySlot(DisplaySlot.SIDEBAR);
                p.setScoreboard(s.board);
                s.lastBoard = "";
            }
            String key = l1 + "|" + l2 + "|" + l3;
            if (!key.equals(s.lastBoard)) {
                Scoreboard b = s.board;
                for (String entry : new ArrayList<>(b.getEntries())) {
                    b.resetScores(entry);
                }
                Objective o = b.getObjective("reviveme");
                if (o != null) {
                    o.getScore(l1).setScore(3);
                    o.getScore(l2).setScore(2);
                    o.getScore(l3).setScore(1);
                }
                s.lastBoard = key;
            }
        }

        if (c.getBoolean("info.title", true)) {
            // The title stays on screen for as long as the player is down: it is re-sent about once a
            // second (stay 3s, no fades) or immediately when its text changes. drop() removes it.
            String bar = bar(reviving ? s.progress / need : 0.0);
            String title = ReviveMe.fill(c.getString("title.title", ""), "<STATUS>", status, "<BAR>", bar);
            String sub = ReviveMe.fill(c.getString("title.subTitle", ""),
                    "<DEATHTIME>", secs(s.deathLeft), "<INVULNERABILITY>", inv);
            s.titleAge += DT;
            String key = title + "\n" + sub;
            if (s.titleAge >= 1.0 || !key.equals(s.lastTitle)) {
                p.sendTitle(title, sub, 0, 60, 0);
                s.lastTitle = key;
                s.titleAge = 0;
            }
        }
    }

    private static String bar(double ratio) {
        int total = 10;
        int filled = (int) Math.round(Math.max(0.0, Math.min(1.0, ratio)) * total);
        StringBuilder sb = new StringBuilder();
        sb.append(ChatColor.GREEN);
        for (int i = 0; i < filled; i++) {
            sb.append('|');
        }
        sb.append(ChatColor.GRAY);
        for (int i = filled; i < total; i++) {
            sb.append('|');
        }
        return sb.toString();
    }

    private static String secs(double v) {
        return String.valueOf((int) Math.ceil(Math.max(0.0, v)));
    }

    private static String cut(String s, int max) {
        if (s.length() <= max) {
            return s;
        }
        String out = s.substring(0, max);
        if (out.endsWith("\u00a7")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }

    private static double maxHealth(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        return a != null ? a.getValue() : 20.0;
    }
}
