package at.esoren.vystormminigames.spleef;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.List;

/**
 * Where the players of a round stand at its start: the admin's spawn points in turn, or, without any, spread on a
 * circle over the top floor layer (radius a third of the smaller side, everybody looking at the middle), on the
 * middle of a block. Pure.
 */
public final class Spawns {
    private Spawns() {}

    public static List<Course.Exit> place(int players, List<Course.Exit> spawns, FloorTemplate floor) {
        return place(players, spawns, floor, feet -> true);
    }

    public static List<Course.Exit> place(int players, List<Course.Exit> spawns, FloorTemplate floor,
                                          java.util.function.Predicate<Vec> clear) {
        List<Course.Exit> out = new ArrayList<>(players);
        java.util.Set<Vec> used = new java.util.HashSet<>();
        if (players <= 0) return out;
        if (spawns != null && !spawns.isEmpty()) {
            for (Course.Exit spawn : spawns) {
                add(out, used, spawn, floor, clear);
                if (out.size() == players) return out;
            }
        }
        FloorTemplate.Box top = floor.layers().get(0);
        double cx = (top.minX() + top.maxX() + 1) / 2.0, cz = (top.minZ() + top.maxZ() + 1) / 2.0;
        double radius = players == 1 ? 0 : Math.min(top.sizeX(), top.sizeZ()) / 3.0;
        for (int i = 0; i < players && out.size() < players; i++) {
            double angle = 2 * Math.PI * i / players;
            int bx = clamp((int) Math.floor(cx + radius * Math.cos(angle)), top.minX(), top.maxX());
            int bz = clamp((int) Math.floor(cz + radius * Math.sin(angle)), top.minZ(), top.maxZ());
            double x = bx + 0.5, z = bz + 0.5;
            float yaw = (float) Math.toDegrees(Math.atan2(-(cx - x), cz - z));
            if (players == 1) yaw = 0;
            add(out, used, new Course.Exit(new Vec(x, top.minY() + 1, z), yaw, 0f), floor, clear);
        }
        if (out.size() < players) {
            for (int[] cell : floor.floorCells(0)) {
                Vec feet = new Vec(cell[0] + 0.5, cell[1] + 1, cell[2] + 0.5);
                add(out, used, new Course.Exit(feet, 0, 0), floor, clear);
                if (out.size() == players) break;
            }
        }
        return out;
    }

    private static void add(List<Course.Exit> out, java.util.Set<Vec> used, Course.Exit point, FloorTemplate floor,
                            java.util.function.Predicate<Vec> clear) {
        Vec feet = point.feet();
        int x = (int) Math.floor(feet.x()), y = (int) Math.floor(feet.y()), z = (int) Math.floor(feet.z());
        Vec block = new Vec(x, y, z);
        if (!used.contains(block) && floor.floor(x, y - 1, z) && clear.test(feet)) {
            used.add(block);
            out.add(point);
        }
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
