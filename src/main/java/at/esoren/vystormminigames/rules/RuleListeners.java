package at.esoren.vystormminigames.rules;

import Vystorm.vystorm_core.compat.InventoryCompatInterface;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.run.Run;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.session.BukkitPlayerPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;

/**
 * The Bukkit side of {@link RuleGuard}, registered through Core's event stages: denials at PROTECT, the damage rule at
 * ADJUST (lethal damage becomes a reset with full health, never a death). Only API Paper, Purpur and Spigot share
 * from 1.20.6 on: gliding by the glide toggle, rockets by the item in either hand and by the rocket's attachment,
 * Riptide through the kit (the riptide event cannot be cancelled). Server thread.
 */
public final class RuleListeners {
    private final InventoryCompatInterface inventory;
    private final Plugin plugin;
    private final RuleGuard guard;
    private final RunManager runs;
    private final Function<String, String> commandResolver;
    private final BiConsumer<Player, String> notify;
    /** True while we add the course's own effects. */
    private final Map<Player, Long> interactionHints = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /** Our own effect is being given on this thread (each player's thread on Folia). */
    private final ThreadLocal<Boolean> applyingOwn = ThreadLocal.withInitial(() -> false);
    private java.util.function.Predicate<UUID> arenaLethal = id -> false;
    private Function<UUID, Object> arenaSession = id -> null;
    public void arenas(java.util.function.Predicate<UUID> eliminate, Function<UUID, Object> session) {
        arenaLethal = eliminate;
        arenaSession = session;
    }
    private Consumer<Runnable> nextTick = Runnable::run;
    private java.util.function.BiConsumer<Player, Runnable> playerTick = (player, task) -> nextTick.accept(task);
    private BiConsumer<Player, Map<String, Object>> effectGiver = (player, map) -> player.addPotionEffect(new PotionEffect(map));

    /**
     * @param commandResolver maps a typed label (lower case, without slash and namespace) to the command's real label
     * @param notify tells a player a language key (an action was refused)
     */
    public RuleListeners(InventoryCompatInterface inventory, Plugin plugin,
            RuleGuard guard, RunManager runs, Function<String, String> commandResolver, BiConsumer<Player, String> notify) {
        this.inventory = inventory;
        this.plugin = plugin;
        this.guard = guard;
        this.runs = runs;
        this.commandResolver = commandResolver;
        this.notify = notify;
    }

    public void register(EventStages stages) {
        stages.handle(plugin, EntityToggleGlideEvent.class, EventStage.PROTECT, this::glide);
        stages.handle(plugin, PlayerInteractEvent.class, EventStage.PROTECT, true, this::interact);
        stages.handle(plugin, ProjectileLaunchEvent.class, EventStage.PROTECT, this::launch);
        stages.handle(plugin, EntityPotionEffectEvent.class, EventStage.PROTECT, this::effect);
        stages.handle(plugin, PlayerTeleportEvent.class, EventStage.PROTECT, this::teleport);
        stages.handle(plugin, EntityDamageEvent.class, EventStage.ADJUST, this::damage);
        stages.handle(plugin, VehicleEnterEvent.class, EventStage.PROTECT, this::vehicle);
        stages.handle(plugin, PlayerCommandPreprocessEvent.class, EventStage.PROTECT, this::command);
        stages.handle(plugin, PlayerDropItemEvent.class, EventStage.PROTECT, this::drop);
        stages.handle(plugin, EntityPickupItemEvent.class, EventStage.PROTECT, this::pickup);
        stages.handle(plugin, InventoryClickEvent.class, EventStage.PROTECT, this::click);
        stages.handle(plugin, InventoryDragEvent.class, EventStage.PROTECT, this::drag);
        stages.handle(plugin, PlayerInteractEntityEvent.class, EventStage.PROTECT, this::interactEntity);
        stages.handle(plugin, PlayerToggleFlightEvent.class, EventStage.PROTECT, this::flight);
        stages.handle(plugin, PlayerGameModeChangeEvent.class, EventStage.PROTECT, this::gameMode);
    }

    private static <E extends Event & org.bukkit.event.Cancellable> void deny(E event) { event.setCancelled(true); }

    // ------------------------------------------------------------------ handlers

    public void glide(EntityToggleGlideEvent event) {
        if (!(event.getEntity() instanceof Player player) || !event.isGliding()) return;
        if (guard.glide(player.getUniqueId())) return;
        deny(event);
        player.setGliding(false);
    }

    public void interact(PlayerInteractEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!guard.runner(id)) return;
        ItemStack item = event.getItem();
        if (item != null && item.getType() == Material.FIREWORK_ROCKET && !guard.firework(id)) {
            event.setUseItemInHand(Event.Result.DENY);
            deny(event);
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK || event.getAction() == Action.PHYSICAL) {
            if (event.getClickedBlock() != null && !guard.interact(id, event.getClickedBlock().getType().name())) {
                long now = System.nanoTime();
                Long last = interactionHints.get(event.getPlayer());
                if (last == null || now - last >= 3_000_000_000L) {
                    notify.accept(event.getPlayer(), "interaction-hint");
                    interactionHints.put(event.getPlayer(), now);
                }
                event.setUseInteractedBlock(Event.Result.DENY);
                deny(event);
            }
        }
    }

    /** A rocket boosting a runner (fired from the off hand, a dispenser, another player) is removed. */
    public void launch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof Firework firework)) return;
        Entity attached = firework.getAttachedTo();
        if (attached instanceof Player player && !guard.firework(player.getUniqueId())) deny(event);
    }

    public void effect(EntityPotionEffectEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        EntityPotionEffectEvent.Action action = event.getAction();
        boolean adds = action == EntityPotionEffectEvent.Action.ADDED || action == EntityPotionEffectEvent.Action.CHANGED;
        boolean milk = event.getCause() == EntityPotionEffectEvent.Cause.MILK;
        if ((adds || milk) && !guard.effect(player.getUniqueId(), event.getCause().name(), applyingOwn.get())) { deny(event); return; }
        boolean removes = action == EntityPotionEffectEvent.Action.REMOVED || action == EntityPotionEffectEvent.Action.CLEARED;
        if (removes && event.getModifiedType() != null) effectRemoved(player, event.getModifiedType().getKey().toString());
    }

    /** An effect of this type ({@code minecraft:speed}) was removed from the player (expired, cleared, removed). */
    void effectRemoved(Player player, String effectKey) { reapplyLater(player, effectKey); }

    /**
     * A fixed course effect that expired or was removed comes back on the next tick (not inside the event), and only if
     * the same run still goes on then: after the run the restored state wins.
     */
    private void reapplyLater(Player player, String effectKey) {
        UUID id = player.getUniqueId();
        if (!guard.reapply(id, effectKey, applyingOwn.get())) return;
        Optional<Map<String, Object>> effect = guard.rulesOf(id).flatMap(rules -> RuleGuard.fixedEffect(rules, effectKey));
        Run run = runs.run(id).orElse(null);
        Object arena = run == null ? arenaSession.apply(id) : null;
        if (effect.isEmpty() || run == null && arena == null) return;
        playerTick.accept(player, () -> {
            if (!player.isOnline() || runs.run(id).orElse(null) != run || (arena != null && arenaSession.apply(id) != arena)) return;
            applyingOwn.set(true);
            try { effectGiver.accept(player, effect.get()); }
            catch (RuntimeException unknown) { /* an effect this server does not have */ }
            finally { applyingOwn.set(false); }
        });
    }

    /** Runs a task on the next server tick (the plugin's task group; tests collect them). */
    public void nextTick(Consumer<Runnable> later) { nextTick = later; playerTick = (player, task) -> later.accept(task); }

    /** Runs a task for a player on his next tick, on his thread (Folia: his region). */
    public void nextTickFor(java.util.function.BiConsumer<org.bukkit.entity.Player, Runnable> later) { playerTick = later; }

    /** Gives one effect from its Bukkit map (replaced in tests, where effect types need a server). */
    void effectGiver(BiConsumer<Player, Map<String, Object>> giver) { effectGiver = giver; }

    public void teleport(PlayerTeleportEvent event) {
        if (!guard.teleport(event.getPlayer().getUniqueId(), event.getCause().name())) {
            deny(event);
            notify.accept(event.getPlayer(), "rule.pearls");
        }
    }

    /** Damage by the course's rule; lethal damage that is allowed becomes a reset with full health. */
    public void damage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        UUID id = victim.getUniqueId();
        if (event instanceof EntityDamageByEntityEvent hit) {
            Player attacker = attacker(hit.getDamager());
            if (attacker != null && !guard.pvp(attacker.getUniqueId(), id)) { deny(event); return; }
        }
        if (!guard.runner(id)) return;
        if (!guard.damage(id, event.getCause().name())) { deny(event); return; }
        if (event.getFinalDamage() >= victim.getHealth() + victim.getAbsorptionAmount()) {
            deny(event);
            if (arenaLethal.test(id)) return;
            runs.reset(id);
            victim.setHealth(maxHealth(victim));
            victim.setFireTicks(0);
            victim.setFallDistance(0f);
        }
    }

    private static Player attacker(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) return shooter;
        return null;
    }

    public void vehicle(VehicleEnterEvent event) {
        if (event.getEntered() instanceof Player player && !guard.mount(player.getUniqueId())) deny(event);
    }

    public void command(PlayerCommandPreprocessEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!guard.runner(id)) return;
        String label = label(event.getMessage());
        String resolved = commandResolver.apply(label);
        if (!guard.command(id, resolved == null ? label : resolved)) {
            deny(event);
            notify.accept(event.getPlayer(), "rule.command");
        }
    }

    /** The typed label: first word without slash, lower case, without a namespace. */
    static String label(String message) {
        String m = message == null ? "" : message.strip();
        if (m.startsWith("/")) m = m.substring(1);
        int space = m.indexOf(' ');
        String label = (space < 0 ? m : m.substring(0, space)).toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        return colon < 0 ? label : label.substring(colon + 1);
    }

    public void drop(PlayerDropItemEvent event) { if (!guard.dropOrMove(event.getPlayer().getUniqueId())) deny(event); }

    public void pickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && !guard.dropOrMove(player.getUniqueId())) deny(event);
    }

    /** Inside the own inventory a runner may sort; any other open inventory, the crafting grid and drops are refused. */
    public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || guard.dropOrMove(player.getUniqueId())) return;
        boolean own = inventory.top(event.getView()).getType() == InventoryType.CRAFTING;
        InventoryType.SlotType slot = event.getSlotType();
        boolean crafting = slot == InventoryType.SlotType.CRAFTING || slot == InventoryType.SlotType.RESULT;
        boolean outside = slot == InventoryType.SlotType.OUTSIDE || event.getAction().name().startsWith("DROP");
        if (!own || crafting || outside) deny(event);
    }

    public void drag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || guard.dropOrMove(player.getUniqueId())) return;
        if (inventory.top(event.getView()).getType() != InventoryType.CRAFTING) { deny(event); return; }
        int top = inventory.top(event.getView()).getSize();
        for (int raw : event.getRawSlots()) if (raw < top) { deny(event); return; }
    }

    /** Item frames, armour stands, villagers, animals: not during a run. */
    public void interactEntity(PlayerInteractEntityEvent event) {
        if (guard.runner(event.getPlayer().getUniqueId())) deny(event);
    }

    public void flight(PlayerToggleFlightEvent event) {
        if (event.isFlying() && !guard.flight(event.getPlayer().getUniqueId())) deny(event);
    }

    public void gameMode(PlayerGameModeChangeEvent event) {
        if (!guard.gameMode(event.getPlayer().getUniqueId())) deny(event);
    }

    // ------------------------------------------------------------------ course effects, kit, visibility

    /** Gives the course's fixed effects (effects rule FIXED); our own adds pass the effect rule. */
    public void applyFixedEffects(Player player, Rules rules) {
        if (rules.effects() != Rules.Effects.FIXED) return;
        applyingOwn.set(true);
        try {
            for (Map<String, Object> map : rules.fixedEffects()) {
                try { effectGiver.accept(player, map); } catch (RuntimeException unknown) { /* an effect this server does not have */ }
            }
        } finally { applyingOwn.set(false); }
    }

    /** A kit filter: removes Riptide from kit items unless the rules (asked when the kit is given) allow it. */
    public static UnaryOperator<ItemStack> kitFilter(Supplier<Rules> rules) { return kitFilter(rules, RuleListeners::stripRiptide); }

    static UnaryOperator<ItemStack> kitFilter(Supplier<Rules> rules, UnaryOperator<ItemStack> strip) {
        return item -> {
            Rules r = rules.get();
            return r == null || r.riptide() ? item : strip.apply(item);
        };
    }

    /** The item without Riptide (looked up by key, so no enchantment registry is needed). */
    public static ItemStack stripRiptide(ItemStack item) {
        if (item == null) return null;
        removeKeyed(item.getEnchantments().keySet(), "riptide", item::removeEnchantment);
        return item;
    }

    /** The item without the enchantment of this key (without namespace), looked up by key. */
    public static ItemStack stripEnchantment(ItemStack item, String key) {
        if (item == null) return null;
        removeKeyed(item.getEnchantments().keySet(), key, item::removeEnchantment);
        return item;
    }

    /** Calls {@code remove} for every entry whose key (without namespace) is {@code key}; returns how many. */
    static <K extends org.bukkit.Keyed> int removeKeyed(java.util.Collection<K> entries, String key, java.util.function.Consumer<K> remove) {
        List<K> found = new ArrayList<>();
        for (K e : entries) if (e.getKey().getKey().equals(key)) found.add(e);
        found.forEach(remove);
        return found.size();
    }

    static double maxHealth(Player player) {
        Attribute attribute = BukkitPlayerPort.attribute("max_health");
        AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
        return instance == null ? 20 : instance.getValue();
    }
}
