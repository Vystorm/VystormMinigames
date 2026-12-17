package at.esoren.vystormminigames.rules;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.run.RunManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The rule handlers called by Core's real stage dispatcher together with a second plugin: a refused action is denied
 * at PROTECT before the other plugin's ACT handler runs; non-runners are never touched.
 */
class RuleListenersStagesTest {
    final UUID runnerId = UUID.randomUUID(), outsiderId = UUID.randomUUID();
    final Map<UUID, Rules> rules = new java.util.HashMap<>();
    final RunManager runs = mock(RunManager.class);
    final List<String> told = new ArrayList<>();
    final List<String> calls = new ArrayList<>();
    final Plugin other = EventStageTesting.plugin("AnotherPlugin");
    RuleListeners listeners;
    EventStageTesting stages;

    @BeforeEach void setUp() {
        rules.put(runnerId, Rules.classic());
        Plugin plugin = EventStageTesting.plugin("VystormMinigames");
        listeners = new RuleListeners(Vystorm.vystorm_core.compat.InventoryCompatInterface.DEFAULT,
                plugin, new RuleGuard(id -> Optional.ofNullable(rules.get(id))), runs, label -> label, (p, key) -> told.add(key));
        stages = EventStageTesting.detached();
        stages.handle(other, PlayerTeleportEvent.class, EventStage.ACT, event -> calls.add("act " + event.getCause()));
        listeners.register(stages.stages());
    }

    static Player player(UUID id) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        return player;
    }

    @Test void everyHandlerIsRegisteredAtItsStage() {
        EventStageTesting fresh = EventStageTesting.detached();
        listeners.register(fresh.stages());
        Map<Class<? extends org.bukkit.event.Event>, EventStage> expected = Map.ofEntries(
                Map.entry(org.bukkit.event.entity.EntityToggleGlideEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.player.PlayerInteractEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.entity.ProjectileLaunchEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.entity.EntityPotionEffectEvent.class, EventStage.PROTECT),
                Map.entry(PlayerTeleportEvent.class, EventStage.PROTECT),
                Map.entry(EntityDamageEvent.class, EventStage.ADJUST),
                Map.entry(VehicleEnterEvent.class, EventStage.PROTECT),
                Map.entry(PlayerCommandPreprocessEvent.class, EventStage.PROTECT),
                Map.entry(PlayerDropItemEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.entity.EntityPickupItemEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.inventory.InventoryClickEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.inventory.InventoryDragEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.player.PlayerInteractEntityEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.player.PlayerToggleFlightEvent.class, EventStage.PROTECT),
                Map.entry(org.bukkit.event.player.PlayerGameModeChangeEvent.class, EventStage.PROTECT));
        for (var entry : expected.entrySet()) {
            List<EventStages.Registration> handlers = fresh.handlers(entry.getKey());
            assertEquals(1, handlers.size(), entry.getKey().getSimpleName());
            assertEquals(entry.getValue(), handlers.get(0).stage(), entry.getKey().getSimpleName());
        }
        assertTrue(fresh.handlers(org.bukkit.event.player.PlayerInteractEvent.class).get(0).receivesCancelled(), "air clicks arrive cancelled");
    }

    @Test void pearlOfARunner_isDeniedAtProtectBeforeAnotherPluginActs() {
        PlayerTeleportEvent event = stages.fire(new PlayerTeleportEvent(player(runnerId), new Location(null, 0, 64, 0), new Location(null, 20, 64, 0), PlayerTeleportEvent.TeleportCause.ENDER_PEARL));
        assertTrue(event.isCancelled());
        assertEquals(List.of(), calls);
        assertEquals(List.of("rule.pearls"), told);
        PlayerTeleportEvent outsider = stages.fire(new PlayerTeleportEvent(player(outsiderId), new Location(null, 0, 64, 0), new Location(null, 20, 64, 0), PlayerTeleportEvent.TeleportCause.ENDER_PEARL));
        assertFalse(outsider.isCancelled());
        assertEquals(List.of("act ENDER_PEARL"), calls);
        rules.put(runnerId, Rules.classic().with("pearls", true));
        assertFalse(stages.fire(new PlayerTeleportEvent(player(runnerId), new Location(null, 0, 64, 0), new Location(null, 20, 64, 0), PlayerTeleportEvent.TeleportCause.ENDER_PEARL)).isCancelled());
    }

    @Test void dropsVehiclesAndCommands_areRefusedForRunnersOnly() {
        assertTrue(stages.fire(new PlayerDropItemEvent(player(runnerId), mock(Item.class))).isCancelled());
        assertFalse(stages.fire(new PlayerDropItemEvent(player(outsiderId), mock(Item.class))).isCancelled());
        assertTrue(stages.fire(new VehicleEnterEvent(mock(Vehicle.class), player(runnerId))).isCancelled());
        assertFalse(stages.fire(new VehicleEnterEvent(mock(Vehicle.class), player(outsiderId))).isCancelled());
        assertTrue(stages.fire(new PlayerCommandPreprocessEvent(player(runnerId), "/spawn", new HashSet<>())).isCancelled());
        assertFalse(stages.fire(new PlayerCommandPreprocessEvent(player(runnerId), "/games leave", new HashSet<>())).isCancelled());
        assertFalse(stages.fire(new PlayerCommandPreprocessEvent(player(outsiderId), "/spawn", new HashSet<>())).isCancelled());
    }

    @Test void lethalArenaDamageEliminatesWithoutRefillingHealth() {
        rules.put(runnerId, Rules.classic().with("damage", Rules.Damage.ON));
        Player victim = player(runnerId);
        when(victim.getHealth()).thenReturn(2.0);
        java.util.List<UUID> eliminated = new java.util.ArrayList<>();
        listeners.arenas(eliminated::add, id -> null);
        var hit = damage(victim, EntityDamageEvent.DamageCause.FALL, 5);
        listeners.damage(hit);
        verify(hit).setCancelled(true);
        assertEquals(List.of(runnerId), eliminated);
        verify(victim, never()).setHealth(anyDouble());
        verify(runs, never()).reset(any());
    }

    @Test void lethalDamage_isTurnedIntoAReset() {
        rules.put(runnerId, Rules.classic().with("damage", Rules.Damage.ON));
        Player victim = player(runnerId);
        when(victim.getHealth()).thenReturn(2.0);
        EntityDamageEvent lethal = damage(victim, EntityDamageEvent.DamageCause.FALL, 5);
        listeners.damage(lethal);
        verify(lethal).setCancelled(true);
        verify(runs).reset(runnerId);
        verify(victim).setHealth(anyDouble());

        EntityDamageEvent light = damage(victim, EntityDamageEvent.DamageCause.FALL, 1);
        listeners.damage(light);
        verify(light, never()).setCancelled(true);
        verify(runs, times(1)).reset(runnerId);
    }

    @Test void damageOff_isCancelledWithoutReset_outsidersAreNotTouched() {
        EntityDamageEvent fall = damage(player(runnerId), EntityDamageEvent.DamageCause.FALL, 30);
        listeners.damage(fall);
        verify(fall).setCancelled(true);
        verify(runs, never()).reset(any());
        EntityDamageEvent outsider = damage(player(outsiderId), EntityDamageEvent.DamageCause.FALL, 30);
        listeners.damage(outsider);
        verify(outsider, never()).setCancelled(anyBoolean());
    }

    /**
     * Enchantment cannot be mocked without a server (its constants need the registry), so the two halves are tested
     * apart: the filter strips exactly when Riptide is off, and the key match removes Riptide and nothing else.
     */
    @Test void kitTridentWithRiptide_isStrippedOfRiptideWhenRiptideIsOff() {
        ItemStack trident = mock(ItemStack.class);
        List<ItemStack> stripped = new ArrayList<>();
        assertSame(trident, RuleListeners.kitFilter(Rules::classic, item -> { stripped.add(item); return item; }).apply(trident));
        assertEquals(List.of(trident), stripped, "riptide off: stripped");
        stripped.clear();
        RuleListeners.kitFilter(() -> Rules.classic().with("riptide", true), item -> { stripped.add(item); return item; }).apply(trident);
        assertEquals(List.of(), stripped, "riptide on: untouched");

        org.bukkit.Keyed riptide = keyed("riptide"), loyalty = keyed("loyalty"), channeling = keyed("channeling");
        List<org.bukkit.Keyed> removed = new ArrayList<>();
        assertEquals(1, RuleListeners.removeKeyed(List.of(loyalty, riptide, channeling), "riptide", removed::add));
        assertEquals(List.of(riptide), removed);
    }

    private static org.bukkit.Keyed keyed(String key) {
        org.bukkit.Keyed k = mock(org.bukkit.Keyed.class);
        when(k.getKey()).thenReturn(NamespacedKey.minecraft(key));
        return k;
    }

    private static EntityDamageEvent damage(Player victim, EntityDamageEvent.DamageCause cause, double amount) {
        EntityDamageEvent event = mock(EntityDamageEvent.class);
        when(event.getEntity()).thenReturn(victim);
        when(event.getCause()).thenReturn(cause);
        when(event.getFinalDamage()).thenReturn(amount);
        return event;
    }
}
