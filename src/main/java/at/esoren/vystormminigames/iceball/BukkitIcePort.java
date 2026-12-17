package at.esoren.vystormminigames.iceball;

import at.esoren.vystormminigames.platform.Teleports;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.PlayerState;
import at.esoren.vystormminigames.session.Sessions;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.plugin.Plugin;

/**
 * The ice-ball engine's hands on a server. Joining saves the player through the shared {@link Sessions} (snapshot,
 * marker, then the inventory is put away: a crash or a quit gives everything back exactly once) and puts the player
 * into the arena in adventure mode. The round start gives the ice balls, the team armour and sets the health bar to
 * the arena's hearts, so the hearts a player has left are always the hearts shown. Hits are shown with the hurt
 * animation and Minecraft's freeze-hurt sound. Out players watch as spectators above the arena. In highscore rounds a
 * hit player stays in: the hurt animation, the freeze-hurt sound, a puff of snowflakes and a one-second glow (the hit
 * immunity) show the hit; the thrower hears the experience pickup. Server thread.
 */
public final class BukkitIcePort implements IceRounds.Port {
    private final Teleports teleports;
    private final Plugin plugin;
    private final Sessions sessions;
    private final Function<Player, PlayerPort> ports;
    private final IceTeams teams;
    private final Supplier<Material> weapon;
    private final Map<UUID, Course> afterRespawn = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> ownTeleport = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private Consumer<Player> saveFailed = p -> {};
    /** The arena of the restore that runs right now on this thread. */
    private final ThreadLocal<Course> restoring = new ThreadLocal<>();
    private at.esoren.vystormminigames.platform.Threads threads = at.esoren.vystormminigames.platform.Threads.INLINE;

    /**
     * Where player work runs: the engine ticks an arena on its region's thread; a player who stands in another region
     * (Folia) is handled on his own thread. On Paper, Purpur and Spigot everything runs at once, as before.
     */
    public void threads(at.esoren.vystormminigames.platform.Threads value) { threads = value == null ? at.esoren.vystormminigames.platform.Threads.INLINE : value; }

    /** Work for an online player on his thread (at once when this thread owns him). */
    private void forPlayer(UUID id, Consumer<Player> work) {
        Player player = plugin.getServer().getPlayer(id);
        if (player != null) threads.player(player, () -> work.accept(player));
    }

    public BukkitIcePort(Teleports teleports, Plugin plugin, Sessions sessions, Function<Player, PlayerPort> ports, IceTeams teams, Supplier<Material> weapon) {
        this.teleports = teleports;
        this.plugin = plugin;
        this.sessions = sessions;
        this.ports = ports;
        this.teams = teams;
        this.weapon = weapon;
    }

    public void saveFailed(Consumer<Player> tell) { saveFailed = tell; }

    private World world(Course arena) { return arena.world() == null ? null : plugin.getServer().getWorld(arena.world()); }

    private static Location at(World world, Course.Spot spot) {
        return new Location(world, spot.feet().x(), spot.feet().y(), spot.feet().z(), spot.yaw(), spot.pitch());
    }

    @Override public boolean enter(UUID id, Course arena, Course.Spot spawn) {
        Player player = plugin.getServer().getPlayer(id);
        World world = world(arena);
        if (player == null || world == null || player.isDead() || !threads.owns(player)) return false;
        try { sessions.begin(id, ports.apply(player), java.util.List.of()); }
        catch (RuntimeException failed) {
            if (!(failed instanceof Sessions.SessionException) && sessions.active(id)) sessions.end(id, ports.apply(player));
            plugin.getLogger().warning("Ice-ball arena " + arena.id() + ": " + failed.getMessage());
            saveFailed.accept(player);
            return false;
        }
        if (player.getGameMode() != GameMode.ADVENTURE) player.setGameMode(GameMode.ADVENTURE);
        teleport(player, at(world, spawn));
        return true;
    }

    @Override public void begin(UUID id, Course arena, Course.Spot spawn, int team, int halfHearts) {
        Player online = plugin.getServer().getPlayer(id);
        if (world(arena) == null || online == null) throw new IllegalStateException("player or world gone");
        forPlayer(id, player -> beginNow(player, arena, spawn, team, halfHearts));
    }

    private void beginNow(Player player, Course arena, Course.Spot spawn, int team, int halfHearts) {
        World world = world(arena);
        if (world == null) return;
        var inventory = player.getInventory();
        inventory.clear();
        give(player, arena.ice().projectiles());
        inventory.setHeldItemSlot(0);
        if (team > 0) {
            inventory.setHelmet(dyed(Material.LEATHER_HELMET, team));
            inventory.setChestplate(dyed(Material.LEATHER_CHESTPLATE, team));
            teams.join(player, team);
        }
        if (player.getGameMode() != GameMode.ADVENTURE) player.setGameMode(GameMode.ADVENTURE);
        player.setFoodLevel(20);
        player.setSaturation(0f);
        player.setFireTicks(0);
        player.setFreezeTicks(0);
        health(player, halfHearts);
        teleport(player, at(world, spawn));
        sound(player, "minecraft:entity.player.levelup", 0.6f, 1.6f);
    }

    private static ItemStack dyed(Material type, int team) {
        ItemStack item = new ItemStack(type);
        if (item.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(IceTeams.color(team));
            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void give(Player player, int amount) {
        Material m = weapon.get();
        int max = Math.max(1, m.getMaxStackSize());
        while (amount > 0) {
            int n = Math.min(max, amount);
            for (ItemStack rest : player.getInventory().addItem(new ItemStack(m, n)).values()) player.getWorld().dropItem(player.getLocation(), rest);
            amount -= n;
        }
    }

    /** The health bar shows the hearts left (capped at the player's maximum health). */
    private static void health(Player player, int halfHearts) {
        var attribute = at.esoren.vystormminigames.session.BukkitPlayerPort.attribute("max_health");
        var instance = attribute == null ? null : player.getAttribute(attribute);
        double max = instance == null ? 20 : instance.getValue();
        player.setHealth(Math.max(0.5, Math.min(max, halfHearts)));
    }

    @Override public void hearts(UUID id, int halfHearts, UUID shooter) {
        forPlayer(id, player -> {
            health(player, halfHearts);
            try { player.playHurtAnimation(0f); } catch (RuntimeException | LinkageError none) { /* older server */ }
            player.getWorld().playSound(player.getLocation(), "minecraft:entity.player.hurt_freeze", 1f, 1f);
        });
        if (shooter != null) forPlayer(shooter, by -> sound(by, "minecraft:entity.arrow.hit_player", 0.6f, 1.2f));
    }

    @Override public boolean eliminated(UUID id, Course arena) {
        Player player = plugin.getServer().getPlayer(id);
        if (player == null || threads.owns(player)) return eliminatedNow(id, arena);
        // out somewhere else (Folia): decided now, done on his thread
        boolean watches = !player.isDead();
        threads.player(player, () -> eliminatedNow(id, arena));
        return watches;
    }

    private boolean eliminatedNow(UUID id, Course arena) {
        Player player = plugin.getServer().getPlayer(id);
        if (player == null) return false;
        if (player.isDead()) { afterRespawn.put(id, arena); return false; }
        player.getWorld().playSound(player.getLocation(), "minecraft:block.glass.break", 1f, 0.8f);
        teams.leave(player);
        player.getInventory().clear();
        player.setGameMode(GameMode.SPECTATOR);
        watch(player, arena);
        return true;
    }

    /** Puts a spectator above the middle of the arena. */
    public void watch(Player player, Course arena) {
        World world = world(arena);
        if (world == null) return;
        Vec min = arena.regionMin(), max = arena.regionMax();
        Location at = new Location(world, (min.x() + max.x() + 1) / 2, Math.min(max.y(), min.y() + 8), (min.z() + max.z() + 1) / 2, 0f, 60f);
        teleport(player, at);
    }

    @Override public void restore(UUID id, Course arena) {
        // a player who is offline keeps the snapshot; Sessions.onJoin gives it back at the next join
        forPlayer(id, player -> {
            if (player.isDead()) { afterRespawn.put(id, arena); return; }
            afterRespawn.remove(id);
            teams.leave(player);
            Course before = restoring.get();
            restoring.set(arena);
            try { if (sessions.active(id)) sessions.end(id, ports.apply(player)); }
            finally { restoring.set(before); }
        });
    }

    @Override public void refill(UUID id, Course arena, int amount) {
        forPlayer(id, player -> {
            give(player, amount);
            player.getWorld().playSound(player.getLocation(), "minecraft:entity.item.pickup", 0.8f, 0.9f);
        });
    }

    @Override public void scored(UUID id, UUID shooter, int points) {
        forPlayer(id, player -> {
            try { player.playHurtAnimation(0f); } catch (RuntimeException | LinkageError none) { /* older server */ }
            player.getWorld().playSound(player.getLocation(), "minecraft:entity.player.hurt_freeze", 1f, 1.2f);
            player.getWorld().spawnParticle(org.bukkit.Particle.SNOWFLAKE, player.getLocation().add(0, 1.1, 0), 14, 0.3, 0.45, 0.3, 0.02);
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.GLOWING,
                    (int) (IceRounds.HIT_IMMUNITY_NANOS / 50_000_000L), 0, false, false, false));
        });
        if (shooter != null) forPlayer(shooter, by -> sound(by, "minecraft:entity.experience_orb.pickup", 0.7f, 1.3f));
    }

    @Override public void topUp(UUID id, Course arena, int upTo) {
        forPlayer(id, player -> {
            Material m = weapon.get();
            int held = 0;
            for (ItemStack item : player.getInventory().getStorageContents()) if (item != null && item.getType() == m) held += item.getAmount();
            if (held < upTo) give(player, 1);
        });
    }

    private static void sound(Player player, String sound, float volume, float pitch) {
        player.playSound(player.getLocation(), sound, volume, pitch);
    }

    public boolean waitsForRespawn(UUID id) { return afterRespawn.containsKey(id); }

    public void respawned(UUID id) {
        Course arena = afterRespawn.remove(id);
        if (arena != null) restore(id, arena);
    }

    /** Where a restored player stands: the arena's exit point when it has one, else where the player joined from. */
    public PlayerState place(UUID id, PlayerState saved) {
        Course arena = restoring.get();
        if (arena == null || saved == null || arena.exit().isEmpty() || arena.world() == null) return saved;
        Course.Exit exit = arena.exit().get();
        return saved.at(arena.world(), exit.feet().x(), exit.feet().y(), exit.feet().z(), exit.yaw(), exit.pitch());
    }

    public void teleport(Player player, Location to) {
        ownTeleport.add(player.getUniqueId());
        try { MoveAdapter.teleportClean(teleports, player, to); }
        finally { ownTeleport.remove(player.getUniqueId()); }
    }

    public boolean ownTeleport(UUID id) { return ownTeleport.contains(id) || Teleports.landing(id); }
}
