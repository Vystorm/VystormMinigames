package at.esoren.vystormminigames.spleef;

import at.esoren.vystormminigames.session.BukkitPlayerPort;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * The arena tool: an unbreakable shovel that breaks the arena's floor blocks at once (findings-spleef.md: a tool rule
 * with a very high speed lets the client predict the break, so there are no ghost blocks under lag and no effect is
 * needed; Haste or Efficiency would clash with the effect rules). The rule API ({@code ItemMeta#getTool},
 * {@code ToolComponent#addRule}) is in Paper 1.20.6 and Spigot 26.2; where it fails, the server still breaks at once
 * ({@code BlockDamageEvent#setInstaBreak}). Kit-tagged: it vanishes at the end like every kit item.
 */
public final class ArenaTool {
    /** Mining speed of the rule; far above what any floor block needs for an instant break. */
    static final float SPEED = 1000f;

    private ArenaTool() {}

    /** Materials of these names that exist on this server. */
    static List<Material> materials(Collection<String> names) {
        List<Material> out = new ArrayList<>();
        for (String name : names) {
            Material m = Material.matchMaterial(name);
            if (m != null && !out.contains(m)) out.add(m);
        }
        return out;
    }

    /** Builds the tool; a server without the rule API gets the plain shovel. */
    public static ItemStack tool(Collection<String> floorMaterials) {
        ItemStack item = new ItemStack(Material.DIAMOND_SHOVEL);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            applyRule(meta, materials(floorMaterials));
            item.setItemMeta(meta);
        }
        return BukkitPlayerPort.tagKit(item);
    }

    /** Adds the fast rule for the floor materials; returns whether the server took it. */
    static boolean applyRule(ItemMeta meta, List<Material> floor) {
        if (floor.isEmpty()) return false;
        try {
            var tool = meta.getTool();
            tool.addRule(floor, SPEED, Boolean.TRUE);
            meta.setTool(tool);
            return true;
        } catch (RuntimeException | LinkageError unsupported) { return false; }
    }

    /** Snowballs for the kit (kit-tagged). */
    public static ItemStack snowballs(int count) {
        return BukkitPlayerPort.tagKit(new ItemStack(Material.SNOWBALL, Math.max(1, Math.min(64, count))));
    }
}
