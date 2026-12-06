package at.esoren.vystormminigames.elytra;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.session.BukkitPlayerPort;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * The items an elytra course hands out: an unbreakable course elytra (worn in the chest slot) and course rockets with a
 * fixed flight power. Both carry the kit tag, so the run's end (and a crash restore) removes them like any kit item,
 * and their own tag, so the fireworks rule can tell a course rocket from any other. In a kit list they are entries
 * with the key {@link #COURSE_ITEM}; {@link BukkitPlayerPort} builds them when the kit is given.
 */
public final class CourseItems {
    /** Kit map key of a course item ("elytra" or "rockets"). */
    public static final String COURSE_ITEM = "vmg-course-item";
    public static final NamespacedKey ELYTRA = NamespacedKey.fromString("minigames:course-elytra");
    public static final NamespacedKey ROCKET = NamespacedKey.fromString("minigames:course-rocket");
    private static volatile Method isGlider;
    private static volatile boolean gliderLooked;

    private CourseItems() {}

    /** The kit of a run on this course: the course kit, then the course elytra and rockets where the course gives them. */
    public static List<Map<String, Object>> kit(Course course) {
        List<Map<String, Object>> out = new ArrayList<>(course.rules().kit());
        if (course.mode() != Mode.ELYTRA) return out;
        ElytraSettings e = course.elytra();
        if (e.courseElytra()) {
            Map<String, Object> elytra = new LinkedHashMap<>();
            elytra.put(COURSE_ITEM, "elytra");
            elytra.put("slot", "chest");
            out.add(elytra);
        }
        if (!e.courseElytra()) {
            for (int i = 0; i < out.size(); i++) {
                if (!kitGlider(out.get(i))) continue;
                Map<String, Object> worn = new LinkedHashMap<>(out.get(i));
                worn.put("vmg-wear-glider", true);
                out.set(i, worn);
                break;
            }
        }
        if (e.fireworks() == ElytraSettings.Fireworks.COURSE && e.rockets() > 0) {
            Map<String, Object> rockets = new LinkedHashMap<>();
            rockets.put(COURSE_ITEM, "rockets");
            rockets.put("amount", e.rockets());
            rockets.put("power", e.rocketPower());
            out.add(rockets);
        }
        return out;
    }

    /** The item of a course-item kit entry, or null for any other entry. */
    public static ItemStack build(Map<String, Object> entry) {
        Object kind = entry.get(COURSE_ITEM);
        if ("elytra".equals(kind)) return elytra();
        if ("rockets".equals(kind)) return rockets(number(entry.get("amount"), 1), number(entry.get("power"), 1));
        return null;
    }

    private static int number(Object o, int fallback) { return o instanceof Number n ? n.intValue() : fallback; }

    public static ItemStack elytra() {
        ItemStack item = new ItemStack(Material.ELYTRA);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.getPersistentDataContainer().set(ELYTRA, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return BukkitPlayerPort.tagKit(item);
    }

    public static ItemStack rockets(int count, int power) {
        ItemStack item = new ItemStack(Material.FIREWORK_ROCKET, Math.max(1, Math.min(64, count)));
        if (item.getItemMeta() instanceof FireworkMeta meta) {
            meta.setPower(Math.max(1, Math.min(3, power)));
            meta.getPersistentDataContainer().set(ROCKET, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return BukkitPlayerPort.tagKit(item);
    }

    public static boolean isCourseRocket(ItemStack item) {
        if (item == null || item.getType() != Material.FIREWORK_ROCKET || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(ROCKET, PersistentDataType.BYTE);
    }

    /**
     * Whether a run on this course has something to glide with: any course that is not an elytra course, the course
     * elytra switched on, or a glider in the course kit. Without it a run could only be reset again and again, so
     * such a course cannot open and cannot start.
     */
    public static boolean canGlide(Course course) {
        if (course.mode() != Mode.ELYTRA || course.elytra().courseElytra()) return true;
        for (Map<String, Object> entry : course.rules().kit()) if (kitGlider(entry)) return true;
        return false;
    }

    /** Whether a kit entry (a serialised item) is a glider: an elytra by its type, or any item with the glider component. */
    static boolean kitGlider(Map<String, Object> entry) {
        if (entry == null || entry.containsKey(COURSE_ITEM)) return "elytra".equals(entry == null ? null : entry.get(COURSE_ITEM));
        Object type = entry.get("type");
        if (type != null && String.valueOf(type).toUpperCase(java.util.Locale.ROOT).replace("MINECRAFT:", "").equals("ELYTRA")) return true;
        try { return isGlider(ItemStack.deserialize(entry)); }
        catch (RuntimeException | LinkageError unreadable) { return false; }
    }

    /** Whether an item lets its wearer glide: an elytra, or (26.x) any item with the glider component. */
    public static boolean isGlider(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        if (item.getType() == Material.ELYTRA) return true;
        Method method = gliderMethod();
        if (method == null || !item.hasItemMeta()) return false;
        try { return Boolean.TRUE.equals(method.invoke(item.getItemMeta())); }
        catch (ReflectiveOperationException | RuntimeException unavailable) { return false; }
    }

    /** {@code ItemMeta#isGlider} where the server has it (1.21.2 and newer); looked up once. */
    private static Method gliderMethod() {
        if (!gliderLooked) {
            try { isGlider = ItemMeta.class.getMethod("isGlider"); } catch (NoSuchMethodException older) { isGlider = null; }
            gliderLooked = true;
        }
        return isGlider;
    }
}
