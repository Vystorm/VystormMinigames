package at.esoren.vystormminigames.elytra;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Boost;
import at.esoren.vystormminigames.course.Vec;
import org.junit.jupiter.api.Test;

class BoostsTest {
    static final Vec Z = new Vec(0, 0, 1);

    @Test void boostChain_neverExceedsCap() {
        for (double cap : new double[]{3.0, 3.5}) {
            Vec v = new Vec(0, 0, 3.0);
            for (int i = 0; i < 100; i++) {
                v = Boosts.apply(v, new Boost(Boost.Kind.FACING, 1.5), Z, Z, cap);
                assertTrue(v.length() <= cap + 1e-9, "cap " + cap + " ring " + i + ": " + v.length());
                v = Boosts.apply(v, new Boost(Boost.Kind.LOOK, 1.5), Z, new Vec(0, 1, 0), cap);
                assertTrue(v.length() <= cap + 1e-9, "cap " + cap + " look ring " + i);
            }
        }
        // restore never raises above its strength and never lowers
        assertEquals(1.5, Boosts.apply(new Vec(0, 0, 0.5), new Boost(Boost.Kind.RESTORE, 1.5), Z, Z, 3.0).length(), 1e-9);
        assertEquals(2.0, Boosts.apply(new Vec(0, 0, 2.0), new Boost(Boost.Kind.RESTORE, 1.5), Z, Z, 3.0).length(), 1e-9);
        Vec restored = Boosts.apply(new Vec(0.3, -0.4, 0), new Boost(Boost.Kind.RESTORE, 1.0), Z, Z, 3.0);
        assertEquals(1.0, restored.length(), 1e-9);
        assertEquals(0.6, restored.x(), 1e-9, "along the current direction");
        // a standing player is restored along the facing
        assertEquals(new Vec(0, 0, 1.2), Boosts.apply(Vec.ZERO, new Boost(Boost.Kind.RESTORE, 1.2), Z, Z, 3.0));
    }

    @Test void facingAddsAlongTheRing_lookAlongTheView_noneChangesNothing() {
        Vec v = new Vec(0, -0.1, 1.5);
        Vec facing = Boosts.apply(v, Boost.DEFAULT, Z, new Vec(1, 0, 0), 3.0);
        assertEquals(new Vec(0, -0.1, 1.8).minus(facing).length(), 0, 1e-9);
        Vec up = Boosts.apply(v, new Boost(Boost.Kind.LOOK, 0.5), Z, new Vec(0, 1, 0), 3.0);
        assertEquals(0.4, up.y(), 1e-9);
        assertEquals(1.5, up.z(), 1e-9, "look straight up adds only to vy");
        assertEquals(v, Boosts.apply(v, Boost.NONE, Z, Z, 3.0));
        Vec capped = Boosts.apply(new Vec(0, 0, 2.9), new Boost(Boost.Kind.FACING, 1.0), Z, Z, 3.0);
        assertEquals(3.0, capped.length(), 1e-9);
        assertEquals(new Vec(0, 0, 1.5), Boosts.launch(Z, 1.5));
        assertEquals(0, Boosts.launch(new Vec(0, 0, 2), 1.5).minus(new Vec(0, 0, 1.5)).length(), 1e-12, "facing is normalised");
    }
}
