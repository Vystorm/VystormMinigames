package at.esoren.vystormminigames.rules;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Rules;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ElytraGuardTest {
    final UUID flyer = UUID.randomUUID(), jumper = UUID.randomUUID(), outsider = UUID.randomUUID();
    final Map<UUID, ElytraSettings> elytra = new HashMap<>();
    final Map<UUID, Rules> rules = new HashMap<>();
    final ElytraGuard guard = new ElytraGuard(id -> Optional.ofNullable(elytra.get(id)), id -> Optional.ofNullable(rules.get(id)));

    ElytraGuardTest() {
        elytra.put(flyer, ElytraSettings.defaults());
        rules.put(flyer, Rules.elytraCourse());
        rules.put(jumper, Rules.classic());
    }

    @Test void fireworks_byModeOnElytraCourses_byRuleOnParkour() {
        assertFalse(guard.firework(flyer, false));
        assertFalse(guard.firework(flyer, true), "forbidden refuses course rockets too");
        elytra.put(flyer, ElytraSettings.defaults().with("fireworks", ElytraSettings.Fireworks.COURSE));
        assertTrue(guard.firework(flyer, true));
        assertFalse(guard.firework(flyer, false));
        elytra.put(flyer, ElytraSettings.defaults().with("fireworks", ElytraSettings.Fireworks.ALLOWED));
        assertTrue(guard.firework(flyer, false));
        assertFalse(guard.firework(jumper, false));
        rules.put(jumper, Rules.classic().with("fireworks", true));
        assertTrue(guard.firework(jumper, false));
        assertTrue(guard.firework(outsider, false));
    }

    @Test void movementItems_areRefusedUnderDefaults_andAllowedWithTheRule() {
        for (String item : new String[]{"WIND_CHARGE", "MACE", "IRON_SPEAR", "NETHERITE_SPEAR"}) {
            assertFalse(guard.movementItem(flyer, item, false), item);
            assertTrue(guard.movementItem(outsider, item, false), item);
            assertTrue(guard.movementItem(jumper, item, false), "parkour keeps the step 1 rules: " + item);
        }
        assertTrue(guard.movementItem(flyer, "BREAD", false));
        assertFalse(guard.movementItem(flyer, "TRIDENT", true), "riptide off");
        assertFalse(guard.windCharge(flyer));
        assertFalse(guard.entityHit(flyer), "mace bursts come from hits");
        elytra.put(flyer, ElytraSettings.defaults().with("movementItems", true));
        assertTrue(guard.movementItem(flyer, "WIND_CHARGE", false));
        assertTrue(guard.windCharge(flyer));
        assertTrue(guard.entityHit(flyer));
        rules.put(flyer, Rules.elytraCourse().with("riptide", true));
        assertTrue(guard.movementItem(flyer, "TRIDENT", true));
    }

    @Test void pushesAndVelocity_onlyOursOrWithTheRule_glideKeptOnlyInTheAir() {
        assertFalse(guard.knockback(flyer));
        assertTrue(guard.knockback(jumper), "parkour: knockback untouched here");
        assertTrue(guard.velocity(flyer, true));
        assertFalse(guard.velocity(flyer, false));
        assertTrue(guard.velocity(jumper, false));
        elytra.put(flyer, ElytraSettings.defaults().with("foreignPushes", true));
        assertTrue(guard.knockback(flyer));
        assertTrue(guard.velocity(flyer, false));
        assertTrue(guard.keepGliding(flyer, true));
        assertFalse(guard.keepGliding(flyer, false));
        assertFalse(guard.keepGliding(jumper, true));
    }

    @Test void stepOneRuleGuard_leavesRocketsOfElytraRunnersToTheElytraGuard() {
        RuleGuard ruleGuard = new RuleGuard(id -> Optional.ofNullable(rules.get(id)), elytra::containsKey);
        assertTrue(ruleGuard.firework(flyer));
        assertFalse(ruleGuard.firework(jumper));
        assertFalse(new RuleGuard(id -> Optional.ofNullable(rules.get(id))).firework(flyer), "the old constructor judges by the rule");
    }
}
