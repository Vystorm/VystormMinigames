package at.esoren.vystormminigames.spleef;

import at.esoren.vystormminigames.platform.Teleports;
import at.esoren.vystormminigames.platform.Threads;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.PlayerState;
import at.esoren.vystormminigames.session.Sessions;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The round engine's hands on a server. A round start saves the player through the shared {@link Sessions} (snapshot
 * file, then marker, then the inventory: a crash or a quit gives everything back exactly once), gives the arena kit,
 * the arena tool and snowballs, survival, and puts the player on the spawn. An out player watches as a spectator
 * inside the arena (switch "spectators in spleef") or gets everything back at once. A dead player is restored after
 * the respawn. Floor blocks are written without physics; the arena's floor chunks stay loaded (plugin chunk tickets)
 * from a round start until the floor is whole again. Work for a player runs on his thread and block writes on their
 * chunk's thread (see {@link #threads}).
 */
public final class BukkitRoundPort implements SpleefRounds.Port {
    private final Teleports teleports;
    private final Plugin plugin;
    private final Sessions sessions;
    private final Function<Player, PlayerPort> ports;
    private final FloorStore floors;
    private final Function<String, Optional<FloorTemplate>> templates;
    private final BooleanSupplier spectators;
    private final Map<String, BlockData> blockData = new java.util.concurrent.ConcurrentHashMap<>();
    /** Players to restore after their respawn (a dead player cannot be restored or teleported). */
    private final Map<UUID, Course> afterRespawn = new java.util.concurrent.ConcurrentHashMap<>();
    /** Players we teleport right now (spawns, watch point): not a foreign teleport. */
    private final Set<UUID> ownTeleport = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private BiConsumer<Player, Course> prepare = (p, c) -> {}, unprepare = (p, c) -> {};
    private Consumer<Player> saveFailed = p -> {};
    /** The arena of the restore that runs right now on this thread (where the restored player stands: its exit point if set). */
    private final ThreadLocal<Course> restoring = new ThreadLocal<>();
    private Threads threads = Threads.INLINE;
    private Consumer<UUID> beginFailed = id -> {};

    /**
     * Where player and block work runs. The engine ticks an arena on its region's thread; a player who stands in
     * another region (Folia) is started, put out and given back on his own thread, a block outside the region is
     * written on its chunk's thread. On Paper, Purpur and Spigot everything runs at once, as before.
     */
    public void threads(Threads value) { threads = value == null ? Threads.INLINE : value; }

    /** A round start handed to the player's thread failed (see {@link SpleefRounds#beginFailed}). */
    public void onBeginFailed(Consumer<UUID> sink) { beginFailed = sink == null ? id -> {} : sink; }

    public BukkitRoundPort(Teleports teleports, Plugin plugin, Sessions sessions, Function<Player, PlayerPort> ports, FloorStore floors,
                           Function<String, Optional<FloorTemplate>> templates, BooleanSupplier spectators) {
        this.teleports = teleports;
        this.plugin = plugin;
        this.sessions = sessions;
        this.ports = ports;
        this.floors = floors;
        this.templates = templates;
        this.spectators = spectators;
    }

    /** Course effects, pushing and hidden players at a round start, and their end. */
    public void prepare(BiConsumer<Player, Course> start, BiConsumer<Player, Course> end) { prepare = start; unprepare = end; }

    public void saveFailed(Consumer<Player> tell) { saveFailed = tell; }

    private Server server() { return plugin.getServer(); }

    @Override public boolean begin(UUID id, Course arena, Course.Exit spawn) {
        Player player = server().getPlayer(id);
        if (player == null || threads.owns(player)) return beginNow(id, arena, spawn);
        // he stands in another region (Folia): the start runs on his thread; until he stands on the spawn his moves
        // from the old place do not count
        Teleports.hold(id);
        threads.player(player, () -> {
            boolean began = false;
            try { began = beginNow(id, arena, spawn); }
            catch (RuntimeException failed) { plugin.getLogger().warning("Spleef " + arena.id() + ": " + failed); }
            finally { Teleports.release(id); }
            if (!began) beginFailed.accept(id);
        });
        return true;
    }

    private boolean beginNow(UUID id, Course arena, Course.Exit spawn) {
        Player player = server().getPlayer(id);
        World world = arena.world() == null ? null : server().getWorld(arena.world());
        if (player == null || world == null || player.isDead()) return false;
        int reserved = arena.spleef().snowballs() > 0 ? 2 : 1;
        if (arena.rules().kit().size() > 36 - reserved) {
            saveFailed.accept(player);
            plugin.getLogger().warning("Spleef kit exceeds available slots in " + arena.id());
            return false;
        }
        try {
            var port = ports.apply(player);
            sessions.begin(id, port, java.util.List.of());
            var inventory = player.getInventory();
            inventory.setItem(0, ArenaTool.tool(arena.spleef().floorMaterials()));
            if (reserved == 2) inventory.setItem(1, ArenaTool.snowballs(arena.spleef().snowballs()));
            port.giveKit(arena.rules().kit());
        }
        catch (RuntimeException failed) {
            if (!(failed instanceof Sessions.SessionException) && sessions.active(id)) sessions.end(id, ports.apply(player));
            plugin.getLogger().warning("Spleef " + arena.id() + ": " + failed.getMessage());
            saveFailed.accept(player);
            return false;
        }
        var inventory = player.getInventory();
        inventory.setHeldItemSlot(0);
        if (player.getGameMode() != GameMode.SURVIVAL) player.setGameMode(GameMode.SURVIVAL);
        teleport(player, new Location(world, spawn.feet().x(), spawn.feet().y(), spawn.feet().z(), spawn.yaw(), spawn.pitch()));
        prepare.accept(player, arena);
        return true;
    }

    @Override public boolean eliminated(UUID id, Course arena) {
        Player player = server().getPlayer(id);
        if (player == null || threads.owns(player)) return eliminatedNow(id, arena);
        // he is out somewhere else (Folia): what happens is decided now, done on his thread
        boolean watches = !player.isDead() && spectators.getAsBoolean();
        threads.player(player, () -> eliminatedNow(id, arena));
        return watches;
    }

    private boolean eliminatedNow(UUID id, Course arena) {
        Player player = server().getPlayer(id);
        if (player == null) return false;
        if (player.isDead()) { afterRespawn.put(id, arena); return false; }
        unprepare.accept(player, arena);
        if (!spectators.getAsBoolean()) { restore(id, arena); return false; }
        player.setGameMode(GameMode.SPECTATOR);
        watch(player, arena);
        return true;
    }

    /** Puts a spectator above the middle of the arena's top floor layer. */
    public void watch(Player player, Course arena) {
        Location at = watchPoint(arena);
        if (at != null) teleport(player, at);
    }

    /** Above the middle of the top floor layer (the middle of the region without a floor). */
    public Location watchPoint(Course arena) {
        World world = arena.world() == null ? null : server().getWorld(arena.world());
        if (world == null) return null;
        Optional<FloorTemplate> floor = templates.apply(arena.id());
        Vec centre;
        if (floor.isPresent()) {
            FloorTemplate.Box top = floor.get().layers().get(0);
            centre = new Vec((top.minX() + top.maxX() + 1) / 2.0, Math.min(top.minY() + 6, arena.regionMax().y()), (top.minZ() + top.maxZ() + 1) / 2.0);
        } else centre = arena.regionMin().plus(arena.regionMax()).scale(0.5);
        return new Location(world, centre.x(), centre.y(), centre.z(), 0f, 60f);
    }

    @Override public void restore(UUID id, Course arena) {
        Player player = server().getPlayer(id);
        if (player == null) return;   // the snapshot stays; Sessions.onJoin gives it back at the next join
        threads.player(player, () -> restoreNow(player, id, arena));
    }

    private void restoreNow(Player player, UUID id, Course arena) {
        if (player.isDead()) { afterRespawn.put(id, arena); return; }
        afterRespawn.remove(id);
        unprepare.accept(player, arena);
        Course before = restoring.get();
        restoring.set(arena);
        try { sessions.end(id, ports.apply(player)); }
        finally { restoring.set(before); }
    }

    /** Whether a player waits for the respawn to be restored. */
    public boolean waitsForRespawn(UUID id) { return afterRespawn.containsKey(id); }

    /** The player respawned: restore now if a restore waited for it (the caller runs this one tick after the respawn). */
    public void respawned(UUID id) {
        Course arena = afterRespawn.remove(id);
        if (arena != null) restore(id, arena);
    }

    /**
     * Where a restored spleef player stands: the arena's exit point when it has one (the lobby), else where the
     * player was when the round started. Only while this port restores; everyone else is left as saved.
     */
    public PlayerState place(UUID id, PlayerState saved) {
        Course arena = restoring.get();
        if (arena == null || saved == null || arena.exit().isEmpty() || arena.world() == null) return saved;
        Course.Exit exit = arena.exit().get();
        return saved.at(arena.world(), exit.feet().x(), exit.feet().y(), exit.feet().z(), exit.yaw(), exit.pitch());
    }

    @Override public boolean spawnClear(Course arena, Vec feet) {
        World world = server().getWorld(arena.world());
        if (world == null) return false;
        int x = (int) Math.floor(feet.x()), y = (int) Math.floor(feet.y()), z = (int) Math.floor(feet.z());
        if (!threads.owns(new Location(world, x, y, z))) return true;   // another region's blocks (Folia): taken as clear
        return world.getBlockAt(x, y - 1, z).getType().isSolid()
                && world.getBlockAt(x, y, z).isPassable() && world.getBlockAt(x, y + 1, z).isPassable();
    }

    @Override public boolean worldLoaded(Course arena) {
        return arena.world() != null && server().getWorld(arena.world()) != null;
    }

    @Override public void block(Course arena, int x, int y, int z, String data) {
        World world = arena.world() == null ? null : server().getWorld(arena.world());
        if (world == null) return;
        BlockData value = blockData.computeIfAbsent(data, d -> {
            try { return server().createBlockData(d); } catch (IllegalArgumentException unknown) { return Material.AIR.createBlockData(); }
        });
        threads.place(new Location(world, x, y, z), () -> world.getBlockAt(x, y, z).setBlockData(value, false));
    }

    @Override public void marker(String arena, boolean round) {
        floors.marker(arena, round);
        templates.apply(arena).ifPresent(floor -> tickets(arena, floor, round));
    }

    private final Map<String, String> worlds = new java.util.concurrent.ConcurrentHashMap<>();

    /** The world of an arena (tickets are added and removed in the same world). */
    public void world(String arena, String world) { if (world != null) worlds.put(arena, world); }

    private void tickets(String arena, FloorTemplate floor, boolean add) {
        World world = worlds.get(arena) == null ? null : server().getWorld(worlds.get(arena));
        if (world == null) return;
        for (int[] chunk : floor.chunks()) {
            int cx = chunk[0], cz = chunk[1];
            threads.place(new Location(world, cx << 4, 0, cz << 4), () -> {
                try {
                    if (add) world.addPluginChunkTicket(cx, cz, plugin);
                    else world.removePluginChunkTicket(cx, cz, plugin);
                } catch (RuntimeException ignored) { /* a world that went away */ }
            });
        }
    }

    /** Teleports as our own (the listeners do not take it as leaving). */
    public void teleport(Player player, Location to) {
        ownTeleport.add(player.getUniqueId());
        try { MoveAdapter.teleportClean(teleports, player, to); }
        finally { ownTeleport.remove(player.getUniqueId()); }
    }

    public boolean ownTeleport(UUID id) { return ownTeleport.contains(id) || Teleports.landing(id); }
}
