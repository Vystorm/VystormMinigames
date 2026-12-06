package at.esoren.vystormminigames.rules;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.elytra.CourseItems;
import at.esoren.vystormminigames.run.Contact;
import at.esoren.vystormminigames.run.RunManager;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

/**
 * The Bukkit side of {@link ElytraGuard} and of the elytra contacts, through Core's event stages. Only API that Paper,
 * Purpur and Spigot share from 1.20.6 on: rockets by the item in the hand used and by the rocket's attachment,
 * Riptide by the item and a reset after the (not cancellable) riptide event, knockback by Bukkit's event and, where
 * the server has it, Paper's own event looked up by name. Own launches and boosts are remembered for a few ticks so
 * the velocity rule lets exactly them through. Server thread.
 */
public final class ElytraListeners {
    /**
     * Knockback events, registered only where the class exists (never compiled against): Bukkit's (deprecated for
     * removal on Paper) and Paper's own.
     */
    static final java.util.List<String> KNOCKBACK_EVENTS = java.util.List.of("org.bukkit.event.entity.EntityKnockbackEvent", "io.papermc.paper.event.entity.EntityKnockbackEvent");
    /** How long a course-rocket use lets an attached firework through, and how long an own velocity is recognised. */
    static final long PASS_NANOS = 250_000_000L, OWN_VELOCITY_NANOS = 200_000_000L;
    static final Set<String> TRAPS = Set.of("COBWEB", "POWDER_SNOW", "SWEET_BERRY_BUSH");

    private final Plugin plugin;
    private final ElytraGuard guard;
    private final RunManager runs;
    private final LongSupplier clock;
    private Predicate<ItemStack> courseRocket = CourseItems::isCourseRocket;
    private Consumer<Player> told = player -> {};
    private final Map<UUID, Long> rocketPass = new ConcurrentHashMap<>();
    private final Map<UUID, Own> own = new ConcurrentHashMap<>();

    private record Own(Vec velocity, long at) {}

    public ElytraListeners(Plugin plugin, ElytraGuard guard, RunManager runs, LongSupplier nanoClock) {
        this.plugin = plugin;
        this.guard = guard;
        this.runs = runs;
        this.clock = nanoClock;
    }

    /** How a course rocket is recognised (tests replace it; items need a server). */
    void courseRocket(Predicate<ItemStack> test) { courseRocket = test; }

    /** Called with a runner whose rocket or movement item was refused (a message). */
    public void told(Consumer<Player> tell) { told = tell; }

    public void register(EventStages stages) {
        stages.handle(plugin, PlayerInteractEvent.class, EventStage.PROTECT, true, this::interact);
        stages.handle(plugin, ProjectileLaunchEvent.class, EventStage.PROTECT, this::launch);
        stages.handle(plugin, EntityToggleGlideEvent.class, EventStage.PROTECT, this::glideOff);
        stages.handle(plugin, EntityToggleGlideEvent.class, EventStage.OBSERVE, this::landed);
        stages.handle(plugin, EntityDamageEvent.class, EventStage.PROTECT, this::wallDamage);
        stages.handle(plugin, EntityDamageEvent.class, EventStage.ACT, true, this::wallHit);
        stages.handle(plugin, EntityDamageByEntityEvent.class, EventStage.PROTECT, this::hit);
        stages.handle(plugin, PlayerRiptideEvent.class, EventStage.OBSERVE, this::riptide);
        stages.handle(plugin, PlayerVelocityEvent.class, EventStage.PROTECT, this::velocity);
        stages.handle(plugin, PlayerMoveEvent.class, EventStage.OBSERVE, this::move);
        for (String name : KNOCKBACK_EVENTS) {
            Class<? extends Event> found = eventClass(name);
            if (found != null) stages.handle(plugin, found, EventStage.PROTECT, this::knockbackAny);
        }
    }

    /** A cancellable event class by name, or null on servers without it. */
    @SuppressWarnings("unchecked")
    static Class<? extends Event> eventClass(String name) {
        try {
            Class<?> found = Class.forName(name);
            return Event.class.isAssignableFrom(found) && Cancellable.class.isAssignableFrom(found) ? (Class<? extends Event>) found : null;
        } catch (ClassNotFoundException | LinkageError absent) { return null; }
    }

    // ------------------------------------------------------------------ own velocities

    /** An own launch or boost is about to be set on this player: the velocity rule lets it through. */
    public void ownVelocity(UUID player, Vec velocity) { own.put(player, new Own(velocity, clock.getAsLong())); }

    boolean isOwn(UUID player, Vector velocity) {
        Own o = own.get(player);
        if (o == null || clock.getAsLong() - o.at() > OWN_VELOCITY_NANOS) return false;
        return Math.abs(o.velocity().x() - velocity.getX()) < 1e-3 && Math.abs(o.velocity().y() - velocity.getY()) < 1e-3 && Math.abs(o.velocity().z() - velocity.getZ()) < 1e-3;
    }

    /** Forgets a player (quit, run end). */
    public void forget(UUID player) { own.remove(player); rocketPass.remove(player); }

    // ------------------------------------------------------------------ handlers

    public void interact(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        ItemStack item = event.getItem();
        if (item == null || !guard.elytraRunner(id)) return;
        Material type = item.getType();
        boolean allowed;
        if (type == Material.FIREWORK_ROCKET) {
            boolean course = courseRocket.test(item);
            allowed = guard.firework(id, course);
            if (allowed && course) rocketPass.put(id, clock.getAsLong());
        } else {
            allowed = guard.movementItem(id, type.name(), type == Material.TRIDENT && hasEnchantment(item, "riptide"));
        }
        if (allowed) return;
        event.setUseItemInHand(Event.Result.DENY);
        event.setCancelled(true);
        told.accept(player);
    }

    static boolean hasEnchantment(ItemStack item, String key) {
        for (var e : item.getEnchantments().keySet()) if (e.getKey().getKey().equals(key)) return true;
        return false;
    }

    /**
     * A rocket attached to an elytra runner stays only when the runner just used a course rocket the course allows
     * (or the course allows any rocket); one fired by someone else, from a dispenser or an untagged rocket is removed.
     * Wind charges shot by runners are refused unless the course allows movement items.
     */
    public void launch(ProjectileLaunchEvent event) {
        Entity entity = event.getEntity();
        if (entity instanceof Firework firework) {
            if (!(firework.getAttachedTo() instanceof Player player) || !guard.elytraRunner(player.getUniqueId())) return;
            UUID id = player.getUniqueId();
            Long pass = rocketPass.remove(id);
            boolean passed = pass != null && clock.getAsLong() - pass <= PASS_NANOS && firework.getShooter() == player;
            if (!guard.firework(id, passed)) event.setCancelled(true);
            return;
        }
        String type = entity.getType().name();
        if ((type.equals("WIND_CHARGE") || type.equals("BREEZE_WIND_CHARGE")) && entity instanceof Projectile projectile
                && projectile.getShooter() instanceof Player shooter && !guard.windCharge(shooter.getUniqueId())) event.setCancelled(true);
    }

    /** A glide ending in the air is kept on elytra courses (the course elytra cannot break). */
    public void glideOff(EntityToggleGlideEvent event) {
        if (event.isGliding() || !(event.getEntity() instanceof Player player)) return;
        if (guard.keepGliding(player.getUniqueId(), inAir(player))) event.setCancelled(true);
    }

    /** A glide that really ended on the ground or in water: the course's contact rule. */
    public void landed(EntityToggleGlideEvent event) {
        if (event.isGliding() || !(event.getEntity() instanceof Player player) || !guard.elytraRunner(player.getUniqueId())) return;
        Contact contact = player.isInWater() || inLava(player) ? Contact.WATER : Contact.GROUND;
        runs.contact(player.getUniqueId(), contact);
    }

    static boolean inAir(Player player) { return !player.isOnGround() && !player.isInWater() && !inLava(player); }

    static boolean inLava(Player player) {
        Block block = player.getLocation().getBlock();
        return block.getType() == Material.LAVA;
    }

    /** Flying into a wall: no damage for elytra runners (the reset follows in {@link #wallHit}). */
    public void wallDamage(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FLY_INTO_WALL && event.getEntity() instanceof Player player && guard.elytraRunner(player.getUniqueId()))
            event.setCancelled(true);
    }

    /** The wall hit itself: back to the last ring, with the wall penalty. */
    public void wallHit(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FLY_INTO_WALL && event.getEntity() instanceof Player player && guard.elytraRunner(player.getUniqueId()))
            runs.contact(player.getUniqueId(), Contact.WALL);
    }

    /** Hits on entities by elytra runners (the mace's wind burst comes from hits). */
    public void hit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player attacker && !guard.entityHit(attacker.getUniqueId())) event.setCancelled(true);
    }

    /** Riptide cannot be cancelled: a runner on a course without riptide is put back to the last ring. */
    public void riptide(PlayerRiptideEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (guard.elytraRunner(id) && !guard.movementItem(id, "TRIDENT", true)) runs.reset(id);
    }

    public void velocity(PlayerVelocityEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!guard.elytraRunner(id)) return;
        if (!guard.velocity(id, isOwn(id, event.getVelocity()))) event.setCancelled(true);
    }

    /** A knockback event (Bukkit's or Paper's), seen only through Bukkit types. */
    void knockbackAny(Event event) {
        if (!(event instanceof Cancellable cancellable) || !(event instanceof org.bukkit.event.entity.EntityEvent entityEvent)) return;
        if (entityEvent.getEntity() instanceof Player player && !guard.knockback(player.getUniqueId())) cancellable.setCancelled(true);
    }

    /** Cobwebs, powder snow and berry bushes (traps), water and lava at the feet or the body: one block look-up each. */
    public void move(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (event.getTo() == null || !guard.elytraRunner(player.getUniqueId())) return;
        Block feet = event.getTo().getBlock();
        Contact contact = contactAt(feet.getType().name());
        if (contact == null) contact = contactAt(feet.getRelative(0, 1, 0).getType().name());
        if (contact != null) runs.contact(player.getUniqueId(), contact);
    }

    static Contact contactAt(String material) {
        if (TRAPS.contains(material)) return Contact.TRAP;
        if (material.equals("WATER") || material.equals("LAVA") || material.equals("BUBBLE_COLUMN")) return Contact.WATER;
        return null;
    }
}
