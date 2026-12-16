package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.VisualsInterface;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

/**
 * Particle outlines of the gates for admins in edit mode, only while they hold the wand, at most every 10 ticks and
 * only for gates within 48 blocks; drawn through Core's per-player particles. Server thread.
 */
public final class GatePreview {
    public static final long PERIOD_TICKS = 10;
    static final double RANGE = 48;

    private final Host host;
    private final VisualsInterface visuals;

    public GatePreview(Host host, VisualsInterface visuals) {
        this.host = host;
        this.visuals = visuals;
    }

    /** One preview pass (run every {@link #PERIOD_TICKS} ticks). */
    public void tick() {
        for (Map.Entry<UUID, String> editor : host.wand().editors().entrySet()) {
            Player player = Bukkit.getPlayer(editor.getKey());
            if (player != null) host.onPlayer(player, () -> preview(player, editor.getValue()));
        }
    }

    /** One editor's preview, on his thread. */
    private void preview(Player player, String courseId) {
        {
            if (!SetupWand.isWand(player.getInventory().getItemInMainHand())) return;
            Course course = host.courses().get(courseId).orElse(null);
            if (course == null || course.world() == null || !player.getWorld().getName().equals(course.world())) return;
            Vec location = new Vec(player.getLocation().getX(), player.getLocation().getY(), player.getLocation().getZ());
            for (Gate gate : course.gates()) {
                if (gate.centre().minus(location).length() > RANGE) continue;
                Particle particle = gate.kind() == Gate.Kind.START ? Particle.HAPPY_VILLAGER : gate.kind() == Gate.Kind.FINISH ? Particle.FLAME : Particle.END_ROD;
                visuals.particles(player, particle, outline(gate.shape()), null);
                if (course.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA && gate.kind() == Gate.Kind.START) {
                    List<Point3> launch = new ArrayList<>();
                    line(launch, gate.respawn(), gate.respawn().plus(Gate.look(gate.yaw(), gate.pitch()).scale(5)));
                    visuals.particles(player, Particle.END_ROD, launch, null);
                }
            }
        }
    }

    /** Points along the edge of a gate shape. */
    public static List<Point3> outline(GateShape shape) {
        List<Point3> points = new ArrayList<>();
        switch (shape) {
            case GateShape.PlaneBox box -> {
                Vec n = box.normal().normalize();
                Vec up = Math.abs(n.y()) > 0.9 ? new Vec(1, 0, 0) : new Vec(0, 1, 0);
                Vec u = up.cross(n).normalize(), v = n.cross(u);
                Vec c = box.centre();
                Vec[] corners = {
                        c.plus(u.scale(box.halfWidth())).plus(v.scale(box.halfHeight())), c.minus(u.scale(box.halfWidth())).plus(v.scale(box.halfHeight())),
                        c.minus(u.scale(box.halfWidth())).minus(v.scale(box.halfHeight())), c.plus(u.scale(box.halfWidth())).minus(v.scale(box.halfHeight()))};
                for (int i = 0; i < 4; i++) line(points, corners[i], corners[(i + 1) % 4]);
            }
            case GateShape.Ring ring -> {
                Vec n = ring.normal().normalize();
                Vec up = Math.abs(n.y()) > 0.9 ? new Vec(1, 0, 0) : new Vec(0, 1, 0);
                Vec u = up.cross(n).normalize(), v = n.cross(u);
                int steps = Math.max(12, (int) (ring.radius() * 8));
                for (int i = 0; i < steps; i++) {
                    double a = 2 * Math.PI * i / steps;
                    points.add(p(ring.centre().plus(u.scale(Math.cos(a) * ring.radius())).plus(v.scale(Math.sin(a) * ring.radius()))));
                }
            }
            case GateShape.TouchBox box -> {
                double y = box.max().y() + 0.05;
                Vec a = new Vec(box.min().x(), y, box.min().z()), b = new Vec(box.max().x(), y, box.min().z());
                Vec c = new Vec(box.max().x(), y, box.max().z()), d = new Vec(box.min().x(), y, box.max().z());
                line(points, a, b); line(points, b, c); line(points, c, d); line(points, d, a);
            }
        }
        return points;
    }

    private static void line(List<Point3> out, Vec a, Vec b) {
        int steps = Math.max(1, (int) Math.ceil(b.minus(a).length() * 3));
        for (int i = 0; i < steps; i++) out.add(p(a.plus(b.minus(a).scale((double) i / steps))));
    }

    private static Point3 p(Vec v) { return new Point3(v.x(), v.y(), v.z()); }
}
