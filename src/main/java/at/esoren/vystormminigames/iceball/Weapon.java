package at.esoren.vystormminigames.iceball;

import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.persistence.PersistentDataType;

/**
 * The thrown weapon of ice-ball rounds: Minecraft's own ice ball (item and projectile {@code minecraft:ice_ball},
 * since 26.4) where the server has it, else the snowball. Looked up by key at run time, so the same jar runs from
 * 1.20.6 on. A projectile thrown by an alive player of a running round carries the arena id; only such projectiles
 * cost hearts, every other snowball stays as harmless as in vanilla.
 */
public final class Weapon {
    /** Tag on a projectile thrown in a round: the arena id. */
    public static final NamespacedKey ROUND = NamespacedKey.fromString("minigames:iceball-round");

    private Weapon() {}

    /** The item thrown in rounds: config {@code iceball.weapon} {@code auto} = ice ball when the server has it, {@code snowball} = always snowballs. */
    public static Material material(String configured) {
        if ("snowball".equalsIgnoreCase(configured)) return Material.SNOWBALL;
        Material ice = iceBall();
        return ice != null ? ice : Material.SNOWBALL;
    }

    /** {@code minecraft:ice_ball} when this server knows it as an item, else null. */
    public static Material iceBall() {
        try {
            Material m = Material.matchMaterial("ice_ball");
            return m != null && m.isItem() ? m : null;
        } catch (RuntimeException | LinkageError unknown) { return null; }
    }

    /** Whether an entity is a thrown snowball or ice ball (by its key, so it works on every version). */
    public static boolean projectile(Entity entity) {
        if (entity == null) return false;
        String key;
        try { key = entity.getType().getKey().getKey(); }
        catch (RuntimeException | LinkageError noKey) { key = entity.getType().name().toLowerCase(Locale.ROOT); }
        return key.equals("snowball") || key.equals("ice_ball");
    }

    public static void tag(Entity projectile, String arena) {
        projectile.getPersistentDataContainer().set(ROUND, PersistentDataType.STRING, arena);
    }

    /** The arena a projectile was thrown in, or null. */
    public static String arena(Entity projectile) {
        return projectile == null ? null : projectile.getPersistentDataContainer().get(ROUND, PersistentDataType.STRING);
    }
}
