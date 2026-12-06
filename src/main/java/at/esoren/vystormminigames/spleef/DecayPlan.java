package at.esoren.vystormminigames.spleef;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * The order in which the floor vanishes once a round has run for the arena's decay time (findings-spleef.md: without
 * decay some rounds never end; removing a whole ring at once made many draws; per layer from the top, not all layers
 * at once). Layer by layer from the top, in each layer ring by ring from the edge (ring = distance to the nearest
 * edge of the layer's box), the blocks of a ring in random order spread over the ring time. Only floor blocks decay.
 */
public final class DecayPlan {
    /** One block and when it goes, in milliseconds after the round start. */
    public record Step(int x, int y, int z, int layer, int ring, long atMillis) {}

    private final List<Step> steps;
    private int next;

    private DecayPlan(List<Step> steps) { this.steps = List.copyOf(steps); }

    /** The rings of a layer box: ceil(min(width, depth) / 2) (a 15x15 layer has 8, a 41x41 layer 21). */
    public static int rings(FloorTemplate.Box box) { return (Math.min(box.sizeX(), box.sizeZ()) + 1) / 2; }

    public static int ring(FloorTemplate.Box b, int x, int z) {
        return Math.min(Math.min(x - b.minX(), b.maxX() - x), Math.min(z - b.minZ(), b.maxZ() - z));
    }

    public static DecayPlan of(FloorTemplate floor, long decayMillis, long ringMillis, Random random) {
        List<Step> out = new ArrayList<>();
        long ringStart = decayMillis;
        for (int layer = 0; layer < floor.layers().size(); layer++) {
            FloorTemplate.Box box = floor.layers().get(layer);
            int rings = rings(box);
            List<List<int[]>> byRing = new ArrayList<>();
            for (int r = 0; r < rings; r++) byRing.add(new ArrayList<>());
            for (int[] c : floor.floorCells(layer)) byRing.get(Math.min(rings - 1, ring(box, c[0], c[2]))).add(c);
            for (int r = 0; r < rings; r++) {
                List<int[]> cells = byRing.get(r);
                Collections.shuffle(cells, random);
                for (int k = 0; k < cells.size(); k++) {
                    int[] c = cells.get(k);
                    out.add(new Step(c[0], c[1], c[2], layer, r, ringStart + k * ringMillis / cells.size()));
                }
                ringStart += ringMillis;
            }
        }
        return new DecayPlan(out);
    }

    public List<Step> steps() { return steps; }

    /** The steps due at this time since the round start that were not handed out before. */
    public List<Step> due(long elapsedMillis) {
        List<Step> out = new ArrayList<>();
        while (next < steps.size() && steps.get(next).atMillis() <= elapsedMillis) out.add(steps.get(next++));
        return out;
    }

    /** When the last block goes (the latest end of a round that nobody ends before). */
    public long endMillis() { return steps.isEmpty() ? 0 : steps.get(steps.size() - 1).atMillis(); }
}
