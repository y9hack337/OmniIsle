package com.hack337.omniisle.client;

import com.hack337.omniisle.platform.TargetPlatform;
import com.hack337.omniisle.worldgen.BiomeLayout;
import com.hack337.omniisle.worldgen.BiomePaint;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Small editable bitmap used by the in-game editor. Expensive world data is built only on Save. */
public final class IslandDraft {
    public static final int RESOLUTION = BiomePaint.SIZE;
    public static final int DEFAULT_ISLAND_SIZE = 4000;
    public static final int MIN_ISLAND_SIZE = 1000;
    public static final int MAX_ISLAND_SIZE = 8000;
    /** Must match climate_scale in the bundled world preset. */
    public static final int CLIMATE_SCALE = 720;
    public static final List<BiomePreview.Type> OVERWORLD_BIOMES = Arrays.stream(BiomePreview.Type.values())
        .filter(type -> TargetPlatform.HAS_PALE_GARDEN || type != BiomePreview.Type.PALE_GARDEN)
        .toList();
    private static final EnumSet<BiomePreview.Type> DEFAULT_BIOMES = EnumSet.of(
        BiomePreview.Type.SNOWY_PLAINS, BiomePreview.Type.TAIGA, BiomePreview.Type.DAPPLED_FOREST,
        BiomePreview.Type.BIRCH_FOREST, BiomePreview.Type.FOREST,
        BiomePreview.Type.PLAINS, BiomePreview.Type.MEADOW,
        BiomePreview.Type.CHERRY_GROVE, BiomePreview.Type.DARK_FOREST,
        BiomePreview.Type.PALE_GARDEN, BiomePreview.Type.SWAMP,
        BiomePreview.Type.MANGROVE_SWAMP, BiomePreview.Type.JUNGLE,
        BiomePreview.Type.SAVANNA, BiomePreview.Type.DESERT,
        BiomePreview.Type.BADLANDS, BiomePreview.Type.STONY_PEAKS,
        BiomePreview.Type.JAGGED_PEAKS, BiomePreview.Type.MUSHROOM_FIELDS,
        BiomePreview.Type.BEACH, BiomePreview.Type.STONY_SHORE,
        BiomePreview.Type.SNOWY_BEACH, BiomePreview.Type.OCEAN,
        BiomePreview.Type.DEEP_OCEAN, BiomePreview.Type.WARM_OCEAN,
        BiomePreview.Type.LUKEWARM_OCEAN, BiomePreview.Type.COLD_OCEAN,
        BiomePreview.Type.FROZEN_OCEAN, BiomePreview.Type.RIVER,
        BiomePreview.Type.FROZEN_RIVER, BiomePreview.Type.LUSH_CAVES,
        BiomePreview.Type.DRIPSTONE_CAVES, BiomePreview.Type.DEEP_DARK);

    public enum Preset {
        NATURAL("omniisle.preset.natural"),
        ROUND("omniisle.preset.round"),
        LONG("omniisle.preset.long"),
        CRESCENT("omniisle.preset.crescent"),
        ARCHIPELAGO("omniisle.preset.archipelago");

        public final String translationKey;
        Preset(String translationKey) { this.translationKey = translationKey; }
    }

    public enum StructureOption {
        VILLAGE("omniisle.structure.village"), OUTPOST("omniisle.structure.outpost"),
        MANSION("omniisle.structure.mansion"), DESERT_PYRAMID("omniisle.structure.desert_pyramid"),
        IGLOO("omniisle.structure.igloo"), JUNGLE_TEMPLE("omniisle.structure.jungle_temple"),
        SWAMP_HUT("omniisle.structure.swamp_hut"), TRAIL_RUINS("omniisle.structure.trail_ruins"),
        TRIAL_CHAMBERS("omniisle.structure.trial_chambers"), ANCIENT_CITY("omniisle.structure.ancient_city"),
        STRONGHOLD("omniisle.structure.stronghold"), RUINED_PORTAL("omniisle.structure.ruined_portal"),
        MINESHAFT("omniisle.structure.mineshaft"), OCEAN_MONUMENT("omniisle.structure.ocean_monument"),
        OCEAN_RUINS("omniisle.structure.ocean_ruins"), SHIPWRECK("omniisle.structure.shipwreck"),
        BURIED_TREASURE("omniisle.structure.buried_treasure");

        public final String translationKey;
        StructureOption(String translationKey) { this.translationKey = translationKey; }
    }

    public static final List<StructureOption> STRUCTURE_OPTIONS = Arrays.stream(StructureOption.values())
        .filter(option -> TargetPlatform.HAS_TRIAL_CHAMBERS || option != StructureOption.TRIAL_CHAMBERS)
        .toList();

    private boolean[] land;
    private final BiomePreview.Type[] paint = new BiomePreview.Type[RESOLUTION * RESOLUTION];
    // A history entry covers one continuous stroke, including land and its attached paint.
    // Keep controls, biome weights and distribution independent of the drawing history.
    private record Canvas(boolean[] land, BiomePreview.Type[] paint) {}
    private final ArrayDeque<Canvas> undo = new ArrayDeque<>();
    private final ArrayDeque<Canvas> redo = new ArrayDeque<>();
    private Canvas pending;

    private Canvas snapshot() { return new Canvas(land.clone(), paint.clone()); }

    public void beginStroke() {
        endStroke();
        pending = snapshot();
    }

    public void endStroke() {
        if (pending == null) return;
        if (!Arrays.equals(land, pending.land) || !Arrays.equals(paint, pending.paint)) {
            if (undo.size() >= 32) undo.removeFirst();
            undo.addLast(pending);
            redo.clear();
        }
        pending = null;
    }

    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }

    public void undoStroke() { restore(undo, redo); }
    public void redoStroke() { restore(redo, undo); }

    private void restore(ArrayDeque<Canvas> from, ArrayDeque<Canvas> to) {
        endStroke();
        if (from.isEmpty()) return;
        to.addLast(snapshot());
        Canvas previous = from.removeLast();
        if (!Arrays.equals(land, previous.land)) layout = null;
        land = previous.land;
        System.arraycopy(previous.paint, 0, paint, 0, paint.length);
    }

    private int islandSize;
    private long shapeSeed;
    private long biomeSeed;
    private Preset preset;
    private EnumSet<BiomePreview.Type> enabledBiomes;
    private EnumSet<StructureOption> enabledStructures;
    private BiomeLayout.Mode distribution;
    private EnumMap<BiomePreview.Type, Integer> landWeights;
    // Derived data, rebuilt lazily; never shared between copies.
    private BiomeLayout layout;

    public IslandDraft() {
        this(new boolean[RESOLUTION * RESOLUTION], DEFAULT_ISLAND_SIZE,
            new Random().nextLong(), new Random().nextLong(), Preset.NATURAL, defaultBiomes(),
            defaultStructures(), BiomeLayout.Mode.CLIMATE, defaultWeights());
        rebuildShape();
    }

    private IslandDraft(boolean[] land, int islandSize, long shapeSeed, long biomeSeed, Preset preset,
                              EnumSet<BiomePreview.Type> enabledBiomes,
                              EnumSet<StructureOption> enabledStructures,
                              BiomeLayout.Mode distribution,
                              EnumMap<BiomePreview.Type, Integer> landWeights) {
        this.land = land;
        this.islandSize = islandSize;
        this.shapeSeed = shapeSeed;
        this.biomeSeed = biomeSeed;
        this.preset = preset;
        this.enabledBiomes = enabledBiomes;
        this.enabledStructures = enabledStructures;
        this.distribution = distribution;
        this.landWeights = landWeights;
    }

    private static EnumMap<BiomePreview.Type, Integer> defaultWeights() {
        EnumMap<BiomePreview.Type, Integer> result = new EnumMap<>(BiomePreview.Type.class);
        for (BiomePreview.Type type : OVERWORLD_BIOMES) {
            if (type.isLand()) result.put(type, BiomeLayout.defaultWeight(type.id));
        }
        return result;
    }

    private static EnumSet<BiomePreview.Type> defaultBiomes() {
        EnumSet<BiomePreview.Type> result = EnumSet.copyOf(DEFAULT_BIOMES);
        result.retainAll(OVERWORLD_BIOMES);
        return result;
    }

    private static EnumSet<StructureOption> defaultStructures() {
        return STRUCTURE_OPTIONS.isEmpty() ? EnumSet.noneOf(StructureOption.class)
            : EnumSet.copyOf(STRUCTURE_OPTIONS);
    }

    public IslandDraft copy() {
        IslandDraft copy = new IslandDraft(Arrays.copyOf(land, land.length), islandSize, shapeSeed, biomeSeed, preset,
            EnumSet.copyOf(enabledBiomes), EnumSet.copyOf(enabledStructures), distribution,
            new EnumMap<>(landWeights));
        System.arraycopy(paint, 0, copy.paint, 0, paint.length);
        return copy;
    }

    public boolean isLand(int x, int z) {
        return x >= 0 && z >= 0 && x < RESOLUTION && z < RESOLUTION && land[z * RESOLUTION + x];
    }

    public void paint(int centerX, int centerZ, int radius, boolean value) {
        brush(centerX, centerZ, radius, i -> {
            if (land[i] != value) paint[i] = null;
            land[i] = value;
        });
        layout = null;
    }

    public void paintBiome(int centerX, int centerZ, int radius, BiomePreview.Type type) {
        if (type != null && (!enabledBiomes.contains(type) || type.category == BiomePreview.Category.CAVE)) return;
        brush(centerX, centerZ, radius, i -> {
            if (type == null || (type.category == BiomePreview.Category.OCEAN ? !land[i] : land[i])) {
                paint[i] = type;
            }
        });
    }

    /** Disabled colors stay editable in the draft but never reach a generated world. */
    public String packedBiomes(List<BiomePreview.Type> palette) {
        byte[] pixels = new byte[paint.length];
        boolean any = false;
        for (int i = 0; i < paint.length; i++) {
            if (paint[i] == null || !enabledBiomes.contains(paint[i])) continue;
            int id = palette.indexOf(paint[i]);
            if (id < 0) {
                id = palette.size();
                palette.add(paint[i]);
            }
            pixels[i] = (byte)(id + 1);
            any = true;
        }
        return any ? Base64.getEncoder().encodeToString(pixels) : "";
    }

    private void brush(int centerX, int centerZ, int radius, java.util.function.IntConsumer apply) {
        int r2 = radius * radius;
        for (int z = Math.max(0, centerZ - radius); z <= Math.min(RESOLUTION - 1, centerZ + radius); z++) {
            for (int x = Math.max(0, centerX - radius); x <= Math.min(RESOLUTION - 1, centerX + radius); x++) {
                int dx = x - centerX;
                int dz = z - centerZ;
                if (dx * dx + dz * dz <= r2) apply.accept(z * RESOLUTION + x);
            }
        }
    }

    public void rebuildShape() {
        pending = null;
        undo.clear();
        redo.clear();
        boolean[] next = new boolean[land.length];
        Random random = new Random(shapeSeed);
        double rotation = random.nextDouble() * Math.PI * 2.0;
        List<ArchipelagoBlob> archipelago = preset == Preset.ARCHIPELAGO
            ? createArchipelago(shapeSeed) : List.of();
        for (int z = 0; z < RESOLUTION; z++) {
            double nz = ((z + 0.5) / RESOLUTION) * 2.0 - 1.0;
            for (int x = 0; x < RESOLUTION; x++) {
                double nx = ((x + 0.5) / RESOLUTION) * 2.0 - 1.0;
                double rx = nx * Math.cos(rotation) - nz * Math.sin(rotation);
                double rz = nx * Math.sin(rotation) + nz * Math.cos(rotation);
                double noise = fbm(nx * 3.1, nz * 3.1, shapeSeed) * 0.10
                    + fbm(nx * 7.4, nz * 7.4, shapeSeed ^ 0x5DEECE66DL) * 0.035;
                boolean value = switch (preset) {
                    case NATURAL -> naturalLand(nx, nz, rx, rz);
                    case ROUND -> Math.hypot(nx / 0.70, nz / 0.70) < 1.0 + noise * 0.30;
                    case LONG -> Math.hypot(rx / 0.78, rz / 0.47) < 1.0 + noise * 0.65;
                    case CRESCENT -> Math.hypot(nx / 0.70, nz / 0.70) < 1.0 + noise * 0.45
                        && Math.hypot((nx - 0.27) / 0.59, (nz + 0.02) / 0.58) > 1.0;
                    case ARCHIPELAGO -> archipelagoLand(nx, nz, archipelago);
                };
                next[z * RESOLUTION + x] = value;
            }
        }
        if (preset == Preset.NATURAL) keepMainland(next);
        for (int i = 0; i < land.length; i++) if (land[i] != next[i]) paint[i] = null;
        land = next;
        layout = null;
    }

    /**
     * Warped ellipse with lobes, bays and a fine coastline. The warp bends the outline into peninsulas
     * so the island no longer reads as a ragged circle.
     */
    private boolean naturalLand(double nx, double nz, double rx, double rz) {
        int salt = (int)(shapeSeed ^ (shapeSeed >>> 32));
        double stretch = 0.72 + (shapeSeed >>> 40 & 0xFF) / 255.0 * 0.30;
        double wx = rx + 0.42 * BiomeLayout.gradientNoise(nx * 1.1, nz * 1.1, salt + 11)
            + 0.15 * BiomeLayout.gradientNoise(nx * 2.7, nz * 2.7, salt + 12);
        double wz = rz + 0.42 * BiomeLayout.gradientNoise(nx * 1.1 + 5.2, nz * 1.1 - 3.7, salt + 13)
            + 0.15 * BiomeLayout.gradientNoise(nx * 2.7 - 2.1, nz * 2.7 + 4.4, salt + 14);
        double body = 1.0 - Math.hypot(wx / (0.64 * stretch), wz / (0.64 / stretch));
        double coast = 0.12 * BiomeLayout.gradientNoise(nx * 5.0, nz * 5.0, salt + 15)
            + 0.05 * BiomeLayout.gradientNoise(nx * 11.0, nz * 11.0, salt + 16);
        // Never let the coast reach the edge of the map, where the mask would cut it straight.
        double edge = Math.max(Math.abs(nx), Math.abs(nz));
        return edge < 0.92 && body + coast > (edge > 0.82 ? (edge - 0.82) * 4.0 : 0.0);
    }

    /** Keeps the biggest landmass and fills lakes that the sea cannot reach. */
    private static void keepMainland(boolean[] pixels) {
        int[] component = new int[pixels.length];
        Arrays.fill(component, -1);
        int[] stack = new int[pixels.length];
        int biggest = -1;
        int biggestSize = 0;
        int id = 0;
        for (int start = 0; start < pixels.length; start++) {
            if (!pixels[start] || component[start] >= 0) continue;
            int size = flood(pixels, component, stack, start, id, true);
            if (size > biggestSize) { biggestSize = size; biggest = id; }
            id++;
        }
        for (int i = 0; i < pixels.length; i++) if (pixels[i] && component[i] != biggest) pixels[i] = false;
        // Water connected to the map border is sea; any other water is an inland hole and becomes land.
        int[] water = new int[pixels.length];
        Arrays.fill(water, -1);
        for (int i = 0; i < RESOLUTION; i++) {
            int[] borders = {i, (RESOLUTION - 1) * RESOLUTION + i, i * RESOLUTION, i * RESOLUTION + RESOLUTION - 1};
            for (int border : borders) {
                if (!pixels[border] && water[border] < 0) flood(pixels, water, stack, border, 0, false);
            }
        }
        for (int i = 0; i < pixels.length; i++) if (!pixels[i] && water[i] < 0) pixels[i] = true;
    }

    private static int flood(boolean[] pixels, int[] marks, int[] stack, int start, int id, boolean value) {
        int top = 0;
        stack[top++] = start;
        marks[start] = id;
        int size = 0;
        while (top > 0) {
            int index = stack[--top];
            size++;
            int x = index % RESOLUTION;
            int z = index / RESOLUTION;
            int[] next = {x > 0 ? index - 1 : -1, x < RESOLUTION - 1 ? index + 1 : -1,
                z > 0 ? index - RESOLUTION : -1, z < RESOLUTION - 1 ? index + RESOLUTION : -1};
            for (int neighbour : next) {
                if (neighbour < 0 || marks[neighbour] >= 0 || pixels[neighbour] != value) continue;
                marks[neighbour] = id;
                stack[top++] = neighbour;
            }
        }
        return size;
    }

    private static List<ArchipelagoBlob> createArchipelago(long seed) {
        Random random = new Random(seed ^ 0xA11C4E1A90L);
        double[][] main = {
            {-0.48, -0.48, 0.31, 0.22, -0.20},
            { 0.42, -0.48, 0.27, 0.22,  0.20},
            {-0.48,  0.31, 0.23, 0.34,  0.12},
            { 0.43,  0.36, 0.31, 0.25, -0.30},
            {-0.02, -0.10, 0.13, 0.19, -0.25},
            { 0.05,  0.59, 0.15, 0.10,  0.10},
            { 0.58, -0.02, 0.12, 0.17, -0.10},
            {-0.13,  0.26, 0.10, 0.13,  0.25}
        };
        java.util.ArrayList<ArchipelagoBlob> blobs = new java.util.ArrayList<>();
        for (double[] values : main) {
            blobs.add(new ArchipelagoBlob(
                values[0] + (random.nextDouble() - 0.5) * 0.07,
                values[1] + (random.nextDouble() - 0.5) * 0.07,
                values[2] * (0.90 + random.nextDouble() * 0.20),
                values[3] * (0.90 + random.nextDouble() * 0.20),
                values[4] + (random.nextDouble() - 0.5) * 0.35,
                random.nextDouble() * Math.PI * 2.0,
                0.13 + random.nextDouble() * 0.08));
        }
        // Small satellite islands turn the preset into a real island chain instead of four circles.
        for (int i = 0; i < 12; i++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double radius = 0.20 + random.nextDouble() * 0.65;
            blobs.add(new ArchipelagoBlob(
                Math.cos(angle) * radius + (random.nextDouble() - 0.5) * 0.12,
                Math.sin(angle) * radius + (random.nextDouble() - 0.5) * 0.12,
                0.035 + random.nextDouble() * 0.055,
                0.030 + random.nextDouble() * 0.060,
                random.nextDouble() * Math.PI,
                random.nextDouble() * Math.PI * 2.0,
                0.12 + random.nextDouble() * 0.12));
        }
        return blobs;
    }

    private static boolean archipelagoLand(double x, double z, List<ArchipelagoBlob> blobs) {
        boolean land = false;
        for (ArchipelagoBlob blob : blobs) {
            if (insideBlob(x, z, blob)) { land = true; break; }
        }
        if (!land) return false;
        // A small lagoon in the north-eastern main island, inspired by ring-shaped volcanic islands.
        ArchipelagoBlob atoll = blobs.get(1);
        double dx = x - atoll.cx;
        double dz = z - atoll.cz;
        double cos = Math.cos(atoll.rotation);
        double sin = Math.sin(atoll.rotation);
        double rx = dx * cos + dz * sin;
        double rz = -dx * sin + dz * cos;
        return rx * rx / (atoll.rx * atoll.rx * 0.15) + rz * rz / (atoll.rz * atoll.rz * 0.15) >= 1.0;
    }

    private static boolean insideBlob(double x, double z, ArchipelagoBlob blob) {
        double dx = x - blob.cx;
        double dz = z - blob.cz;
        double cos = Math.cos(blob.rotation);
        double sin = Math.sin(blob.rotation);
        double rx = (dx * cos + dz * sin) / blob.rx;
        double rz = (-dx * sin + dz * cos) / blob.rz;
        double angle = Math.atan2(rz, rx);
        double irregularEdge = 1.0 + blob.roughness * (
            0.56 * Math.sin(angle * 3.0 + blob.phase)
                + 0.29 * Math.sin(angle * 5.0 - blob.phase * 0.7)
                + 0.15 * Math.sin(angle * 8.0 + blob.phase * 1.3));
        return Math.hypot(rx, rz) < irregularEdge;
    }

    private record ArchipelagoBlob(double cx, double cz, double rx, double rz,
                                    double rotation, double phase, double roughness) {}

    public void rerollShape() {
        shapeSeed = new Random().nextLong();
        rebuildShape();
    }

    public void rerollBiomes() {
        biomeSeed = new Random().nextLong();
        layout = null;
    }

    public boolean hasLand() {
        for (boolean pixel : land) if (pixel) return true;
        return false;
    }

    public String packedMask() {
        byte[] packed = new byte[(land.length + 7) / 8];
        for (int i = 0; i < land.length; i++) {
            if (land[i]) packed[i >>> 3] |= (byte)(1 << (i & 7));
        }
        return Base64.getEncoder().encodeToString(packed);
    }

    public double worldSpan() { return islandSize * 1.36; }
    public double worldX(int pixelX) { return ((pixelX + 0.5) / RESOLUTION - 0.5) * worldSpan(); }
    public double worldZ(int pixelZ) { return ((pixelZ + 0.5) / RESOLUTION - 0.5) * worldSpan(); }
    public int islandSize() { return islandSize; }
    public void setIslandSize(int islandSize) {
        this.islandSize = Math.max(MIN_ISLAND_SIZE, Math.min(MAX_ISLAND_SIZE, islandSize));
        layout = null;
    }
    public long biomeSeed() { return biomeSeed; }
    public SetView enabledBiomes() { return new SetView(EnumSet.copyOf(enabledBiomes)); }
    public boolean isBiomeEnabled(BiomePreview.Type type) { return enabledBiomes.contains(type); }
    public boolean toggleBiome(BiomePreview.Type type) {
        if (enabledBiomes.contains(type)) {
            long remainingInCategory = enabledBiomes.stream()
                .filter(other -> other.category == type.category).count();
            if (remainingInCategory == 1 && type.category != BiomePreview.Category.RIVER) return false;
            if (type.isLand() && enabledBiomes.stream().noneMatch(other ->
                    other != type && other.isLand() && !BiomeLayout.isAltitudeBiome(other.id))) return false;
            enabledBiomes.remove(type);
        } else {
            enabledBiomes.add(type);
        }
        layout = null;
        return true;
    }
    public boolean isStructureEnabled(StructureOption option) { return enabledStructures.contains(option); }
    public void toggleStructure(StructureOption option) {
        if (!enabledStructures.remove(option)) enabledStructures.add(option);
    }

    public BiomeLayout.Mode distribution() { return distribution; }
    public void setDistribution(BiomeLayout.Mode distribution) {
        this.distribution = distribution;
        layout = null;
    }

    public int landWeight(BiomePreview.Type type) {
        return landWeights.getOrDefault(type, BiomeLayout.defaultWeight(type.id));
    }

    public void setLandWeight(BiomePreview.Type type, int weight) {
        int clamped = Math.max(1, Math.min(BiomeLayout.MAX_WEIGHT, weight));
        if (landWeight(type) == clamped) return;
        landWeights.put(type, clamped);
        layout = null;
    }

    /** Share of the island's land, in percent, that an enabled land biome is asked to cover. */
    public double landShare(BiomePreview.Type type) {
        if (!type.isLand() || !enabledBiomes.contains(type) || BiomeLayout.isAltitudeBiome(type.id)) return 0.0;
        double total = 0.0;
        for (BiomePreview.Type other : enabledBiomes(BiomePreview.Category.LAND)) {
            if (!BiomeLayout.isAltitudeBiome(other.id)) total += landWeight(other);
        }
        return total <= 0.0 ? 0.0 : landWeight(type) * 100.0 / total;
    }

    public Map<String, Double> landWeightsById() {
        Map<String, Double> result = new LinkedHashMap<>();
        for (BiomePreview.Type type : enabledBiomes(BiomePreview.Category.LAND)) {
            result.put(type.id, (double)landWeight(type));
        }
        return result;
    }

    /** Layout matching the server biome source, grown on the land actually drawn. */
    public synchronized BiomeLayout layout() {
        if (layout != null) return layout;
        List<String> paths = enabledBiomes(BiomePreview.Category.LAND).stream().map(type -> type.id).toList();
        BiomeLayout next = new BiomeLayout(distribution, biomeSeed, CLIMATE_SCALE, worldSpan() * 0.5,
            paths, landWeightsById(), List.of());
        next.grow(this::isLandAt);
        layout = next;
        return next;
    }

    private boolean isLandAt(double worldX, double worldZ) {
        int x = (int)Math.floor((worldX / worldSpan() + 0.5) * RESOLUTION);
        int z = (int)Math.floor((worldZ / worldSpan() + 0.5) * RESOLUTION);
        return isLand(x, z);
    }

    /** Final enabled biome at a world position, exactly as the generator will place it. */
    public BiomePreview.Type surfaceBiome(double continentalness, double x, double z) {
        int pixel = BiomePaint.index(x, z, worldSpan());
        if (pixel >= 0 && paint[pixel] != null && enabledBiomes.contains(paint[pixel])) return paint[pixel];
        BiomePreview.Type preferred = BiomePreview.surface(layout(), continentalness, x, z);
        return preferred.isLand() ? preferred : selectBiome(preferred, x, z);
    }

    public BiomePreview.Type selectBiome(BiomePreview.Type preferred, double x, double z) {
        if (!preferred.isLand()) {
            // Same substitution order as the server biome source, so the preview matches the world.
            for (String candidate : BiomeLayout.fallbacks(preferred.id)) {
                BiomePreview.Type type = BiomePreview.byId(candidate);
                if (type.category == preferred.category && enabledBiomes.contains(type)) return type;
            }
            List<BiomePreview.Type> enabled = enabledBiomes(preferred.category);
            if (!enabled.isEmpty()) return enabled.get(0);
        }
        List<BiomePreview.Type> compatible = compatibleChoices(preferred);
        if (compatible.size() == 1) return compatible.get(0);
        if (!preferred.isLand() && enabledBiomes.contains(preferred)) return preferred;
        double patch = fbm(x / 420.0, z / 420.0,
            biomeSeed ^ (0x6A09E667F3BCC909L + preferred.family * 0x9E3779B97F4A7C15L));
        int index = Math.min(compatible.size() - 1,
            Math.max(0, (int)Math.floor((patch * 0.5 + 0.5) * compatible.size())));
        return compatible.get(index);
    }

    public List<BiomePreview.Type> compatibleChoices(BiomePreview.Type preferred) {
        List<BiomePreview.Type> exactFamily = enabledBiomes.stream()
            .filter(type -> type.category == preferred.category)
            .filter(type -> !preferred.isLand() || type.family == preferred.family)
            .toList();
        if (!exactFamily.isEmpty()) return exactFamily;
        return enabledBiomes.stream().filter(type -> type.category == preferred.category).toList();
    }

    public List<BiomePreview.Type> enabledBiomes(BiomePreview.Category category) {
        return enabledBiomes.stream().filter(type -> type.category == category).toList();
    }

    /** Immutable-enough iterable wrapper kept off Minecraft's serialization path. */
    public record SetView(EnumSet<BiomePreview.Type> values) {}
    public Preset preset() { return preset; }
    public void setPreset(Preset preset) { this.preset = preset; rebuildShape(); }

    private static double fbm(double x, double z, long seed) {
        double total = 0.0;
        double amplitude = 0.58;
        double norm = 0.0;
        for (int octave = 0; octave < 4; octave++) {
            total += valueNoise(x, z, seed + octave * 1013L) * amplitude;
            norm += amplitude;
            x = x * 2.03 + 17.17;
            z = z * 2.03 - 11.31;
            amplitude *= 0.5;
        }
        return total / norm;
    }

    private static double valueNoise(double x, double z, long seed) {
        int x0 = (int)Math.floor(x);
        int z0 = (int)Math.floor(z);
        double tx = smooth(x - x0);
        double tz = smooth(z - z0);
        double a = lerp(hash(x0, z0, seed), hash(x0 + 1, z0, seed), tx);
        double b = lerp(hash(x0, z0 + 1, seed), hash(x0 + 1, z0 + 1, seed), tx);
        return lerp(a, b, tz);
    }

    private static double hash(int x, int z, long seed) {
        long value = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return ((value ^ (value >>> 31)) >>> 11) * 0x1.0p-52 - 1.0;
    }

    private static double smooth(double v) { return v * v * (3.0 - 2.0 * v); }
    private static double lerp(double a, double b, double t) { return a + (b - a) * t; }
}
