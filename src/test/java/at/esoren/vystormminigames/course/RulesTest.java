package at.esoren.vystormminigames.course;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RulesTest {
    @Test void classic_hasTheDocumentedValues() {
        Rules r = Rules.classic();
        assertFalse(r.elytra());
        assertFalse(r.fireworks());
        assertEquals(Rules.Effects.CLEARED, r.effects());
        assertFalse(r.pearls());
        assertFalse(r.riptide());
        assertEquals(Rules.Damage.OFF, r.damage());
        assertFalse(r.pvp());
        assertFalse(r.pushing());
        assertFalse(r.interactRedstone());
        assertFalse(r.hidePlayers());
        assertFalse(r.anyOrder());
        assertEquals(0, r.resetPenaltyMillis());
        assertEquals(0, r.timeLimitSeconds());
        assertTrue(r.startByWalking());
        assertTrue(r.restartOnStart());
        assertEquals(List.of(), r.allowedCommands());
        assertEquals(Rules.FinishCommands.FIRST, r.finishMode());
        assertEquals(0, r.finishCooldownSeconds());
        assertEquals(List.of(), r.finishCommands());
        assertEquals(List.of(), r.kit());
        assertEquals(List.of(), r.fixedEffects());
    }

    @Test void timingFingerprint_changesWithTimingRules() {
        String base = Rules.classic().timingFingerprint();
        assertNotEquals(base, Rules.classic().with("pearls", true).timingFingerprint());
        assertNotEquals(base, Rules.classic().with("elytra", true).timingFingerprint());
        assertNotEquals(base, Rules.classic().with("fireworks", true).timingFingerprint());
        assertNotEquals(base, Rules.classic().with("effects", Rules.Effects.FIXED).timingFingerprint());
        assertNotEquals(base, Rules.classic().with("riptide", true).timingFingerprint());
        assertNotEquals(base, Rules.classic().with("anyOrder", true).timingFingerprint());
        assertNotEquals(base, Rules.classic().with("resetPenaltyMillis", 5000).timingFingerprint());
        assertNotEquals(base, Rules.classic().with("kit", List.of(Map.of("type", "ENDER_PEARL", "amount", 2))).timingFingerprint());
        assertNotEquals(base, Rules.classic().with("fixedEffects", List.of(Map.of("effect", "speed", "amplifier", 1))).timingFingerprint());
    }

    @Test void timingFingerprint_ignoresRulesThatDoNotAffectTimes() {
        String base = Rules.classic().timingFingerprint();
        assertEquals(base, Rules.classic().with("hidePlayers", true).timingFingerprint());
        assertEquals(base, Rules.classic().with("timeLimitSeconds", 120).timingFingerprint());
        assertEquals(base, Rules.classic().with("finishCommands", List.of("give {player} diamond 1")).timingFingerprint());
        assertEquals(base, Rules.classic().with("finishMode", Rules.FinishCommands.EVERY).timingFingerprint());
        assertEquals(base, Rules.classic().with("startByWalking", false).timingFingerprint());
    }

    @Test void kitFingerprint_doesNotDependOnMapOrder() {
        Map<String, Object> a = new java.util.LinkedHashMap<>(), b = new java.util.LinkedHashMap<>();
        a.put("type", "BREAD"); a.put("amount", 3);
        b.put("amount", 3); b.put("type", "BREAD");
        assertEquals(Rules.classic().with("kit", List.of(a)).timingFingerprint(), Rules.classic().with("kit", List.of(b)).timingFingerprint());
    }

    @Test void with_rejectsUnknownNamesAndWrongTypes() {
        assertThrows(IllegalArgumentException.class, () -> Rules.classic().with("flying", true));
        assertThrows(IllegalArgumentException.class, () -> Rules.classic().with("pearls", 3));
    }
}
