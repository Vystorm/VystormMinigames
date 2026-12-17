package at.esoren.vystormminigames.rules;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.run.Run;
import at.esoren.vystormminigames.run.RunManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Fixed course effects come back when they expire or something removes them during a run, and never after the run:
 * the re-apply waits for the next tick and then checks that the same run still goes on.
 */
class FixedEffectsTest {
    static final Map<String, Object> SPEED = Map.of("effect", "minecraft:speed", "duration", 200, "amplifier", 1, "ambient", false);
    final UUID id = UUID.randomUUID();
    final Map<UUID, Rules> rules = new HashMap<>();
    final RunManager runs = mock(RunManager.class);
    final Run run = mock(Run.class);
    final List<Runnable> nextTick = new ArrayList<>();
    final List<String> given = new ArrayList<>();
    Player player;
    RuleListeners listeners;

    @BeforeEach void setUp() {
        rules.put(id, Rules.classic().with("effects", Rules.Effects.FIXED).with("fixedEffects", List.of(SPEED)));
        when(runs.run(id)).thenReturn(Optional.of(run));
        listeners = new RuleListeners(Vystorm.vystorm_core.compat.InventoryCompatInterface.DEFAULT,
                EventStageTesting.plugin("VystormMinigames"), new RuleGuard(u -> Optional.ofNullable(rules.get(u))), runs, l -> l, (p, k) -> {});
        listeners.nextTick(nextTick::add);
        listeners.effectGiver((p, map) -> given.add(String.valueOf(map.get("effect"))));
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOnline()).thenReturn(true);
    }

    /** A removal of this effect type (the event's type cannot be built without a server, so the handler gets the key). */
    void removed(String key) { listeners.effectRemoved(player, key); }

    EntityPotionEffectEvent milkEvent() {
        EntityPotionEffectEvent event = mock(EntityPotionEffectEvent.class);
        when(event.getEntity()).thenReturn(player);
        when(event.getCause()).thenReturn(EntityPotionEffectEvent.Cause.MILK);
        when(event.getAction()).thenReturn(EntityPotionEffectEvent.Action.CLEARED);
        return event;
    }

    void tick() { List<Runnable> due = List.copyOf(nextTick); nextTick.clear(); due.forEach(Runnable::run); }

    @Test void arenaRenewalRequiresTheSameActiveRound() {
        when(runs.run(id)).thenReturn(Optional.empty());
        Object[] round = {new Object()};
        listeners.arenas(p -> false, p -> round[0]);
        removed("minecraft:speed");
        tick();
        assertEquals(List.of("minecraft:speed"), given);
        removed("minecraft:speed");
        round[0] = null;
        tick();
        assertEquals(List.of("minecraft:speed"), given);
    }

    @Test void expiredFixedEffect_isGivenAgainOnTheNextTick() {
        removed("minecraft:speed");
        assertEquals(List.of(), given, "not inside the event");
        tick();
        assertEquals(List.of("minecraft:speed"), given);
    }

    @Test void removedByACommandOrClearedByAPlugin_isGivenAgain() {
        removed("minecraft:speed");
        removed("speed");
        tick();
        assertEquals(List.of("minecraft:speed", "minecraft:speed"), given);
    }

    @Test void milk_isRefused_soNothingIsRemoved() {
        EntityPotionEffectEvent milk = milkEvent();
        listeners.effect(milk);
        verify(milk).setCancelled(true);
        tick();
        assertEquals(List.of(), given, "nothing was removed, nothing to give");
    }

    @Test void runEndedBeforeTheNextTick_theRestoredStateWins() {
        removed("minecraft:speed");
        when(runs.run(id)).thenReturn(Optional.empty());
        tick();
        assertEquals(List.of(), given);
    }

    @Test void aNewRunStartedBeforeTheNextTick_getsNothingFromTheOldOne() {
        removed("minecraft:speed");
        when(runs.run(id)).thenReturn(Optional.of(mock(Run.class)));
        tick();
        assertEquals(List.of(), given);
    }

    @Test void otherEffects_clearedCourses_nonRunners_andOurOwnRemovals_areLeftAlone() {
        removed("minecraft:jump_boost");
        rules.put(id, Rules.classic());
        removed("minecraft:speed");
        rules.remove(id);
        removed("minecraft:speed");
        tick();
        assertEquals(List.of(), given);
    }

    @Test void guard_matchesKeysWithAndWithoutNamespace() {
        Rules fixed = rules.get(id);
        assertTrue(RuleGuard.fixedEffect(fixed, "minecraft:speed").isPresent());
        assertTrue(RuleGuard.fixedEffect(fixed, "SPEED").isPresent());
        assertTrue(RuleGuard.fixedEffect(fixed, "minecraft:slowness").isEmpty());
        RuleGuard guard = new RuleGuard(u -> Optional.ofNullable(rules.get(u)));
        assertTrue(guard.reapply(id, "minecraft:speed", false));
        assertFalse(guard.reapply(id, "minecraft:speed", true), "our own removal");
        assertFalse(guard.reapply(UUID.randomUUID(), "minecraft:speed", false), "not a runner");
    }
}
