package at.esoren.vystormminigames.spleef;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The saved copy of a spleef floor (findings-spleef.md, "Floor save and restore"): one box per floor layer (one block
 * high, the bounding box of the floor blocks at that height), a palette of block data strings and one palette index per
 * block of every box. Every block of the boxes is kept, also air and blocks that are not floor, so a restore puts the
 * whole floor back as the admin saved it (and undoes weather snow and anything lying there). It is taken when the
 * admin saves the floor, never at a round start: a copy taken then would keep the damage of a crashed round.
 * No Bukkit types; the plugin reads and writes blocks through {@link BlockReader} and {@link BlockWriter}.
 */
public final class FloorTemplate {
    /** A block box, all bounds inclusive. */
    public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public Box {
            if (maxX < minX || maxY < minY || maxZ < minZ) throw new IllegalArgumentException("box max below min");
        }
        public static Box of(int ax, int ay, int az, int bx, int by, int bz) {
            return new Box(Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz), Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz));
        }
        public long volume() { return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1); }
        public int sizeX() { return maxX - minX + 1; }
        public int sizeZ() { return maxZ - minZ + 1; }
        public boolean contains(int x, int y, int z) { return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ; }
    }

    /** Reads the world: the block type name (upper case, e.g. SNOW_BLOCK) and the full block data string. */
    public interface BlockReader {
        String material(int x, int y, int z);
        String data(int x, int y, int z);
    }

    /** Writes one block from its block data string, without physics. */
    @FunctionalInterface
    public interface BlockWriter { void set(int x, int y, int z, String data); }

    /** Why a floor could not be saved; {@code key} is a language key of the plugin. */
    public static final class FloorException extends Exception {
        private final String key;
        private final long value;
        public FloorException(String key, long value) { super(key + " " + value); this.key = key; this.value = value; }
        public String key() { return key; }
        public long value() { return value; }
    }

    /** At most this many blocks in all layer boxes together (a 100x100 floor of five layers). */
    public static final int MAX_CELLS = 50_000;
    /** At most this many blocks are looked at when the floor is searched in the region. */
    public static final long MAX_SCAN = 2_000_000;
    /** Different block states the copy can keep. */
    public static final int MAX_PALETTE = 256;

    private final List<Box> layers;
    private final List<String> palette;
    private final List<byte[]> cells;
    private final Set<String> materials;

    public FloorTemplate(List<Box> layers, List<String> palette, List<byte[]> cells, Set<String> materials) {
        if (layers.size() != cells.size()) throw new IllegalArgumentException("one cell array per layer");
        for (int i = 0; i < layers.size(); i++) {
            Box b = layers.get(i);
            if (b.minY() != b.maxY()) throw new IllegalArgumentException("a layer is one block high");
            if (cells.get(i).length != b.volume()) throw new IllegalArgumentException("cells of layer " + i + " do not match its box");
            for (byte c : cells.get(i)) if ((c & 0xff) >= palette.size()) throw new IllegalArgumentException("palette index out of range");
        }
        this.layers = List.copyOf(layers);
        this.palette = List.copyOf(palette);
        List<byte[]> copy = new ArrayList<>();
        for (byte[] c : cells) copy.add(c.clone());
        this.cells = Collections.unmodifiableList(copy);
        this.materials = Set.copyOf(materials);
    }

    /**
     * Searches the region for floor blocks (one of {@code materials}): every height with at least one is a layer, its
     * box the bounding box of the floor blocks there; then every block of those boxes is copied. Layers top first.
     */
    public static FloorTemplate scan(Box region, Set<String> materials, BlockReader reader) throws FloorException {
        return new Scan(region, materials, reader).step(Integer.MAX_VALUE);
    }

    /** Incremental live scan. The first pass finds layer bounds, the second copies their block states. */
    public static final class Scan {
        private final Box region;
        private final Set<String> materials;
        private final BlockReader reader;
        private final List<Box> layers = new ArrayList<>();
        private final List<byte[]> cells = new ArrayList<>();
        private final List<String> palette = new ArrayList<>();
        private final Map<String, Integer> indices = new HashMap<>();
        private int searched, captured, layer, offset, total;
        private int left = Integer.MAX_VALUE, right, front = Integer.MAX_VALUE, back;

        public Scan(Box region, Set<String> materials, BlockReader reader) throws FloorException {
            if (region.volume() > MAX_SCAN || region.volume() <= 0) throw new FloorException("spleef.floor.region-too-big", MAX_SCAN);
            this.region = region;
            this.materials = Set.copyOf(materials);
            this.reader = reader;
        }

        public FloorTemplate step(int budget) throws FloorException {
            if (budget <= 0) throw new IllegalArgumentException("scan budget must be positive");
            while (budget-- > 0) {
                if (searched < region.volume()) {
                    int column = searched / region.sizeZ();
                    int x = region.minX() + column % region.sizeX();
                    int y = region.maxY() - column / region.sizeX();
                    int z = region.minZ() + searched % region.sizeZ();
                    if (materials.contains(material(reader.material(x, y, z)))) {
                        if (left == Integer.MAX_VALUE) { left = right = x; front = back = z; }
                        left = Math.min(left, x); right = Math.max(right, x);
                        front = Math.min(front, z); back = Math.max(back, z);
                    }
                    searched++;
                    if (x == region.maxX() && z == region.maxZ() && left != Integer.MAX_VALUE) {
                        Box box = new Box(left, y, front, right, y, back);
                        total += (int) box.volume();
                        if (total > MAX_CELLS) throw new FloorException("spleef.floor.too-big", MAX_CELLS);
                        layers.add(box);
                        cells.add(new byte[(int) box.volume()]);
                        left = Integer.MAX_VALUE;
                    }
                    continue;
                }
                if (layers.isEmpty()) throw new FloorException("spleef.floor.none", 0);
                if (layer == layers.size()) return new FloorTemplate(layers, palette, cells, materials);
                Box box = layers.get(layer);
                String data = Objects.requireNonNullElse(reader.data(box.minX() + offset / box.sizeZ(), box.minY(),
                        box.minZ() + offset % box.sizeZ()), "minecraft:air");
                Integer index = indices.get(data);
                if (index == null) {
                    if (palette.size() >= MAX_PALETTE) throw new FloorException("spleef.floor.palette", MAX_PALETTE);
                    index = palette.size();
                    indices.put(data, index);
                    palette.add(data);
                }
                cells.get(layer)[offset++] = index.byteValue();
                captured++;
                if (offset == box.volume()) { layer++; offset = 0; }
            }
            return null;
        }

        public int progress() { return (int) (100L * (searched + captured) / (region.volume() + total)); }
    }

    /** Copies every block of the given layer boxes. */
    public static FloorTemplate capture(List<Box> layers, Set<String> materials, BlockReader reader) throws FloorException {
        List<String> palette = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        List<byte[]> cells = new ArrayList<>();
        for (Box b : layers) {
            byte[] c = new byte[(int) b.volume()];
            int i = 0;
            for (int x = b.minX(); x <= b.maxX(); x++)
                for (int z = b.minZ(); z <= b.maxZ(); z++) {
                    String data = Objects.requireNonNullElse(reader.data(x, b.minY(), z), "minecraft:air");
                    Integer p = index.get(data);
                    if (p == null) {
                        if (palette.size() >= MAX_PALETTE) throw new FloorException("spleef.floor.palette", MAX_PALETTE);
                        p = palette.size();
                        palette.add(data);
                        index.put(data, p);
                    }
                    c[i++] = (byte) (int) p;
                }
            cells.add(c);
        }
        return new FloorTemplate(layers, palette, cells, materials);
    }

    /** The type name of a block data string: {@code minecraft:snow_layer[layers=2]} -> {@code SNOW_LAYER}. */
    public static String material(String data) {
        if (data == null) return "AIR";
        String m = data;
        int bracket = m.indexOf('[');
        if (bracket >= 0) m = m.substring(0, bracket);
        int colon = m.indexOf(':');
        if (colon >= 0) m = m.substring(colon + 1);
        return m.strip().toUpperCase(Locale.ROOT);
    }

    public List<Box> layers() { return layers; }
    public List<String> palette() { return palette; }
    /** The cells of one layer (palette indices, x major, then z); a copy. */
    public byte[] cells(int layer) { return cells.get(layer).clone(); }
    public Set<String> materials() { return materials; }

    /** Blocks in all layer boxes. */
    public int size() {
        int n = 0;
        for (Box b : layers) n += (int) b.volume();
        return n;
    }

    /** The saved block data at a position, null outside every layer box. */
    public String at(int x, int y, int z) {
        for (int l = 0; l < layers.size(); l++) {
            Box b = layers.get(l);
            if (b.contains(x, y, z)) return palette.get(cells.get(l)[index(b, x, z)] & 0xff);
        }
        return null;
    }

    /** Whether the saved block at a position is a floor block (only those can be broken and decay). */
    public boolean floor(int x, int y, int z) {
        String data = at(x, y, z);
        return data != null && materials.contains(material(data));
    }

    /** Floor blocks of all layers. */
    public int floorBlocks() {
        int n = 0;
        for (int l = 0; l < layers.size(); l++) for (byte c : cells.get(l)) if (materials.contains(material(palette.get(c & 0xff)))) n++;
        return n;
    }

    /** The floor blocks of one layer as {x, y, z}. */
    public List<int[]> floorCells(int layer) {
        Box b = layers.get(layer);
        byte[] c = cells.get(layer);
        List<int[]> out = new ArrayList<>();
        int i = 0;
        for (int x = b.minX(); x <= b.maxX(); x++)
            for (int z = b.minZ(); z <= b.maxZ(); z++, i++)
                if (materials.contains(material(palette.get(c[i] & 0xff)))) out.add(new int[]{x, b.minY(), z});
        return out;
    }

    private static int index(Box b, int x, int z) { return (x - b.minX()) * b.sizeZ() + (z - b.minZ()); }

    /** Where a restore stands: layer and block index. */
    public static final class Cursor {
        int layer, index, written;
        public boolean done(FloorTemplate t) { return layer >= t.layers.size(); }
        /** Blocks written so far. */
        public int written() { return written; }
    }

    /** Writes up to {@code budget} blocks from the cursor on; true when the whole floor is written. */
    public boolean restore(BlockWriter writer, Cursor cursor, int budget) {
        int left = Math.max(1, budget);
        while (cursor.layer < layers.size() && left > 0) {
            Box b = layers.get(cursor.layer);
            byte[] c = cells.get(cursor.layer);
            while (cursor.index < c.length && left > 0) {
                int i = cursor.index;
                int x = b.minX() + i / b.sizeZ(), z = b.minZ() + i % b.sizeZ();
                writer.set(x, b.minY(), z, palette.get(c[i] & 0xff));
                cursor.index++;
                cursor.written++;
                left--;
            }
            if (cursor.index >= c.length) { cursor.layer++; cursor.index = 0; }
        }
        return cursor.done(this);
    }

    /** Writes the whole floor at once (plugin disabled, server stop). */
    public void restoreAll(BlockWriter writer) {
        Cursor cursor = new Cursor();
        while (!restore(writer, cursor, Integer.MAX_VALUE)) { /* all in one call */ }
    }

    /** The chunk coordinates {cx, cz} the layer boxes touch. */
    public List<int[]> chunks() {
        java.util.LinkedHashSet<Long> seen = new java.util.LinkedHashSet<>();
        List<int[]> out = new ArrayList<>();
        for (Box b : layers)
            for (int cx = b.minX() >> 4; cx <= b.maxX() >> 4; cx++)
                for (int cz = b.minZ() >> 4; cz <= b.maxZ() >> 4; cz++)
                    if (seen.add(((long) cx << 32) ^ (cz & 0xffffffffL))) out.add(new int[]{cx, cz});
        return out;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof FloorTemplate t) || !t.layers.equals(layers) || !t.palette.equals(palette) || !t.materials.equals(materials)) return false;
        for (int i = 0; i < cells.size(); i++) if (!java.util.Arrays.equals(cells.get(i), t.cells.get(i))) return false;
        return true;
    }

    @Override public int hashCode() { return Objects.hash(layers, palette, materials); }
}
