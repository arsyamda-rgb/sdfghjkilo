package dev.reviveme;

import java.util.UUID;

import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scoreboard.Scoreboard;

/** Per-player data while the player is down. */
public final class DownedState {

    final UUID id;
    double deathLeft;
    double invulnLeft;
    double sneakHeld;
    /** Seconds the current reviver has been reviving. */
    double progress;
    UUID reviver;
    /** Invisible barrier above the player's feet; forces the crawl pose. */
    Block barrier;
    /** What stood in the barrier's block before (grass, flowers, ...), restored when the barrier is removed. */
    BlockData barrierOld;
    Scoreboard oldBoard;
    Scoreboard board;
    String lastBoard = "";
    float oldWalkSpeed;
    /** Blindness the player had before going down (restored on revive). */
    PotionEffect oldBlindness;
    /** Seconds since the title was last sent. */
    double titleAge = 999;
    String lastTitle = "";
    /** Player currently carrying (/gendong) this player. */
    UUID carrier;
    /** Set while the plugin itself dismounts the player; otherwise dismounting is cancelled. */
    boolean allowDismount;

    DownedState(UUID id) {
        this.id = id;
    }

    public boolean isInvulnerable() {
        return invulnLeft > 0;
    }

    public boolean isCarried() {
        return carrier != null;
    }
}
