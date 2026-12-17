package at.esoren.vystormminigames.session;

import at.esoren.vystormminigames.platform.Teleports;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;

/**
 * The real player behind {@link PlayerPort}. Only API that Paper, Purpur and Spigot share from 1.20.6 on: items through
 * {@code ItemStack.serialize()}, attributes looked up by key in both spellings. Server thread.
 */
public final class BukkitPlayerPort implements PlayerPort {
    /** Tag on every kit item. */
    public static final NamespacedKey KIT = NamespacedKey.fromString("minigames:kit");
    /** Marker in the player's data: the id of the open snapshot. */
    public static final NamespacedKey MARKER = NamespacedKey.fromString("minigames:run");

    private final Teleports teleports;
    private final Player player;
    /** Changes a kit item before it is given (e.g. strips Riptide); identity by default. */
    private final UnaryOperator<ItemStack> kitFilter;

    public BukkitPlayerPort(Teleports teleports, Player player) { this(teleports, player, UnaryOperator.identity()); }

    public BukkitPlayerPort(Teleports teleports, Player player, UnaryOperator<ItemStack> kitFilter) {
        this.teleports = teleports;
        this.player = player;
        this.kitFilter = kitFilter;
    }

    @Override public PlayerState capture() {
        PlayerInventory inv = player.getInventory();
        Location at = player.getLocation();
        List<Map<String, Object>> effects = new ArrayList<>();
        for (PotionEffect effect : player.getActivePotionEffects()) effects.add(effect.serialize());
        return new PlayerState(items(inv.getStorageContents()), items(inv.getArmorContents()), item(inv.getItemInOffHand()),
                inv.getHeldItemSlot(), item(player.getItemOnCursor()), player.getLevel(), player.getExp(), player.getHealth(),
                player.getFoodLevel(), player.getSaturation(), player.getExhaustion(), player.getAbsorptionAmount(),
                player.getRemainingAir(), player.getFireTicks(), player.getFreezeTicks(), effects, player.getGameMode().name(),
                player.getAllowFlight(), player.isFlying(), player.getWalkSpeed(), player.getFlySpeed(),
                at.getWorld() == null ? null : at.getWorld().getName(), at.getX(), at.getY(), at.getZ(), at.getYaw(), at.getPitch());
    }

    @Override public void apply(PlayerState s) {
        PlayerInventory inv = player.getInventory();
        ItemStack[] storage = stacks(s.inventory(), inv.getStorageContents().length, "inventory");
        ItemStack[] armour = stacks(s.armour(), inv.getArmorContents().length, "armour");
        ItemStack offHand = stack(s.offHand(), "off-hand");
        ItemStack cursor = stack(s.cursor(), "cursor");
        World world = s.world() == null ? null : Bukkit.getWorld(s.world());
        if (world == null) throw new IllegalStateException("Cannot return player to saved destination in " + s.world());
        // synchronous where the server can (the answer is known here, as always); Folia: the teleport lands later, and
        // the rest of the state is set meanwhile on this (the player's) thread
        boolean[] returned = {false};
        var moved = teleports.teleport(player, new Location(world, s.x(), s.y(), s.z(), s.yaw(), s.pitch()), ok -> {
            if (!ok && returned[0]) Bukkit.getLogger().warning("[VystormMinigames] Could not return " + player.getName() + " to the saved place in " + s.world() + ".");
        });
        returned[0] = true;
        if (moved.isDone() && !Boolean.TRUE.equals(moved.getNow(false)))
            throw new IllegalStateException("Cannot return player to saved destination in " + s.world());
        inv.setStorageContents(storage);
        inv.setArmorContents(armour);
        inv.setItemInOffHand(offHand);
        inv.setHeldItemSlot(Math.max(0, Math.min(8, s.heldSlot())));
        player.setItemOnCursor(cursor);
        player.setLevel(s.xpLevel());
        player.setExp(Math.max(0f, Math.min(1f, s.xpProgress())));
        player.setFoodLevel(s.food());
        player.setSaturation(s.saturation());
        player.setExhaustion(s.exhaustion());
        player.setRemainingAir(s.air());
        player.setFireTicks(s.fireTicks());
        player.setFreezeTicks(s.freezeTicks());
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) player.removePotionEffect(effect.getType());
        for (Map<String, Object> map : s.effects()) {
            try { player.addPotionEffect(new PotionEffect(map)); } catch (RuntimeException unknownEffect) { /* an effect this server no longer has */ }
        }
        player.setHealth(Math.max(0.5, Math.min(maxHealth(), s.health())));
        player.setAbsorptionAmount(Math.max(0, s.absorption()));
        try { player.setGameMode(GameMode.valueOf(s.gameMode())); } catch (IllegalArgumentException unknown) { player.setGameMode(GameMode.SURVIVAL); }
        player.setAllowFlight(s.allowFlight());
        player.setFlying(s.allowFlight() && s.flying());
        player.setWalkSpeed(clampSpeed(s.walkSpeed()));
        player.setFlySpeed(clampSpeed(s.flySpeed()));
        player.setFallDistance(0f);

    }

    @Override public void clearForRun() {
        PlayerInventory inv = player.getInventory();
        inv.clear();
        inv.setArmorContents(new ItemStack[inv.getArmorContents().length]);
        inv.setItemInOffHand(null);
        player.setItemOnCursor(null);
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) player.removePotionEffect(effect.getType());
        player.setFireTicks(0);
        player.setFreezeTicks(0);
        player.setGliding(false);
        player.setFlying(false);
        player.setAllowFlight(false);
        if (player.getGameMode() != GameMode.ADVENTURE) player.setGameMode(GameMode.ADVENTURE);
        player.setHealth(maxHealth());
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setExhaustion(0f);
        player.setAbsorptionAmount(0);
        player.setRemainingAir(player.getMaximumAir());
        player.setWalkSpeed(0.2f);
        player.setFlySpeed(0.1f);
        player.setFallDistance(0f);
    }

    @Override public void giveKit(List<Map<String, Object>> kit) {
        PlayerInventory inv = player.getInventory();
        for (Map<String, Object> map : kit) {
            ItemStack course = at.esoren.vystormminigames.elytra.CourseItems.build(map);
            if (course != null) {
                // the course elytra is worn; the chest slot is empty after clearForRun unless the kit filled it
                if ("chest".equals(map.get("slot")) && (inv.getChestplate() == null || inv.getChestplate().getType().isAir())) inv.setChestplate(course);
                else inv.addItem(course);
                continue;
            }
            ItemStack item;
            try { item = kitFilter.apply(ItemStack.deserialize(map)); } catch (RuntimeException unreadable) { continue; }
            if (item == null || item.getType().isAir()) continue;
            if (Boolean.TRUE.equals(map.get("vmg-wear-glider")) && at.esoren.vystormminigames.elytra.CourseItems.isGlider(item))
                inv.setChestplate(tagKit(item));
            else inv.addItem(tagKit(item));
        }
    }

    /** The item with the kit tag. */
    public static ItemStack tagKit(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(KIT, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    public static boolean isKit(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(KIT, PersistentDataType.BYTE);
    }

    @Override public void stripKitItems() {
        PlayerInventory inv = player.getInventory();
        ItemStack[] contents = inv.getStorageContents();
        for (int i = 0; i < contents.length; i++) if (isKit(contents[i])) contents[i] = null;
        inv.setStorageContents(contents);
        ItemStack[] armour = inv.getArmorContents();
        for (int i = 0; i < armour.length; i++) if (isKit(armour[i])) armour[i] = null;
        inv.setArmorContents(armour);
        if (isKit(inv.getItemInOffHand())) inv.setItemInOffHand(null);
        if (isKit(player.getItemOnCursor())) player.setItemOnCursor(null);
    }

    @Override public Optional<String> marker() {
        return Optional.ofNullable(player.getPersistentDataContainer().get(MARKER, PersistentDataType.STRING));
    }

    @Override public void setMarker(String snapshotId) { player.getPersistentDataContainer().set(MARKER, PersistentDataType.STRING, snapshotId); }

    @Override public void clearMarker() { player.getPersistentDataContainer().remove(MARKER); }

    @Override public void savePlayerData() { player.saveData(); }

    // ------------------------------------------------------------------ helpers

    /** The max health attribute, looked up by key in both spellings (1.20.6: generic.max_health, 1.21.3+: max_health). */
    double maxHealth() {
        Attribute attribute = attribute("max_health");
        AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
        return instance == null ? 20 : instance.getValue();
    }

    /** An attribute by its key, trying the newer and the older spelling. */
    public static Attribute attribute(String key) {
        try {
            for (String name : new String[]{key, "generic." + key, "player." + key}) {
                Attribute found = Registry.ATTRIBUTE.get(NamespacedKey.minecraft(name));
                if (found != null) return found;
            }
        } catch (RuntimeException | LinkageError noRegistry) { /* no server (tests) */ }
        return null;
    }

    private static float clampSpeed(float speed) { return Math.max(-1f, Math.min(1f, speed)); }

    static Map<String, Object> item(ItemStack item) { return item == null || item.getType().isAir() ? Map.of() : item.serialize(); }

    static List<Map<String, Object>> items(ItemStack[] items) {
        List<Map<String, Object>> out = new ArrayList<>(items.length);
        for (ItemStack item : items) out.add(item(item));
        return out;
    }

    static ItemStack stack(Map<String, Object> map, String slot) {
        if (map == null || map.isEmpty()) return null;
        try {
            ItemStack item = ItemStack.deserialize(map);
            if (item == null || item.getType().isAir()) throw new IllegalArgumentException("empty decoded item");
            return item;
        } catch (RuntimeException unreadable) {
            throw new IllegalArgumentException("Unreadable saved item in " + slot, unreadable);
        }
    }

    static ItemStack[] stacks(List<Map<String, Object>> maps, int size, String section) {
        ItemStack[] out = new ItemStack[size];
        for (int i = 0; i < maps.size(); i++) {
            ItemStack item = stack(maps.get(i), section + "[" + i + "]");
            if (i < size) out[i] = item;
            else if (item != null) throw new IllegalArgumentException("No destination slot for " + section + "[" + i + "]");
        }
        return out;
    }
}
