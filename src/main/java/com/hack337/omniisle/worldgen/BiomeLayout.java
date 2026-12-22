package com.hack337.omniisle.worldgen;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Platform-free land biome layout shared by the server biome source and the editor preview.
 *
 * <p>The island is covered by small cells on a jittered grid whose borders are bent by a domain warp.
 * Every enabled land biome grows as one connected piece from a single seed cell until it reaches its
 * share, so a biome appears in one place only. Seeds and growth follow a temperature field, which keeps
 * cold biomes away from hot ones. Peaks are not pieces: the biome source puts them on high terrain. The editor builds the cell table from the land it drew and the world
 * preset carries that table to the server, so both sides use exactly the same layout.
 */
public final class BiomeLayout {
    public enum Mode {
        /** Pre-0.5.1 hard-coded climate thresholds, kept so existing worlds generate unchanged. */
        LEGACY("legacy"),
        /** Cold north, hot south; every biome is one piece placed by climate. */
        CLIMATE("climate"),
        /** Climate axis in a random direction and biomes in random spots, still one piece each. */
        RANDOM("random"),
        /** Several warm and cold zones across the island, each filled with biomes of its climate. */
        ZONES("zones");

        public final String id;
        Mode(String id) { this.id = id; }

        public static Mode byId(String id) {
            for (Mode mode : values()) if (mode.id.equals(id)) return mode;
            return LEGACY;
        }
    }

    /** Tells the layout which points belong to the island's land. */
    @FunctionalInterface
    public interface LandTest {
        boolean isLand(double x, double z);
    }

    public static final int FAMILY_COUNT = 18;
    public static final double DEFAULT_HALF_SPAN = 2720.0;
    public static final int MAX_WEIGHT = 40;
    private static final int GRADIENTS = 64;
    private static final double[] GRADIENT_X = new double[GRADIENTS];
    private static final double[] GRADIENT_Z = new double[GRADIENTS];

    static {
        // Off-axis directions so the noise never lines up with the block grid.
        for (int i = 0; i < GRADIENTS; i++) {
            double angle = (i + 0.37) * Math.PI * 2.0 / GRADIENTS;
            GRADIENT_X[i] = Math.cos(angle);
            GRADIENT_Z[i] = Math.sin(angle);
        }
    }

    /** Ideal (temperature, humidity) of every primary family. */
    private static final double[][] IDEALS = {
        {0.10, 0.40}, // 0 snowy plains
        {0.27, 0.66}, // 1 taiga
        {0.45, 0.62}, // 2 birch forest
        {0.52, 0.55}, // 3 forest
        {0.55, 0.40}, // 4 plains
        {0.40, 0.42}, // 5 meadow
        {0.50, 0.62}, // 6 cherry grove
        {0.56, 0.73}, // 7 dark forest
        {0.62, 0.84}, // 8 swamp
        {0.83, 0.86}, // 9 mangrove swamp
        {0.82, 0.70}, // 10 jungle
        {0.75, 0.38}, // 11 savanna
        {0.92, 0.24}, // 12 desert
        {0.88, 0.30}, // 13 badlands
        {0.62, 0.40}, // 14 stony peaks / windswept hills
        {0.14, 0.50}, // 15 jagged peaks
        {0.50, 0.97}, // 16 mushroom fields
        {0.45, 0.80}  // 17 pale garden
    };

    public record Climate(double temperature, double humidity, double mountains, double warpX, double warpZ) {}

    private final Mode mode;
    private final long seed;
    private final double scale;
    private final double halfSpan;
    private final String[] paths;
    private final double[] weights;
    /** Unit vector from the cold side to the hot side. */
    private final double axisX;
    private final double axisZ;
    private final double cellSize;
    private final int cellRange;
    private final int cellWidth;
    private final double[] cellTemperature;
    private final double[] cellHumidity;
    private final int[] cellBiome;

    /**
     * @param cells cell table from {@link #cells()}; when it does not fit, the layout is grown on a disk
     *              the size of a default island instead
     */
    public BiomeLayout(Mode mode, long seed, double scale, double halfSpan,
                       List<String> landPaths, Map<String, Double> landWeights, List<Integer> cells) {
        this.mode = mode;
        this.seed = seed;
        this.scale = scale;
        this.halfSpan = halfSpan > 0.0 ? halfSpan : DEFAULT_HALF_SPAN;
        this.paths = landPaths.toArray(String[]::new);
        this.weights = new double[paths.length];
        for (int i = 0; i < paths.length; i++) {
            Double requested = landWeights.get(paths[i]);
            weights[i] = Math.max(0.0, requested == null ? defaultWeight(paths[i]) : requested);
        }
        double angle = mode == Mode.CLIMATE ? Math.PI * 0.5 : unit(0, 0, 1601) * Math.PI * 2.0;
        this.axisX = Math.cos(angle);
        this.axisZ = Math.sin(angle);
        this.cellSize = Math.max(80.0, Math.min(360.0, this.halfSpan / 10.0));
        this.cellRange = (int)Math.ceil(this.halfSpan * 1.35 / cellSize) + 2;
        this.cellWidth = cellRange * 2 + 1;
        int count = cellWidth * cellWidth;
        this.cellTemperature = new double[count];
        this.cellHumidity = new double[count];
        this.cellBiome = new int[count];
        for (int gz = -cellRange; gz <= cellRange; gz++) {
            for (int gx = -cellRange; gx <= cellRange; gx++) {
                int slot = slot(gx, gz);
                cellTemperature[slot] = temperatureField(cellPointX(gx, gz), cellPointZ(gx, gz));
                cellHumidity[slot] = humidityField(cellPointX(gx, gz), cellPointZ(gx, gz));
            }
        }
        if (cells.size() == count) {
            for (int i = 0; i < count; i++) {
                int index = cells.get(i);
                cellBiome[i] = index >= -1 && index < paths.length ? index : -1;
            }
        } else {
            double radius = this.halfSpan * 0.72;
            grow((x, z) -> x * x + z * z <= radius * radius);
        }
    }

    public Mode mode() { return mode; }
    public double halfSpan() { return halfSpan; }
    /** Land path index of every cell, row by row; the world preset stores it as {@code biome_cells}. */
    public List<Integer> cells() { return Arrays.stream(cellBiome).boxed().toList(); }

    /** Typical vanilla-like share: common lowland biomes dominate, special ones stay rare. */
    public static int defaultWeight(String path) {
        return switch (path) {
            case "plains" -> 14;
            case "forest" -> 10;
            case "taiga", "savanna", "desert" -> 7;
            case "snowy_plains", "birch_forest" -> 6;
            case "dark_forest", "swamp", "jungle" -> 5;
            case "badlands", "stony_peaks", "jagged_peaks" -> 4;
            case "meadow", "mangrove_swamp" -> 3;
            case "cherry_grove", "pale_garden" -> 2;
            case "mushroom_fields" -> 1;
            default -> 3;
        };
    }

    /** Smooth climate at a point; used for cave biomes, which do not follow land regions. */
    public Climate climate(double x, double z) {
        double warpX = warp(x, z, 701);
        double warpZ = warp(x, z, 709);
        double wx = x + warpX;
        double wz = z + warpZ;
        double mountains = 0.5 + field(wx / (scale * 1.1), wz / (scale * 1.1), 503) * 0.5;
        return new Climate(temperatureField(wx, wz), humidityField(wx, wz), mountains, warpX, warpZ);
    }

    /**
     * Sea temperature from the same field as the land, so oceans match the coast next to them. In zone
     * mode the sea by the shore takes the climate of the zone behind it and fades into the broad zone
     * field further out, where continentalness falls.
     */
    public double oceanTemperature(double x, double z, double continentalness) {
        double temperature;
        if (mode != Mode.ZONES) {
            temperature = 0.5 + axis(x, z) * 0.42 + field(x / (scale * 2.6), z / (scale * 2.6), 331) * 0.22;
        } else {
            double coast = Math.max(0.0, Math.min(1.0, (continentalness + 0.9) / 0.6));
            double open = 0.5 + zoneField(x, z) * 0.62;
            temperature = open + (seaOf(idealTemperature(landPath(x, z))) - open) * coast;
        }
        // Strong climate only by the shore; out at sea it fades to temperate water. Frozen sea with
        // icebergs reaching to the horizon hid the island.
        double nearShore = Math.max(0.0, Math.min(1.0, (continentalness + 0.75) / 0.45));
        temperature = 0.5 + (temperature - 0.5) * (0.4 + 0.6 * nearShore);
        return continentalness < FROZEN_SEA_LIMIT ? Math.max(temperature, 0.17) : temperature;
    }

    /** Continentalness past which the sea is never frozen, about 160 blocks out from the coast. */
    private static final double FROZEN_SEA_LIMIT = -0.45;

    /** Index into the land path list, or -1 when no land biome is enabled. */
    public int landIndex(double x, double z) {
        if (paths.length == 0) return -1;
        double wx = (x + warp(x, z, 701)) / cellSize;
        double wz = (z + warp(x, z, 709)) / cellSize;
        int cx = (int)Math.floor(wx);
        int cz = (int)Math.floor(wz);
        double best = Double.POSITIVE_INFINITY;
        int bestX = cx;
        int bestZ = cz;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int gx = cx + dx;
                int gz = cz + dz;
                double px = gx + jitter(gx, gz, 11);
                double pz = gz + jitter(gx, gz, 13);
                double distance = (px - wx) * (px - wx) + (pz - wz) * (pz - wz);
                if (distance < best) {
                    best = distance;
                    bestX = gx;
                    bestZ = gz;
                }
            }
        }
        // Far out at sea the nearest edge cell is as good as any: no land is there.
        int gx = Math.max(-cellRange, Math.min(cellRange, bestX));
        int gz = Math.max(-cellRange, Math.min(cellRange, bestZ));
        int index = cellBiome[slot(gx, gz)];
        return index >= 0 ? index : heaviest();
    }

    public String landPath(double x, double z) {
        int index = landIndex(x, z);
        return index < 0 ? "plains" : paths[index];
    }

    /** Sand shore matching the inland biome; the biome source turns steep rocky coast into stony shore. */
    public String shorePath(double x, double z) {
        return isSnowy(landPath(x, z)) ? "snowy_beach" : "beach";
    }

    public boolean frozenAt(double x, double z) { return isSnowy(landPath(x, z)); }

    /** Closest substitutes, in order, when a non-land biome is disabled. */
    public static String[] fallbacks(String preferredPath) {
        return switch (preferredPath) {
            case "deep_frozen_ocean" -> new String[] {"deep_frozen_ocean", "frozen_ocean", "deep_cold_ocean", "cold_ocean"};
            case "deep_cold_ocean" -> new String[] {"deep_cold_ocean", "cold_ocean", "deep_ocean", "ocean"};
            case "deep_lukewarm_ocean" -> new String[] {"deep_lukewarm_ocean", "lukewarm_ocean", "deep_ocean", "ocean"};
            case "frozen_ocean" -> new String[] {"frozen_ocean", "deep_frozen_ocean", "cold_ocean", "deep_cold_ocean"};
            case "cold_ocean" -> new String[] {"cold_ocean", "deep_cold_ocean", "ocean", "deep_ocean"};
            case "lukewarm_ocean" -> new String[] {"lukewarm_ocean", "deep_lukewarm_ocean", "warm_ocean", "ocean"};
            case "deep_ocean" -> new String[] {"deep_ocean", "ocean", "deep_cold_ocean", "deep_lukewarm_ocean"};
            default -> new String[] {preferredPath};
        };
    }

    public static boolean isSnowy(String path) {
        return switch (path) {
            case "snowy_plains", "ice_spikes", "snowy_taiga", "grove",
                 "jagged_peaks", "frozen_peaks", "snowy_slopes" -> true;
            default -> false;
        };
    }

    public static boolean isMountain(String path) {
        int family = landFamily(path);
        return family == 14 || family == 15;
    }

    /**
     * Peaks and cherry groves follow the terrain's height instead of a share, as in vanilla: flat stone
     * fields and cherry trees on lowland looked wrong.
     */
    public static boolean isAltitudeBiome(String path) {
        return switch (path) {
            case "stony_peaks", "jagged_peaks", "frozen_peaks", "cherry_grove" -> true;
            default -> false;
        };
    }

    /** Small patches on high slopes. Leave low hills and summits to the underlying layout. */
    public boolean cherryHill(double x, double z, double surfaceY) {
        return surfaceY >= 120 && surfaceY < 145
            && field(x / (scale * 0.55), z / (scale * 0.55), 811) > 0.32;
    }

    /** Depth estimates the base surface, not the exact waterline. Leave room for dry banks. */
    public static boolean riverChannel(double surfaceY, double erosion, double weirdness) {
        // Only mark the low core. The last few blocks below sea level often rise above it
        // after the 3D terrain noise is added, especially in deserts and badlands.
        return surfaceY <= 53 && erosion >= -0.375 && Math.abs(weirdness) <= 0.022;
    }

    /** Ideal temperature of a land biome; variants share their family's value. */
    public static double idealTemperature(String path) {
        int family = landFamily(path);
        return family < 0 ? 0.5 : IDEALS[family][0];
    }

    /**
     * Grows one connected piece per enabled biome over the cells whose centre is land. Each piece
     * starts at the cell that best fits its climate and takes cells in order of path cost, until its
     * share of the land is filled. In zone mode the land is first split into warm, temperate and cold
     * zones the same way, and each zone then grows its own biomes, so cold and warm biomes appear once
     * per zone. Leftover land and the sea then join the nearest piece.
     */
    public void grow(LandTest land) {
        Arrays.fill(cellBiome, -1);
        int count = cellBiome.length;
        boolean[] isLand = new boolean[count];
        List<Integer> landSlots = new ArrayList<>();
        for (int gz = -cellRange; gz <= cellRange; gz++) {
            for (int gx = -cellRange; gx <= cellRange; gx++) {
                int slot = slot(gx, gz);
                if (land.isLand(cellPointX(gx, gz), cellPointZ(gx, gz))) {
                    isLand[slot] = true;
                    landSlots.add(slot);
                }
            }
        }
        List<Integer> active = new ArrayList<>();
        for (int i = 0; i < paths.length; i++) if (weights[i] > 0.0 && !isAltitudeBiome(paths[i])) active.add(i);
        if (active.isEmpty() || landSlots.isEmpty()) {
            Arrays.fill(cellBiome, heaviest());
            return;
        }
        double[] pathTemperature = new double[paths.length];
        for (int i = 0; i < paths.length; i++) pathTemperature[i] = idealTemperature(paths[i]);
        double[] temperatureRank = rank(landSlots, cellTemperature, count);
        double[] humidityRank = rank(landSlots, cellHumidity, count);
        int[] quota = quotas(active, landSlots.size());
        Targets targets = targets(active, quota, landSlots.size());

        if (mode == Mode.ZONES) {
            growZones(active, isLand, landSlots, temperatureRank, pathTemperature);
        } else {
            growPieces(cellBiome, isLand, landSlots, toArray(active), quota, targets,
                temperatureRank, humidityRank, pathTemperature, SEED_SPACING);
        }

        // Enclosed leftover land joins the piece next to it, then shares are evened out, then the sea
        // (and land on islets no seed reached) joins the nearest piece.
        spread(cellBiome, isLand);
        // Zone mode repeats cold and warm biomes in several pieces, which balancing cannot handle.
        if (mode != Mode.ZONES) balance(active, quota, isLand, temperatureRank, humidityRank, targets, pathTemperature);
        spreadNearest(cellBiome);
    }

    /**
     * Every free cell takes the value of the closest owned cell by real distance. A plain breadth-first
     * fill would draw long straight stripes across the open sea.
     */
    private void spreadNearest(int[] owner) {
        double[] best = new double[owner.length];
        int[] source = new int[owner.length];
        Arrays.fill(best, Double.POSITIVE_INFINITY);
        PriorityQueue<double[]> queue = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        for (int slot = 0; slot < owner.length; slot++) {
            if (owner[slot] < 0) continue;
            best[slot] = 0.0;
            source[slot] = slot;
            queue.add(new double[] {0.0, slot});
        }
        while (!queue.isEmpty()) {
            double[] step = queue.poll();
            int slot = (int)step[1];
            if (step[0] > best[slot]) continue;
            for (int neighbour : neighbours(slot)) {
                if (neighbour < 0 || owner[neighbour] >= 0 && best[neighbour] == 0.0) continue;
                double distance = cellDistance(neighbour, source[slot]);
                if (distance >= best[neighbour]) continue;
                best[neighbour] = distance;
                source[neighbour] = source[slot];
                queue.add(new double[] {distance, neighbour});
            }
        }
        for (int slot = 0; slot < owner.length; slot++) {
            if (owner[slot] < 0 && best[slot] < Double.POSITIVE_INFINITY) owner[slot] = owner[source[slot]];
        }
    }

    /** Target ranks of a set of pieces: cold to hot along temperature, climate or random humidity. */
    private record Targets(double[] temperature, double[] humidity) {}

    private static final double SEED_SPACING = 0.08;
    private static final double COLD_ZONE = 0.35;
    private static final double WARM_ZONE = 0.70;

    /** Sorts {@code active} cold to hot and gives each piece its band of the land, in that order. */
    private Targets targets(List<Integer> active, int[] quota, int landCount) {
        Integer[] order = new Integer[active.size()];
        for (int b = 0; b < order.length; b++) order[b] = b;
        Arrays.sort(order, (a, b) -> {
            int byTemperature = Double.compare(idealTemperature(paths[active.get(a)]), idealTemperature(paths[active.get(b)]));
            return byTemperature != 0 ? byTemperature : Integer.compare(active.get(a), active.get(b));
        });
        double[] temperature = new double[order.length];
        double[] humidity = new double[order.length];
        double cumulative = 0.0;
        for (int b : order) {
            temperature[b] = (cumulative + quota[b] * 0.5) / landCount;
            cumulative += quota[b];
            int family = landFamily(paths[active.get(b)]);
            // Random and zone modes keep the cold-to-hot order but scatter biomes across the other axis.
            humidity[b] = mode != Mode.CLIMATE || family < 0
                ? 0.08 + 0.84 * unit(active.get(b), 0, 1613)
                : IDEALS[family][1];
        }
        return new Targets(temperature, humidity);
    }

    /**
     * Zone mode: the coldest land, as much as the cold biomes ask for, becomes cold zones and the
     * warmest becomes warm zones. The temperature field is smooth, so a temperate band always lies
     * between them. Every separate cold or warm area gets its own full set of cold or warm biomes;
     * temperate areas share the temperate biomes.
     */
    private void growZones(List<Integer> active, boolean[] isLand, List<Integer> landSlots,
                           double[] temperatureRank, double[] pathTemperature) {
        int landCount = landSlots.size();
        List<List<Integer>> kinds = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        double[] kindWeight = new double[3];
        double total = 0.0;
        for (int index : active) {
            int kind = zoneKind(pathTemperature[index]);
            kinds.get(kind).add(index);
            kindWeight[kind] += weights[index];
            total += weights[index];
        }
        double coldShare = kindWeight[0] / total;
        double warmShare = kindWeight[2] / total;
        int[] kindOf = new int[cellBiome.length];
        Arrays.fill(kindOf, -1);
        for (int slot : landSlots) {
            double rank = temperatureRank[slot];
            kindOf[slot] = rank < coldShare ? 0 : rank > 1.0 - warmShare ? 2 : 1;
        }
        // Where cold and warm land meet anyway, both sides become temperate: a buffer between them.
        List<Integer> buffer = new ArrayList<>();
        for (int slot : landSlots) {
            if (kindOf[slot] != 0) continue;
            for (int neighbour : around(slot)) {
                if (neighbour >= 0 && isLand[neighbour] && kindOf[neighbour] == 2) {
                    buffer.add(slot);
                    buffer.add(neighbour);
                }
            }
        }
        if (!kinds.get(1).isEmpty()) for (int slot : buffer) kindOf[slot] = 1;
        int[] zoneOf = new int[cellBiome.length];
        Arrays.fill(zoneOf, -1);
        List<List<Integer>> zoneCells = new ArrayList<>();
        List<Integer> zoneKinds = new ArrayList<>();
        for (int slot : landSlots) {
            if (zoneOf[slot] >= 0) continue;
            zoneCells.add(collect(slot, zoneOf, zoneCells.size(), kindOf, isLand));
            zoneKinds.add(kindOf[slot]);
        }
        // Specks too small for a set of biomes join the temperate land around them.
        int minimum = Math.max(4, landCount / 25);
        for (int z = 0; z < zoneCells.size(); z++) {
            int kind = zoneKinds.get(z);
            if (kind == 1 || zoneCells.get(z).size() >= minimum || largestOfKind(zoneCells, zoneKinds, z)) continue;
            for (int slot : zoneCells.get(z)) kindOf[slot] = 1;
        }
        if (kinds.get(1).isEmpty()) {
            for (int slot : landSlots) if (kindOf[slot] == 1) kindOf[slot] = temperatureRank[slot] < 0.5 ? 0 : 2;
        }
        Arrays.fill(zoneOf, -1);
        zoneCells.clear();
        zoneKinds.clear();
        for (int slot : landSlots) {
            if (zoneOf[slot] >= 0) continue;
            zoneCells.add(collect(slot, zoneOf, zoneCells.size(), kindOf, isLand));
            zoneKinds.add(kindOf[slot]);
        }

        // Temperate biomes are spread over the temperate areas, the biggest areas taking the most.
        List<List<Integer>> members = new ArrayList<>();
        double[] room = new double[zoneCells.size()];
        for (int z = 0; z < zoneCells.size(); z++) {
            int kind = zoneKinds.get(z);
            members.add(kind == 1 ? new ArrayList<>() : kinds.get(kind));
            room[z] = kind == 1 ? zoneCells.get(z).size() : 0.0;
        }
        List<Integer> temperate = new ArrayList<>(kinds.get(1));
        temperate.sort((a, b) -> weights[b] != weights[a] ? Double.compare(weights[b], weights[a]) : Integer.compare(a, b));
        double temperateCells = 0.0;
        for (double cells : room) temperateCells += cells;
        for (int index : temperate) {
            int roomiest = -1;
            for (int z = 0; z < room.length; z++) {
                if (zoneKinds.get(z) == 1 && (roomiest < 0 || room[z] > room[roomiest])) roomiest = z;
            }
            if (roomiest < 0) break;
            members.get(roomiest).add(index);
            room[roomiest] -= weights[index] / kindWeight[1] * temperateCells;
        }

        for (int z = 0; z < zoneCells.size(); z++) {
            List<Integer> slots = zoneCells.get(z);
            List<Integer> zoneMembers = members.get(z);
            if (zoneMembers.isEmpty()) continue;
            boolean[] inZone = new boolean[cellBiome.length];
            for (int slot : slots) inZone[slot] = true;
            int[] quota = quotas(zoneMembers, slots.size());
            growPieces(cellBiome, inZone, slots, toArray(zoneMembers), quota, targets(zoneMembers, quota, slots.size()),
                rank(slots, cellTemperature, cellBiome.length), rank(slots, cellHumidity, cellBiome.length),
                pathTemperature, SEED_SPACING);
            // A zone too small for all its biomes still has to be covered.
            spread(cellBiome, inZone);
        }
    }

    /** Flood fill of land cells of one kind, marking them with {@code zone}; returns the cells. */
    private List<Integer> collect(int start, int[] zoneOf, int zone, int[] kindOf, boolean[] isLand) {
        List<Integer> cells = new ArrayList<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        queue.add(start);
        zoneOf[start] = zone;
        while (!queue.isEmpty()) {
            int slot = queue.poll();
            cells.add(slot);
            for (int neighbour : neighbours(slot)) {
                if (neighbour < 0 || !isLand[neighbour] || zoneOf[neighbour] >= 0 || kindOf[neighbour] != kindOf[start]) continue;
                zoneOf[neighbour] = zone;
                queue.add(neighbour);
            }
        }
        return cells;
    }

    private static boolean largestOfKind(List<List<Integer>> zoneCells, List<Integer> zoneKinds, int zone) {
        for (int z = 0; z < zoneCells.size(); z++) {
            if (z != zone && zoneKinds.get(z).equals(zoneKinds.get(zone))
                && zoneCells.get(z).size() >= zoneCells.get(zone).size()) return false;
        }
        return true;
    }

    private static int zoneKind(double temperature) {
        return temperature < COLD_ZONE ? 0 : temperature > WARM_ZONE ? 2 : 1;
    }

    /**
     * One growth round: every piece starts at its best seed cell among the allowed cells and takes
     * free neighbours in order of path cost until it reaches its quota. {@code owner} receives
     * {@code values[b]} for the cells of piece b; {@code valueTemperature} gives the temperature of
     * every value found in {@code owner}, for the contrast check.
     */
    private void growPieces(int[] owner, boolean[] allowed, List<Integer> slots, int[] values, int[] quota,
                            Targets targets, double[] temperatureRank, double[] humidityRank,
                            double[] valueTemperature, double spacing) {
        int pieces = values.length;
        int[] seedSlot = placeSeeds(owner, slots, quota, targets, temperatureRank, humidityRank, spacing);
        int[] filled = new int[pieces];
        PriorityQueue<double[]> frontier = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        for (int b = 0; b < pieces; b++) {
            if (seedSlot[b] >= 0) frontier.add(new double[] {0.0, seedSlot[b], b});
        }
        while (!frontier.isEmpty()) {
            double[] step = frontier.poll();
            int slot = (int)step[1];
            int b = (int)step[2];
            if (owner[slot] >= 0 || filled[b] >= quota[b]) continue;
            owner[slot] = values[b];
            filled[b]++;
            for (int neighbour : neighbours(slot)) {
                if (neighbour < 0 || !allowed[neighbour] || owner[neighbour] >= 0) continue;
                double dt = temperatureRank[neighbour] - targets.temperature()[b];
                double dh = humidityRank[neighbour] - targets.humidity()[b];
                double cost = 1.0 + 9.0 * dt * dt + 1.5 * dh * dh + 0.7 * unit(neighbour, values[b], 1621)
                    + contrastPenalty(owner, valueTemperature, neighbour, valueTemperature[values[b]]);
                // Bigger shares spread faster, so all pieces fill up at about the same time
                // instead of large ones getting boxed in by small neighbours.
                frontier.add(new double[] {step[0] + cost / Math.sqrt(quota[b]), neighbour, b});
            }
        }
    }

    /** Breadth-first from every owned cell into free ones; only allowed cells when {@code within} is given. */
    private void spread(int[] owner, boolean[] within) {
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int slot = 0; slot < owner.length; slot++) {
            if (owner[slot] >= 0 && (within == null || within[slot])) queue.add(slot);
        }
        while (!queue.isEmpty()) {
            int slot = queue.poll();
            for (int neighbour : neighbours(slot)) {
                if (neighbour < 0 || owner[neighbour] >= 0 || (within != null && !within[neighbour])) continue;
                owner[neighbour] = owner[slot];
                queue.add(neighbour);
            }
        }
    }

    /**
     * Pieces boxed in by their neighbours end up short of their share. Hand them border cells from
     * pieces that have too many, as long as the giving piece stays in one part.
     */
    private void balance(List<Integer> active, int[] quota, boolean[] isLand, double[] temperatureRank,
                         double[] humidityRank, Targets targets, double[] pathTemperature) {
        int[] local = new int[paths.length];
        Arrays.fill(local, -1);
        for (int b = 0; b < active.size(); b++) local[active.get(b)] = b;
        int[] filled = new int[active.size()];
        for (int slot = 0; slot < cellBiome.length; slot++) {
            if (isLand[slot] && cellBiome[slot] >= 0 && local[cellBiome[slot]] >= 0) filled[local[cellBiome[slot]]]++;
        }
        for (int round = 0; round < cellBiome.length; round++) {
            int bestSlot = -1;
            int bestTaker = -1;
            double bestCost = Double.POSITIVE_INFINITY;
            for (int slot = 0; slot < cellBiome.length; slot++) {
                if (!isLand[slot] || cellBiome[slot] < 0 || local[cellBiome[slot]] < 0) continue;
                int giver = local[cellBiome[slot]];
                if (filled[giver] <= quota[giver]) continue;
                for (int neighbour : neighbours(slot)) {
                    if (neighbour < 0 || cellBiome[neighbour] < 0 || cellBiome[neighbour] == cellBiome[slot]) continue;
                    int taker = local[cellBiome[neighbour]];
                    if (taker < 0 || filled[taker] >= quota[taker]) continue;
                    double dt = temperatureRank[slot] - targets.temperature()[taker];
                    double dh = humidityRank[slot] - targets.humidity()[taker];
                    double cost = 9.0 * dt * dt + 1.5 * dh * dh
                        + contrastPenalty(cellBiome, pathTemperature, slot, pathTemperature[active.get(taker)])
                        - (quota[taker] - filled[taker]) * 0.05;
                    if (cost < bestCost && staysConnected(slot, isLand)) {
                        bestCost = cost;
                        bestSlot = slot;
                        bestTaker = taker;
                    }
                }
            }
            if (bestSlot < 0) return;
            filled[local[cellBiome[bestSlot]]]--;
            filled[bestTaker]++;
            cellBiome[bestSlot] = active.get(bestTaker);
        }
    }

    /** Whether the piece owning this cell would still be one part without it. */
    private boolean staysConnected(int removed, boolean[] isLand) {
        int owner = cellBiome[removed];
        int start = -1;
        int size = 0;
        for (int slot = 0; slot < cellBiome.length; slot++) {
            if (slot == removed || !isLand[slot] || cellBiome[slot] != owner) continue;
            size++;
            if (start < 0) start = slot;
        }
        if (start < 0) return false;
        boolean[] seen = new boolean[cellBiome.length];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        queue.add(start);
        seen[start] = true;
        int reached = 0;
        while (!queue.isEmpty()) {
            int slot = queue.poll();
            reached++;
            for (int neighbour : neighbours(slot)) {
                if (neighbour < 0 || neighbour == removed || seen[neighbour] || !isLand[neighbour]
                    || cellBiome[neighbour] != owner) continue;
                seen[neighbour] = true;
                queue.add(neighbour);
            }
        }
        return reached == size;
    }

    private int[] placeSeeds(int[] owner, List<Integer> slots, int[] quota, Targets targets,
                             double[] temperatureRank, double[] humidityRank, double spacing) {
        int pieces = quota.length;
        Integer[] order = new Integer[pieces];
        for (int b = 0; b < pieces; b++) order[b] = b;
        // Big pieces pick first so they are not squeezed between small ones.
        Arrays.sort(order, (a, b) -> quota[b] != quota[a] ? Integer.compare(quota[b], quota[a]) : Integer.compare(a, b));
        int[] seedSlot = new int[pieces];
        Arrays.fill(seedSlot, -1);
        List<Integer> placed = new ArrayList<>();
        for (int b : order) {
            int best = -1;
            double bestScore = Double.POSITIVE_INFINITY;
            for (int slot : slots) {
                if (owner[slot] >= 0) continue;
                double dt = temperatureRank[slot] - targets.temperature()[b];
                double dh = humidityRank[slot] - targets.humidity()[b];
                double score = 9.0 * dt * dt + 1.5 * dh * dh + 0.02 * unit(slot, b, 1627);
                for (int p : placed) {
                    int other = seedSlot[p];
                    if (other == slot) { score = Double.POSITIVE_INFINITY; break; }
                    double gap = (Math.sqrt(quota[b]) + Math.sqrt(quota[p])) * 0.6;
                    double distance = cellDistance(slot, other);
                    if (distance < gap) score += (gap - distance) * (gap - distance) * spacing;
                }
                if (score < bestScore) {
                    bestScore = score;
                    best = slot;
                }
            }
            seedSlot[b] = best;
            if (best >= 0) placed.add(b);
        }
        return seedSlot;
    }

    /** Strong extra cost for touching a piece of very different temperature, such as snow next to desert. */
    private double contrastPenalty(int[] owner, double[] valueTemperature, int slot, double temperature) {
        double penalty = 0.0;
        for (int neighbour : neighbours(slot)) {
            if (neighbour < 0 || owner[neighbour] < 0) continue;
            double gap = Math.abs(valueTemperature[owner[neighbour]] - temperature);
            if (gap > 0.40) penalty += 30.0 * (gap - 0.40) + 4.0;
        }
        return penalty;
    }

    /** Split of {@code cells} land cells by weight; every listed biome gets at least one cell. */
    private int[] quotas(List<Integer> members, int cells) {
        double[] memberWeights = new double[members.size()];
        double total = 0.0;
        for (int b = 0; b < memberWeights.length; b++) {
            memberWeights[b] = weights[members.get(b)];
            total += memberWeights[b];
        }
        return largestRemainder(memberWeights, total, cells);
    }

    private static int[] largestRemainder(double[] shares, double total, int cells) {
        int pieces = shares.length;
        int[] quota = new int[pieces];
        double[] remainder = new double[pieces];
        int assigned = 0;
        for (int b = 0; b < pieces; b++) {
            double exact = shares[b] / total * cells;
            quota[b] = Math.max(1, (int)Math.floor(exact));
            remainder[b] = exact - Math.floor(exact);
            assigned += quota[b];
        }
        while (assigned < cells) {
            int best = 0;
            for (int b = 1; b < pieces; b++) if (remainder[b] > remainder[best]) best = b;
            quota[best]++;
            remainder[best] = -1.0;
            assigned++;
        }
        return quota;
    }

    private static int[] toArray(List<Integer> values) {
        return values.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Position of every listed cell's value among the listed cells, from 0 to 1. */
    private static double[] rank(List<Integer> slots, double[] values, int count) {
        Integer[] sorted = slots.toArray(Integer[]::new);
        Arrays.sort(sorted, (a, b) -> Double.compare(values[a], values[b]));
        double[] result = new double[count];
        for (int i = 0; i < sorted.length; i++) result[sorted[i]] = (i + 0.5) / sorted.length;
        return result;
    }

    private int[] neighbours(int slot) {
        int gx = slot % cellWidth;
        int gz = slot / cellWidth;
        return new int[] {
            gx > 0 ? slot - 1 : -1,
            gx < cellWidth - 1 ? slot + 1 : -1,
            gz > 0 ? slot - cellWidth : -1,
            gz < cellWidth - 1 ? slot + cellWidth : -1
        };
    }

    /** The eight cells around a cell, -1 past the edge. */
    private int[] around(int slot) {
        int gx = slot % cellWidth;
        int gz = slot / cellWidth;
        int[] result = new int[8];
        int i = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                boolean inside = gx + dx >= 0 && gx + dx < cellWidth && gz + dz >= 0 && gz + dz < cellWidth;
                result[i++] = inside ? slot + dz * cellWidth + dx : -1;
            }
        }
        return result;
    }

    private double cellDistance(int a, int b) {
        double dx = a % cellWidth - b % cellWidth;
        double dz = a / cellWidth - b / cellWidth;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private int heaviest() {
        int best = -1;
        for (int i = 0; i < paths.length; i++) {
            if (isAltitudeBiome(paths[i])) continue;
            if (best < 0 || weights[i] > weights[best]) best = i;
        }
        return best >= 0 || paths.length == 0 ? best : 0;
    }

    private int slot(int gx, int gz) { return (gz + cellRange) * cellWidth + gx + cellRange; }
    private double cellPointX(int gx, int gz) { return (gx + jitter(gx, gz, 11)) * cellSize; }
    private double cellPointZ(int gx, int gz) { return (gz + jitter(gx, gz, 13)) * cellSize; }
    private double jitter(int gx, int gz, int salt) { return 0.1 + 0.8 * unit(gx, gz, salt); }

    /** Position along the cold-to-hot axis, -1 at the cold edge of the island and 1 at the hot edge. */
    private double axis(double x, double z) {
        return Math.max(-1.25, Math.min(1.25, (x * axisX + z * axisZ) / halfSpan));
    }

    private double temperatureField(double x, double z) {
        if (mode == Mode.ZONES) return 0.5 + zoneField(x, z) * 0.5;
        double noise = field(x / (scale * 1.8), z / (scale * 1.8), 307);
        return 0.5 + axis(x, z) * 0.55 + noise * (mode == Mode.RANDOM ? 0.24 : 0.16);
    }

    /** Sea next to a zone takes the zone's climate: frozen by snow, warm by desert and jungle. */
    private static double seaOf(double landTemperature) {
        if (landTemperature < 0.2) return 0.1;
        if (landTemperature < COLD_ZONE) return 0.25;
        if (landTemperature > 0.85) return 0.9;
        if (landTemperature > WARM_ZONE) return 0.75;
        return 0.5;
    }

    /** Broad warm and cold patches, two or three across the island, in roughly [-1, 1]. */
    private double zoneField(double x, double z) {
        double size = halfSpan * 0.75;
        return field(x / size, z / size, 317);
    }

    private double humidityField(double x, double z) {
        return 0.5 + field(x / (scale * 2.0), z / (scale * 2.0), 401) * 0.5;
    }

    /** Displacement that bends cell borders; stronger fine octaves would fold space into specks. */
    private double warp(double x, double z, int salt) {
        double size = cellSize;
        double broad = gradientNoise(x / (size * 1.4), z / (size * 1.4), salted(salt));
        double rx = x * 0.8 - z * 0.6;
        double rz = x * 0.6 + z * 0.8;
        double medium = gradientNoise(rx / (size * 0.55), rz / (size * 0.55), salted(salt + 1));
        double fine = gradientNoise(rz / (size * 0.21), -rx / (size * 0.21), salted(salt + 2));
        return size * (0.45 * broad + 0.10 * medium + 0.025 * fine);
    }

    /** Two-octave smooth field in roughly [-1, 1]. */
    private double field(double x, double z, int salt) {
        double first = gradientNoise(x, z, salted(salt));
        double second = gradientNoise(x * 1.6 - z * 1.2 + 7.3, x * 1.2 + z * 1.6 - 3.1, salted(salt + 1));
        return (first + second * 0.35) / 1.35;
    }

    private double unit(int x, int z, int salt) {
        long value = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL) ^ (salt * 0x165667B19E3779F9L);
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return ((value ^ (value >>> 31)) >>> 11) * 0x1.0p-53;
    }

    public static int landFamily(String path) {
        return switch (path) {
            case "snowy_plains", "ice_spikes" -> 0;
            case "taiga", "dappled_forest", "snowy_taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga" -> 1;
            case "birch_forest", "old_growth_birch_forest" -> 2;
            case "forest", "flower_forest", "windswept_forest" -> 3;
            case "plains", "sunflower_plains" -> 4;
            case "meadow", "grove" -> 5;
            case "cherry_grove" -> 6;
            case "dark_forest" -> 7;
            case "swamp" -> 8;
            case "mangrove_swamp" -> 9;
            case "jungle", "bamboo_jungle", "sparse_jungle" -> 10;
            case "savanna", "savanna_plateau", "windswept_savanna" -> 11;
            case "desert" -> 12;
            case "badlands", "eroded_badlands", "wooded_badlands" -> 13;
            case "stony_peaks", "windswept_hills", "windswept_gravelly_hills" -> 14;
            case "jagged_peaks", "frozen_peaks", "snowy_slopes" -> 15;
            case "mushroom_fields" -> 16;
            case "pale_garden" -> 17;
            default -> -1;
        };
    }

    private int salted(int salt) {
        long mixed = seed + 0x9E3779B97F4A7C15L * salt;
        mixed = (mixed ^ (mixed >>> 30)) * 0xBF58476D1CE4E5B9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94D049BB133111EBL;
        return (int)(mixed ^ (mixed >>> 31));
    }

    /** Perlin gradient noise scaled to roughly [-1, 1]. */
    public static double gradientNoise(double x, double z, int seed) {
        int x0 = (int)Math.floor(x);
        int z0 = (int)Math.floor(z);
        double fx = x - x0;
        double fz = z - z0;
        double u = fade(fx);
        double v = fade(fz);
        double a = lerp(dot(x0, z0, seed, fx, fz), dot(x0 + 1, z0, seed, fx - 1.0, fz), u);
        double b = lerp(dot(x0, z0 + 1, seed, fx, fz - 1.0), dot(x0 + 1, z0 + 1, seed, fx - 1.0, fz - 1.0), u);
        return lerp(a, b, v) * 1.42;
    }

    private static double dot(int x, int z, int seed, double dx, double dz) {
        int value = x * 0x1f1f1f1f ^ z * 0x6c8e9cf5 ^ seed * 0x9e3779b9;
        value ^= value >>> 16;
        value *= 0x7feb352d;
        value ^= value >>> 15;
        int index = value & (GRADIENTS - 1);
        return GRADIENT_X[index] * dx + GRADIENT_Z[index] * dz;
    }

    private static double fade(double t) { return t * t * t * (t * (t * 6.0 - 15.0) + 10.0); }
    private static double lerp(double a, double b, double delta) { return a + (b - a) * delta; }
}
