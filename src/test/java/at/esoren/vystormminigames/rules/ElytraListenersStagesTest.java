package at.esoren.vystormminigames.rules;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.Contact;
import at.esoren.vystormminigames.run.RunManager;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The elytra handlers with mocked players and items (items without a server: the course-rocket test is replaced). */
class ElytraListenersStagesTest {
    final UUID runnerId = UUID.randomUUID(), friendId = UUID.randomUUID();
    final Map<UUID, ElytraSettings> elytra = new HashMap<>();
    final RunManager runs = mock(RunManager.class);
    final AtomicLong clock = new AtomicLong(1_000_000_000L);
    ElytraListeners listeners;
    int told;

    @BeforeEach void setUp() {
        elytra.put(runnerId, ElytraSettings.defaults().with("fireworks", ElytraSettings.Fireworks.COURSE));
        ElytraGuard guard = new ElytraGuard(id -> Optional.ofNullable(elytra.get(id)), id -> elytra.containsKey(id) ? Optional.of(Rules.elytraCourse()) : Optional.empty());
        listeners = new ElytraListeners(EventStageTesting.plugin("VystormMinigames"), guard, runs, clock::get);
        listeners.courseRocket(item -> item.getAmount() == 7);   // "tagged" rockets have amount 7 in this test
        listeners.told(p -> told++);
    }

    static Player player(UUID id) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        return player;
    }

    static ItemStack item(Material type, int amount) {
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(type);
        when(item.getAmount()).thenReturn(amount);
        when(item.getEnchantments()).thenReturn(Map.of());
        return item;
    }

    PlayerInteractEvent use(Player player, ItemStack item, EquipmentSlot hand) {
        PlayerInteractEvent event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, item, null, BlockFace.SELF, hand);
        listeners.interact(event);
        return event;
    }

    /** Air clicks arrive cancelled (no block); what counts is whether the item use was denied. */
    static boolean denied(PlayerInteractEvent event) { return event.useItemInHand() == org.bukkit.event.Event.Result.DENY; }

    ProjectileLaunchEvent rocket(Player attachedTo, Player shooter) {
        Firework firework = mock(Firework.class);
        when(firework.getAttachedTo()).thenReturn(attachedTo);
        when(firework.getShooter()).thenReturn(shooter);
        when(firework.getType()).thenReturn(EntityType.FIREWORK_ROCKET);
        ProjectileLaunchEvent event = new ProjectileLaunchEvent(firework);
        listeners.launch(event);
        return event;
    }

    @Test void courseRocketsOnly_tagPasses_offHandForeignAndUntaggedRefused() {
        Player runner = player(runnerId), friend = player(friendId);
        assertTrue(denied(use(runner, item(Material.FIREWORK_ROCKET, 1), EquipmentSlot.OFF_HAND)), "untagged rocket in the off hand");
        assertTrue(denied(use(runner, item(Material.FIREWORK_ROCKET, 1), EquipmentSlot.HAND)), "untagged rocket in the main hand");
        assertEquals(2, told);
        assertTrue(rocket(runner, runner).isCancelled(), "a rocket attached without a course-rocket use is removed");
        assertFalse(denied(use(runner, item(Material.FIREWORK_ROCKET, 7), EquipmentSlot.OFF_HAND)), "a course rocket from the off hand");
        assertFalse(rocket(runner, runner).isCancelled(), "its firework stays");
        assertTrue(rocket(runner, runner).isCancelled(), "the pass is used up by one firework");
        use(runner, item(Material.FIREWORK_ROCKET, 7), EquipmentSlot.HAND);
        assertTrue(rocket(runner, friend).isCancelled(), "a rocket a friend fires at the runner");
        use(runner, item(Material.FIREWORK_ROCKET, 7), EquipmentSlot.HAND);
        clock.addAndGet(ElytraListeners.PASS_NANOS + 1);
        assertTrue(rocket(runner, runner).isCancelled(), "a pass is short");
        assertFalse(rocket(friend, friend).isCancelled(), "rockets of other players are not touched");
        elytra.put(runnerId, ElytraSettings.defaults());
        assertTrue(denied(use(runner, item(Material.FIREWORK_ROCKET, 7), EquipmentSlot.HAND)), "forbidden refuses course rockets too");
    }

    @Test void movementItems_areRefusedForElytraRunners() {
        for (Material m : new Material[]{Material.valueOf("WIND_CHARGE"), Material.valueOf("MACE")})
            assertTrue(denied(use(player(runnerId), item(m, 1), EquipmentSlot.HAND)), m.name());
        assertFalse(denied(use(player(friendId), item(Material.valueOf("WIND_CHARGE"), 1), EquipmentSlot.HAND)));
        assertFalse(denied(use(player(runnerId), item(Material.BREAD, 1), EquipmentSlot.HAND)));
        Player runner = player(runnerId);
        EntityDamageByEntityEvent hit = mock(EntityDamageByEntityEvent.class);
        when(hit.getDamager()).thenReturn(runner);
        when(hit.getEntity()).thenReturn(mock(Zombie.class));
        listeners.hit(hit);
        verify(hit).setCancelled(true);
    }

    @Test void glideOffInTheAir_isCancelled_onTheGround_reportsGround() {
        Player runner = player(runnerId);
        when(runner.isOnGround()).thenReturn(false);
        Location at = mock(Location.class);
        Block air = mock(Block.class);
        when(air.getType()).thenReturn(Material.AIR);
        when(at.getBlock()).thenReturn(air);
        when(runner.getLocation()).thenReturn(at);
        EntityToggleGlideEvent off = new EntityToggleGlideEvent(runner, false);
        listeners.glideOff(off);
        assertTrue(off.isCancelled());
        when(runner.isOnGround()).thenReturn(true);
        EntityToggleGlideEvent landing = new EntityToggleGlideEvent(runner, false);
        listeners.glideOff(landing);
        assertFalse(landing.isCancelled());
        listeners.landed(landing);
        verify(runs).contact(runnerId, Contact.GROUND);
        when(runner.isInWater()).thenReturn(true);
        listeners.landed(new EntityToggleGlideEvent(runner, false));
        verify(runs).contact(runnerId, Contact.WATER);
        EntityToggleGlideEvent start = new EntityToggleGlideEvent(runner, true);
        listeners.glideOff(start);
        assertFalse(start.isCancelled());
    }

    @Test void wallHit_isNoDamage_andAWallContact() {
        Player runner = player(runnerId), other = player(friendId);
        EntityDamageEvent wall = mock(EntityDamageEvent.class);
        when(wall.getCause()).thenReturn(EntityDamageEvent.DamageCause.FLY_INTO_WALL);
        when(wall.getEntity()).thenReturn(runner);
        listeners.wallDamage(wall);
        verify(wall).setCancelled(true);
        listeners.wallHit(wall);
        verify(runs).contact(runnerId, Contact.WALL);
        EntityDamageEvent friend = mock(EntityDamageEvent.class);
        when(friend.getCause()).thenReturn(EntityDamageEvent.DamageCause.FLY_INTO_WALL);
        when(friend.getEntity()).thenReturn(other);
        listeners.wallDamage(friend);
        verify(friend, never()).setCancelled(anyBoolean());
    }

    @Test void ownBoostVelocityPasses_foreignVelocityIsCancelled() {
        Player runner = player(runnerId);
        listeners.ownVelocity(runnerId, new Vec(0, 0.1, 1.8));
        PlayerVelocityEvent ours = new PlayerVelocityEvent(runner, new Vector(0, 0.1, 1.8));
        listeners.velocity(ours);
        assertFalse(ours.isCancelled());
        PlayerVelocityEvent foreign = new PlayerVelocityEvent(runner, new Vector(0, 2, 0));
        listeners.velocity(foreign);
        assertTrue(foreign.isCancelled());
        clock.addAndGet(ElytraListeners.OWN_VELOCITY_NANOS + 1);
        PlayerVelocityEvent late = new PlayerVelocityEvent(runner, new Vector(0, 0.1, 1.8));
        listeners.velocity(late);
        assertTrue(late.isCancelled(), "an own velocity is recognised only for a moment");
        PlayerVelocityEvent outsider = new PlayerVelocityEvent(player(friendId), new Vector(0, 2, 0));
        listeners.velocity(outsider);
        assertFalse(outsider.isCancelled());
    }

    @Test void trapsAndWater_areContactsByBlockName() {
        assertEquals(Contact.TRAP, ElytraListeners.contactAt("COBWEB"));
        assertEquals(Contact.TRAP, ElytraListeners.contactAt("POWDER_SNOW"));
        assertEquals(Contact.WATER, ElytraListeners.contactAt("LAVA"));
        assertNull(ElytraListeners.contactAt("STONE"));
    }

    @Test void everyHandlerIsRegistered_knockbackByClassName() {
        EventStageTesting fresh = EventStageTesting.detached();
        listeners.register(fresh.stages());
        assertEquals(EventStage.PROTECT, fresh.handlers(ProjectileLaunchEvent.class).get(0).stage());
        assertTrue(fresh.handlers(PlayerInteractEvent.class).get(0).receivesCancelled(), "air clicks arrive cancelled");
        assertEquals(List.of(EventStage.PROTECT, EventStage.OBSERVE), fresh.handlers(EntityToggleGlideEvent.class).stream().map(r -> r.stage()).sorted().toList());
        assertEquals(1, fresh.handlers(PlayerVelocityEvent.class).size());
        for (String name : ElytraListeners.KNOCKBACK_EVENTS) {
            Class<? extends org.bukkit.event.Event> found = ElytraListeners.eventClass(name);
            if (found != null) assertEquals(1, fresh.handlers(found).size(), name);
        }
        assertNull(ElytraListeners.eventClass("io.papermc.paper.event.NoSuchEvent"));
    }
}
