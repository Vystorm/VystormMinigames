package at.esoren.vystormminigames.elytra;

import at.esoren.vystormminigames.course.Boost;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The admin's reachability check of an elytra course: the course is flown with the pilot model (no rockets) from
 * the launch point at the start speed, ring by ring, each boost and the cap applied after its ring. Warnings per ring:
 * UNREACHABLE (no program passes it; the check goes on from the ring at the start speed, as a reset would), EDGE (it
 * passes only outside 60 % of the radius), SLOW (below 0.75 b/t = 15 m/s after the ring), CLIMBS_FOREVER (three or
 * more restore rings in a row, each higher than the last: such a ladder needs no flying). A model, not a player: it
 * says where to look, not what players can do. Pure; seconds of work, so {@link Runner} runs it off the server thread.
 */
public final class CourseCheck {
    public static final double SLOW_SPEED = 0.75, EDGE_PART = 0.6;
    /** The automatic check after a ring edit runs only up to this many rings. */
    public static final int MAX_AUTO_RINGS = 40;
    static final int CLIMB_CHAIN = 3;

    private CourseCheck() {}

    public enum Kind { UNREACHABLE, EDGE, SLOW, CLIMBS_FOREVER }

    /** One warning: the gate index, what, and a value (speed in b/t for SLOW, distance from the centre for EDGE). */
    public record Warning(int ring, Kind kind, double value) {}

    /** What the check needs, taken on the server thread (gates and settings are immutable); the id names it in the log. */
    public record Input(String courseId, List<Gate> gates, ElytraSettings settings) {
        public Input(List<Gate> gates, ElytraSettings settings) { this("?", gates, settings); }

        public static Input of(Course course) { return new Input(course.id(), List.copyOf(course.gates()), course.elytra()); }
    }

    /** Whether the automatic check after a ring edit runs: switched on, an elytra course, at most 40 rings. */
    public static boolean autoRun(boolean switchedOn, Course course) {
        return switchedOn && course.mode() == Mode.ELYTRA && rings(course.gates()) <= MAX_AUTO_RINGS;
    }

    static int rings(List<Gate> gates) {
        int n = 0;
        for (Gate g : gates) if (g.shape() instanceof GateShape.Ring) n++;
        return n;
    }

    public static List<Warning> check(Input input) {
        List<Warning> out = new ArrayList<>();
        List<Gate> gates = input.gates();
        if (gates.isEmpty()) return out;
        ElytraSettings e = input.settings();
        Gate start = gates.get(0);
        Vec body = at.esoren.vystormminigames.course.Crossing.body(start.respawn());
        Vec v0 = Boosts.launch(Gate.look(start.yaw(), start.pitch()), e.startSpeed());
        FlightModel.State state = new FlightModel.State(body.x(), body.y(), body.z(), v0.x(), v0.y(), v0.z());
        int climb = 0;
        double lastRestoreY = Double.NaN;
        for (Gate gate : gates) {
            double radius = radius(gate.shape());
            if (radius <= 0) continue;
            Vec centre = gate.centre(), normal = gate.facing();
            Optional<Pilot.Result> best = Pilot.best(state, centre, normal, radius);
            if (best.isEmpty()) {
                out.add(new Warning(gate.index(), Kind.UNREACHABLE, 0));
                Vec v = Boosts.launch(normal, e.startSpeed());
                state = new FlightModel.State(centre.x(), centre.y(), centre.z(), v.x(), v.y(), v.z());
            } else {
                Pilot.Result r = best.get();
                if (r.miss() > EDGE_PART * radius && Pilot.best(state, centre, normal, EDGE_PART * radius).isEmpty())
                    out.add(new Warning(gate.index(), Kind.EDGE, r.miss()));
                state = r.state().copy();
            }
            Vec velocity = state.velocity();
            Vec after = Boosts.apply(velocity, gate.boost(), normal, velocity.length() > 0 ? velocity : normal, e.boostCap());
            state.vx = after.x(); state.vy = after.y(); state.vz = after.z();
            if (gate.kind() != Gate.Kind.FINISH && after.length() < SLOW_SPEED) out.add(new Warning(gate.index(), Kind.SLOW, after.length()));
            if (gate.boost().kind() == Boost.Kind.RESTORE) {
                climb = !Double.isNaN(lastRestoreY) && centre.y() > lastRestoreY ? climb + 1 : 1;
                lastRestoreY = centre.y();
                if (climb == CLIMB_CHAIN) out.add(new Warning(gate.index(), Kind.CLIMBS_FOREVER, climb));
            } else {
                climb = 0;
                lastRestoreY = Double.NaN;
            }
        }
        return out;
    }

    /** The radius the pilot aims for: a ring's radius, a wall's smaller half size; touch boxes are skipped. */
    static double radius(GateShape shape) {
        return switch (shape) {
            case GateShape.Ring ring -> ring.radius();
            case GateShape.PlaneBox box -> Math.min(box.halfWidth(), box.halfHeight());
            case GateShape.TouchBox box -> 0;
        };
    }

    /** Runs checks off the server thread, one at a time, and answers on the server thread. */
    public static final class Runner {
        private final Executor async, main;
        private final Function<Input, List<Warning>> checker;
        private final AtomicBoolean busy = new AtomicBoolean();
        private volatile java.util.function.BiConsumer<String, Throwable> log = (line, failure) -> {};

        public Runner(Executor async, Executor main) { this(async, main, CourseCheck::check); }

        Runner(Executor async, Executor main, Function<Input, List<Warning>> checker) {
            this.async = async;
            this.main = main;
            this.checker = checker;
        }

        /** Where a failed check is written (the server log): one line with the course id and the exception. */
        public Runner log(java.util.function.BiConsumer<String, Throwable> sink) {
            log = sink == null ? (line, failure) -> {} : sink;
            return this;
        }

        /** Starts a check; false (nothing started) while another one runs. A failure answers null and is logged once. */
        public boolean submit(Input input, Consumer<List<Warning>> done) {
            if (!busy.compareAndSet(false, true)) return false;
            try {
                async.execute(() -> {
                    List<Warning> warnings;
                    Throwable failure = null;
                    try { warnings = checker.apply(input); }
                    catch (RuntimeException | StackOverflowError | LinkageError failed) { warnings = null; failure = failed; }
                    finally { busy.set(false); }
                    if (failure != null) {
                        try { log.accept("The course check of " + input.courseId() + " failed: " + failure, failure); }
                        catch (RuntimeException ignored) { /* the admin is still told */ }
                    }
                    List<Warning> result = warnings;
                    main.execute(() -> done.accept(result));
                });
            } catch (RuntimeException rejected) { busy.set(false); throw rejected; }
            return true;
        }

        public boolean busy() { return busy.get(); }
    }
}
