package at.esoren.vystormminigames.elytra;

import at.esoren.vystormminigames.course.Vec;

/**
 * The vanilla elytra glide (LivingEntity fall-flying travel, as recalled for 1.20.x/1.21.x; not checked against
 * decompiled code) ported line by line from the study model {@code sims/mg-elytra/elytra.cjs}. Units: blocks and
 * ticks (1 b/t = 20 m/s); positive pitch = nose down. Pure; used only by the admin's course check.
 */
public final class FlightModel {
    private FlightModel() {}

    /** Position and velocity, mutable for speed. */
    public static final class State {
        public double x, y, z, vx, vy, vz;

        public State(double x, double y, double z, double vx, double vy, double vz) {
            this.x = x; this.y = y; this.z = z; this.vx = vx; this.vy = vy; this.vz = vz;
        }

        public State copy() { return new State(x, y, z, vx, vy, vz); }

        public double speed() { return Math.sqrt(vx * vx + vy * vy + vz * vz); }

        public Vec position() { return new Vec(x, y, z); }

        public Vec velocity() { return new Vec(vx, vy, vz); }

        /** One value by name (x, y, z, vx, vy, vz), for tests. */
        public double get(String axis) {
            return switch (axis) {
                case "x" -> x; case "y" -> y; case "z" -> z; case "vx" -> vx; case "vy" -> vy; case "vz" -> vz;
                default -> throw new IllegalArgumentException(axis);
            };
        }
    }

    /** The view direction (yaw 0 = +z, yaw 90 = −x, pitch 90 = straight down). */
    public static Vec look(double yawDeg, double pitchDeg) {
        double p = Math.toRadians(pitchDeg), y = -Math.toRadians(yawDeg);
        return new Vec(StrictMath.sin(y) * StrictMath.cos(p), -StrictMath.sin(p), StrictMath.cos(y) * StrictMath.cos(p));
    }

    /** One tick of gliding at a view direction; {@code rocket}: a firework attached to the glider. */
    public static void step(State s, double yawDeg, double pitchDeg, boolean rocket) {
        Vec l = look(yawDeg, pitchDeg);
        if (rocket) {
            s.vx += l.x() * 0.1 + (l.x() * 1.5 - s.vx) * 0.5;
            s.vy += l.y() * 0.1 + (l.y() * 1.5 - s.vy) * 0.5;
            s.vz += l.z() * 0.1 + (l.z() * 1.5 - s.vz) * 0.5;
        }
        double g = 0.08;
        double f = Math.toRadians(pitchDeg);
        double d1 = StrictMath.hypot(l.x(), l.z());
        double d3 = StrictMath.hypot(s.vx, s.vz);
        double d5 = StrictMath.cos(f);
        d5 = d5 * d5 * Math.min(1, 1 / 0.4);
        double vx = s.vx, vy = s.vy + g * (-1 + d5 * 0.75), vz = s.vz;
        if (vy < 0 && d1 > 0) {
            double d6 = vy * -0.1 * d5;
            vx += l.x() * d6 / d1;
            vy += d6;
            vz += l.z() * d6 / d1;
        }
        if (f < 0 && d1 > 0) {
            double d10 = d3 * -StrictMath.sin(f) * 0.04;
            vx += -l.x() * d10 / d1;
            vy += d10 * 3.2;
            vz += -l.z() * d10 / d1;
        }
        if (d1 > 0) {
            vx += (l.x() / d1 * d3 - vx) * 0.1;
            vz += (l.z() / d1 * d3 - vz) * 0.1;
        }
        s.vx = vx * 0.99;
        s.vy = vy * 0.98;
        s.vz = vz * 0.99;
        s.x += s.vx;
        s.y += s.vy;
        s.z += s.vz;
    }
}
