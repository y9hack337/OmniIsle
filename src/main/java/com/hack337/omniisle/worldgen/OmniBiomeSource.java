package com.hack337.omniisle.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.hack337.omniisle.OmniIsleIds;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.biome.source.util.MultiNoiseUtil;

/** A climate-based primary-biome source with broad, organically curved regions. */
public final class OmniBiomeSource extends BiomeSource {
    /**
     * Vanilla terrain can remain a few blocks above sea level after it has entered
     * negative continentalness. Keep that exposed shelf in a shore biome so the
     * visible order is inland biome -> beach -> shallow ocean.
     */
    private static final double OCEAN_START = -0.30;
    private static final double INLAND_START = 0.02;
    private static final int SANDY_BEACH_MAX_Y = 70;
    private static final int ROCKY_COAST_MAX_Y = 86;
    /** Base height from which the terrain counts as a mountain top and takes a peak biome. */
    private static final int PEAK_MIN_Y = 145;
    /** Only the most eroded, hill-backed coast is rocky; the height check keeps flat shelves sandy. */
    private static final double STONY_SHORE_EROSION = -0.7;
    private static final int STONY_SHORE_MIN_Y = 66;
    /** Shallower than this below sea level 63 is still beach; deeper shelf is ocean. */
    private static final int SHORE_MIN_Y = 59;
    /** The depth density falls by one unit every 128 blocks, so y + depth * 128 is the base height. */
    private static final double DEPTH_BLOCKS_PER_UNIT = 128.0;

    public static final MapCodec<OmniBiomeSource> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        Biome.REGISTRY_CODEC.listOf().fieldOf("land_biomes").forGetter(s -> s.landBiomes),
        Biome.REGISTRY_CODEC.listOf().optionalFieldOf("enabled_land_biomes", List.of()).forGetter(s -> s.enabledLandBiomes),
        Biome.REGISTRY_CODEC.listOf().fieldOf("shore_biomes").forGetter(s -> s.shoreBiomes),
        Biome.REGISTRY_CODEC.listOf().optionalFieldOf("enabled_shore_biomes", List.of()).forGetter(s -> s.enabledShoreBiomes),
        Biome.REGISTRY_CODEC.listOf().fieldOf("ocean_biomes").forGetter(s -> s.oceanBiomes),
        Biome.REGISTRY_CODEC.listOf().optionalFieldOf("enabled_ocean_biomes", List.of()).forGetter(s -> s.enabledOceanBiomes),
        Biome.REGISTRY_CODEC.listOf().optionalFieldOf("river_biomes", List.of()).forGetter(s -> s.riverBiomes),
        Biome.REGISTRY_CODEC.listOf().optionalFieldOf("enabled_river_biomes", List.of()).forGetter(s -> s.enabledRiverBiomes),
        Biome.REGISTRY_CODEC.listOf().fieldOf("cave_biomes").forGetter(s -> s.caveBiomes),
        Biome.REGISTRY_CODEC.listOf().optionalFieldOf("enabled_cave_biomes", List.of()).forGetter(s -> s.enabledCaveBiomes),
        Codec.intRange(384, 2048).optionalFieldOf("climate_scale", 720).forGetter(s -> s.climateScale),
        Codec.LONG.optionalFieldOf("biome_seed", 0L).forGetter(s -> s.biomeSeed),
        LayoutSettings.CODEC.forGetter(s -> s.settings)
    ).apply(instance, OmniBiomeSource::new));

    /**
     * Settings of the 0.5.1 layout. They are read from the same JSON object as every other field;
     * a group of their own keeps the codec within its 16-field limit.
     */
    public record LayoutSettings(String distribution, Map<String, Double> landWeights, List<Double> climateBias,
                                 double islandHalfSpan, List<Integer> biomeCells,
                                 List<String> paintPalette, String biomePaint) {
        public static final MapCodec<LayoutSettings> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.optionalFieldOf("distribution", BiomeLayout.Mode.LEGACY.id).forGetter(LayoutSettings::distribution),
            Codec.unboundedMap(Codec.STRING, Codec.DOUBLE).optionalFieldOf("land_weights", Map.of()).forGetter(LayoutSettings::landWeights),
            // Written by 0.5.1 betas only; no longer used, kept so those presets still load.
            Codec.DOUBLE.listOf().optionalFieldOf("climate_bias", List.of()).forGetter(LayoutSettings::climateBias),
            Codec.DOUBLE.optionalFieldOf("island_half_span", BiomeLayout.DEFAULT_HALF_SPAN).forGetter(LayoutSettings::islandHalfSpan),
            Codec.INT.listOf().optionalFieldOf("biome_cells", List.of()).forGetter(LayoutSettings::biomeCells),
            Codec.STRING.listOf().optionalFieldOf("paint_palette", List.of()).forGetter(LayoutSettings::paintPalette),
            Codec.STRING.optionalFieldOf("biome_paint", "").forGetter(LayoutSettings::biomePaint)
        ).apply(instance, LayoutSettings::new));
    }

    private final List<RegistryEntry<Biome>> landBiomes;
    private final List<RegistryEntry<Biome>> enabledLandBiomes;
    private final List<RegistryEntry<Biome>> shoreBiomes;
    private final List<RegistryEntry<Biome>> enabledShoreBiomes;
    private final List<RegistryEntry<Biome>> oceanBiomes;
    private final List<RegistryEntry<Biome>> enabledOceanBiomes;
    private final List<RegistryEntry<Biome>> riverBiomes;
    private final List<RegistryEntry<Biome>> enabledRiverBiomes;
    private final List<RegistryEntry<Biome>> caveBiomes;
    private final List<RegistryEntry<Biome>> enabledCaveBiomes;
    private final int climateScale;
    private final long biomeSeed;
    private final LayoutSettings settings;
    /** Null for worlds created before 0.5.1, which keep the legacy thresholds. */
    private final BiomeLayout layout;
    private final String[] paint;
    private final Map<String, RegistryEntry<Biome>> surfaceByPath = new HashMap<>();
    private final Map<String, RegistryEntry<Biome>> enabledLandByPath = new HashMap<>();

    public OmniBiomeSource(List<RegistryEntry<Biome>> landBiomes,
                             List<RegistryEntry<Biome>> enabledLandBiomes,
                             List<RegistryEntry<Biome>> shoreBiomes,
                             List<RegistryEntry<Biome>> enabledShoreBiomes,
                             List<RegistryEntry<Biome>> oceanBiomes,
                             List<RegistryEntry<Biome>> enabledOceanBiomes,
                             List<RegistryEntry<Biome>> riverBiomes,
                             List<RegistryEntry<Biome>> enabledRiverBiomes,
                             List<RegistryEntry<Biome>> caveBiomes,
                             List<RegistryEntry<Biome>> enabledCaveBiomes,
                             int climateScale,
                             long biomeSeed,
                             LayoutSettings settings) {
        if (landBiomes.size() < 18 || shoreBiomes.size() < 3 || oceanBiomes.size() < 6
            || (!riverBiomes.isEmpty() && riverBiomes.size() < 2) || caveBiomes.size() < 3) {
            throw new IllegalArgumentException("OmniIsle biome palette is incomplete");
        }
        this.landBiomes = List.copyOf(landBiomes);
        this.enabledLandBiomes = enabledLandBiomes.isEmpty() ? this.landBiomes : List.copyOf(enabledLandBiomes);
        this.shoreBiomes = List.copyOf(shoreBiomes);
        this.enabledShoreBiomes = enabledShoreBiomes.isEmpty() ? this.shoreBiomes : List.copyOf(enabledShoreBiomes);
        this.oceanBiomes = List.copyOf(oceanBiomes);
        this.enabledOceanBiomes = enabledOceanBiomes.isEmpty() ? this.oceanBiomes : List.copyOf(enabledOceanBiomes);
        this.riverBiomes = List.copyOf(riverBiomes);
        this.enabledRiverBiomes = enabledRiverBiomes.isEmpty() ? this.riverBiomes : List.copyOf(enabledRiverBiomes);
        this.caveBiomes = List.copyOf(caveBiomes);
        this.enabledCaveBiomes = enabledCaveBiomes.isEmpty() ? this.caveBiomes : List.copyOf(enabledCaveBiomes);
        this.climateScale = climateScale;
        this.biomeSeed = biomeSeed;
        this.settings = settings;
        this.paint = BiomePaint.decode(settings.biomePaint(), settings.paintPalette());
        if (paint.length != 0) {
            Stream.of(this.enabledLandBiomes, this.enabledShoreBiomes, this.enabledOceanBiomes, this.enabledRiverBiomes)
                .flatMap(List::stream).forEach(entry -> surfaceByPath.putIfAbsent(path(entry), entry));
        }
        BiomeLayout.Mode mode = BiomeLayout.Mode.byId(settings.distribution());
        List<String> landPaths = this.enabledLandBiomes.stream().map(OmniBiomeSource::path).toList();
        this.enabledLandBiomes.forEach(entry -> enabledLandByPath.putIfAbsent(path(entry), entry));
        this.layout = mode == BiomeLayout.Mode.LEGACY ? null
            : new BiomeLayout(mode, biomeSeed, climateScale, settings.islandHalfSpan(), landPaths,
                settings.landWeights(), settings.biomeCells());
    }

    @Override
    protected Stream<RegistryEntry<Biome>> biomeStream() {
        return Stream.of(landBiomes, enabledLandBiomes, shoreBiomes, enabledShoreBiomes,
            oceanBiomes, enabledOceanBiomes, riverBiomes, enabledRiverBiomes,
            caveBiomes, enabledCaveBiomes).flatMap(List::stream).distinct();
    }

    @Override
    protected MapCodec<? extends BiomeSource> getCodec() {
        return CODEC;
    }

    @Override
    public RegistryEntry<Biome> getBiome(int biomeX, int biomeY, int biomeZ, MultiNoiseUtil.MultiNoiseSampler sampler) {
        MultiNoiseUtil.NoiseValuePoint point = sampler.sample(biomeX, biomeY, biomeZ);
        double continentalness = MultiNoiseUtil.toFloat(point.continentalnessNoise());
        int x = biomeX << 2;
        int y = biomeY << 2;
        int z = biomeZ << 2;
        if (y >= 0 && paint.length != 0) {
            int pixel = BiomePaint.index(x, z, settings.islandHalfSpan() * 2.0);
            if (pixel >= 0 && paint[pixel] != null) {
                RegistryEntry<Biome> manual = surfaceByPath.get(paint[pixel]);
                if (manual != null) return manual;
            }
        }
        if (layout != null) return layoutBiome(point, continentalness, x, y, z);
        Climate climate = climateAt(x, z, climateScale, biomeSeed);

        if (continentalness < OCEAN_START) return oceanBiome(climate, continentalness);
        if (continentalness < INLAND_START) {
            if (y > ROCKY_COAST_MAX_Y) return landBiome(climate, continentalness, x, z);
            if (y > SANDY_BEACH_MAX_Y) return elevatedCoast(climate, continentalness, x, z);
            return shoreBiome(climate);
        }
        double erosion = MultiNoiseUtil.toFloat(point.erosionNoise());
        double weirdness = MultiNoiseUtil.toFloat(point.weirdnessNoise());
        if (y >= 0 && !riverBiomes.isEmpty() && isRiverValley(continentalness, erosion, weirdness)) {
            return selectEnabled(enabledRiverBiomes, riverBiomes,
                climate.temperature < 0.26 ? "frozen_river" : "river");
        }
        // Several surface structures probe their biome at a low placeholder Y before
        // selecting terrain height. Keep Y >= 0 surface-stable; caves remain below zero.
        if (y < 0 && shouldUseCaveBiome(x, y, z, point)) return caveBiome(climate, x, y, z);
        return landBiome(climate, continentalness, x, z);
    }

    private RegistryEntry<Biome> layoutBiome(MultiNoiseUtil.NoiseValuePoint point, double continentalness,
                                             int x, int y, int z) {
        if (continentalness < OCEAN_START) return layoutOcean(continentalness, x, z);
        // Underground stays cave or inland biome even below the coast, so shore biomes never
        // reach down through the whole world.
        if (y < 0 && shouldUseCaveBiome(x, y, z, point)) {
            BiomeLayout.Climate c = layout.climate(x, z);
            return caveBiome(new Climate(c.temperature(), c.humidity(), c.mountains(), c.warpX(), c.warpZ()), x, y, z);
        }
        if (y < 0) return layoutLand(x, z);
        // Coast and peaks are decided once per column from the terrain's base height (depth is zero
        // there), never from this sample's own Y: a column that turned from beach into forest halfway
        // up grew trees on sand, and the shelf under the sea would otherwise be a beach too.
        double surfaceY = y + MultiNoiseUtil.toFloat(point.depth()) * DEPTH_BLOCKS_PER_UNIT;
        double erosion = MultiNoiseUtil.toFloat(point.erosionNoise());
        if (continentalness < INLAND_START) {
            if (surfaceY < SHORE_MIN_Y) return layoutOcean(continentalness, x, z);
            if (surfaceY > SANDY_BEACH_MAX_Y) return layoutSurface(x, z, surfaceY);
            // As in vanilla, stone only where low erosion makes the coast climb into hills.
            if (erosion < STONY_SHORE_EROSION && surfaceY > STONY_SHORE_MIN_Y) {
                RegistryEntry<Biome> stony = enabledByPath(enabledShoreBiomes, "stony_shore");
                if (stony != null) return stony;
            }
            return selectEnabled(enabledShoreBiomes, shoreBiomes, layout.shorePath(x, z));
        }
        double weirdness = MultiNoiseUtil.toFloat(point.weirdnessNoise());
        if (!riverBiomes.isEmpty() && BiomeLayout.riverChannel(surfaceY, erosion, weirdness)) {
            return selectEnabled(enabledRiverBiomes, riverBiomes, layout.frozenAt(x, z) ? "frozen_river" : "river");
        }
        return layoutSurface(x, z, surfaceY);
    }

    /** Land biome of the column, or a peak or cherry grove where the terrain itself is high. */
    private RegistryEntry<Biome> layoutSurface(int x, int z, double surfaceY) {
        if (surfaceY >= PEAK_MIN_Y) {
            String land = layout.landPath(x, z);
            boolean cold = BiomeLayout.isSnowy(land) || BiomeLayout.idealTemperature(land) < 0.35;
            String[] order = cold ? new String[] {"jagged_peaks", "frozen_peaks", "stony_peaks"}
                : new String[] {"stony_peaks", "jagged_peaks", "frozen_peaks"};
            for (String path : order) {
                RegistryEntry<Biome> peak = enabledLandByPath.get(path);
                if (peak != null) return peak;
            }
        }
        RegistryEntry<Biome> cherry = enabledLandByPath.get("cherry_grove");
        if (cherry != null && layout.cherryHill(x, z, surfaceY)) {
            String land = layout.landPath(x, z);
            double temperature = BiomeLayout.idealTemperature(land);
            // Temperate hills only, never on snow, in deserts, jungles or swamps.
            if (temperature >= 0.40 && temperature <= 0.60 && !BiomeLayout.isSnowy(land)
                && !land.equals("mushroom_fields") && !land.equals("swamp")) return cherry;
        }
        return layoutLand(x, z);
    }

    private static RegistryEntry<Biome> enabledByPath(List<RegistryEntry<Biome>> enabled, String path) {
        for (RegistryEntry<Biome> entry : enabled) if (path(entry).equals(path)) return entry;
        return null;
    }

    private RegistryEntry<Biome> layoutOcean(double continentalness, int x, int z) {
        return oceanBiome(new Climate(layout.oceanTemperature(x, z, continentalness), 0.5, 0.5, 0.0, 0.0), continentalness);
    }

    private RegistryEntry<Biome> layoutLand(int x, int z) {
        RegistryEntry<Biome> entry = enabledLandByPath.get(layout.landPath(x, z));
        return entry != null ? entry : enabledLandBiomes.get(0);
    }

    private static boolean isRiverValley(double continentalness, double erosion, double weirdness) {
        // Vanilla rivers occupy the narrow valley band around zero weirdness.
        // Low-erosion inland valleys are mountain gullies, not rivers.
        return Math.abs(weirdness) <= 0.05 && (erosion >= -0.375 || continentalness < 0.05);
    }

    private RegistryEntry<Biome> oceanBiome(Climate climate, double continentalness) {
        boolean deep = continentalness < -0.58;
        String preferred;
        if (climate.temperature < 0.16) preferred = deep ? "deep_frozen_ocean" : "frozen_ocean";
        else if (climate.temperature < 0.32) preferred = deep ? "deep_cold_ocean" : "cold_ocean";
        else if (climate.temperature > 0.82) preferred = "warm_ocean";
        else if (climate.temperature > 0.66) preferred = deep ? "deep_lukewarm_ocean" : "lukewarm_ocean";
        else preferred = deep ? "deep_ocean" : "ocean";
        return selectEnabled(enabledOceanBiomes, oceanBiomes, preferred);
    }

    private RegistryEntry<Biome> shoreBiome(Climate climate) {
        if (climate.temperature < 0.24) return selectEnabled(enabledShoreBiomes, shoreBiomes, "snowy_beach");
        if (climate.mountains > 0.67) return selectEnabled(enabledShoreBiomes, shoreBiomes, "stony_shore");
        return selectEnabled(enabledShoreBiomes, shoreBiomes, "beach");
    }

    private RegistryEntry<Biome> elevatedCoast(Climate climate, double continentalness, int x, int z) {
        for (RegistryEntry<Biome> entry : enabledShoreBiomes) {
            if (path(entry).equals("stony_shore")) return entry;
        }
        return landBiome(climate, continentalness, x, z);
    }

    private RegistryEntry<Biome> landBiome(Climate c, double continentalness, int x, int z) {
        // One small special district instead of repeating bright mushroom polygons everywhere.
        double mushroomX = x + 560.0 + c.warpX * 0.35;
        double mushroomZ = z - 320.0 + c.warpZ * 0.35;
        if (mushroomX * mushroomX + mushroomZ * mushroomZ < 190.0 * 190.0) return enabledLand(16, x, z);

        if (continentalness > 0.18 && c.mountains > 0.68) {
            if (c.temperature < 0.30) return enabledLand(15, x, z); // jagged peaks
            if (c.temperature > 0.68) return enabledLand(14, x, z); // stony peaks
            if (c.humidity > 0.45) return enabledLand(6, x, z);     // cherry grove
            return enabledLand(5, x, z);                            // meadow
        }

        if (c.temperature < 0.26) return c.humidity < 0.58 ? enabledLand(0, x, z) : enabledLand(1, x, z);
        if (c.temperature < 0.43) {
            if (c.humidity < 0.48) return enabledLand(5, x, z);
            if (c.humidity < 0.72) return enabledLand(2, x, z);
            return enabledLand(1, x, z);
        }
        if (c.temperature < 0.68) {
            if (c.humidity < 0.46) return enabledLand(4, x, z);
            if (c.humidity < 0.53) return enabledLand(3, x, z);
            if (c.humidity < 0.58) return enabledLand(17, x, z); // pale garden
            if (c.humidity < 0.62) return enabledLand(7, x, z);
            return enabledLand(8, x, z);
        }
        if (c.temperature < 0.80) {
            if (c.humidity < 0.25) return enabledLand(13, x, z);
            if (c.humidity < 0.48) return enabledLand(11, x, z);
            if (c.humidity < 0.58 || continentalness >= 0.32) return enabledLand(10, x, z);
            return enabledLand(9, x, z);
        }
        if (c.humidity < 0.40) return enabledLand(12, x, z);
        if (c.humidity < 0.58) return enabledLand(13, x, z);
        if (c.humidity < 0.72) return enabledLand(11, x, z);
        return continentalness < 0.32 ? enabledLand(9, x, z) : enabledLand(10, x, z);
    }

    private RegistryEntry<Biome> enabledLand(int preferredIndex, int x, int z) {
        List<RegistryEntry<Biome>> family = enabledLandBiomes.stream()
            .filter(entry -> landFamily(path(entry)) == preferredIndex).toList();
        if (!family.isEmpty()) return choosePatch(family, x, z, preferredIndex);

        int bestDistance = Integer.MAX_VALUE;
        java.util.ArrayList<RegistryEntry<Biome>> nearest = new java.util.ArrayList<>();
        for (RegistryEntry<Biome> entry : enabledLandBiomes) {
            int candidate = landFamily(path(entry));
            if (candidate < 0) continue;
            int distance = Math.min(Math.floorMod(candidate - preferredIndex, 18),
                Math.floorMod(preferredIndex - candidate, 18));
            if (distance < bestDistance) {
                bestDistance = distance;
                nearest.clear();
            }
            if (distance == bestDistance) nearest.add(entry);
        }
        return choosePatch(nearest.isEmpty() ? enabledLandBiomes : nearest, x, z, preferredIndex);
    }

    private boolean shouldUseCaveBiome(int x, int y, int z, MultiNoiseUtil.NoiseValuePoint point) {
        double depth = MultiNoiseUtil.toFloat(point.depth());
        double cavePatch = fbm(x / 360.0, z / 360.0, saltedSeed(biomeSeed, 901));
        return y < 0 ? cavePatch > -0.28 : depth > 0.12 && cavePatch > 0.34;
    }

    private RegistryEntry<Biome> caveBiome(Climate climate, int x, int y, int z) {
        if (y < 0 && fbm(x / 520.0, z / 520.0, saltedSeed(biomeSeed, 977)) > 0.02) {
            return selectEnabled(enabledCaveBiomes, caveBiomes, "deep_dark");
        }
        return selectEnabled(enabledCaveBiomes, caveBiomes,
            climate.humidity > 0.52 ? "lush_caves" : "dripstone_caves");
    }

    private RegistryEntry<Biome> selectEnabled(List<RegistryEntry<Biome>> enabled,
                                                List<RegistryEntry<Biome>> fallback,
                                                String preferredPath) {
        for (String candidate : BiomeLayout.fallbacks(preferredPath)) {
            for (RegistryEntry<Biome> entry : enabled) {
                if (path(entry).equals(candidate)) return entry;
            }
        }
        return enabled.isEmpty() ? fallback.get(0) : enabled.get(0);
    }

    private RegistryEntry<Biome> choosePatch(List<RegistryEntry<Biome>> choices, int x, int z, int salt) {
        if (choices.size() == 1) return choices.get(0);
        double patch = fbm(x / 420.0, z / 420.0, saltedSeed(biomeSeed, 1201 + salt * 37));
        int index = Math.min(choices.size() - 1,
            Math.max(0, (int)Math.floor((patch * 0.5 + 0.5) * choices.size())));
        return choices.get(index);
    }

    private static String path(RegistryEntry<Biome> entry) {
        return entry.getKey().map(key -> key.getValue().getPath()).orElse("");
    }

    private static int landFamily(String path) {
        return switch (path) {
            case "snowy_plains", "ice_spikes" -> 0;
            case "taiga", "snowy_taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga" -> 1;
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

    private static Climate climateAt(double x, double z, double scale, long biomeSeed) {
        double warpX = fbm(x / scale, z / scale, saltedSeed(biomeSeed, 101)) * scale * 0.34;
        double warpZ = fbm(x / scale, z / scale, saltedSeed(biomeSeed, 211)) * scale * 0.34;
        double wx = x + warpX;
        double wz = z + warpZ;
        double temperature = clamp01(0.50 + wz / 3200.0 + fbm(wx / (scale * 1.35), wz / (scale * 1.35), saltedSeed(biomeSeed, 307)) * 0.17);
        double humidity = clamp01(0.50 + fbm(wx / scale, wz / scale, saltedSeed(biomeSeed, 401)) * 0.46);
        double ridge = 1.0 - Math.abs(fbm(wx / (scale * 0.82), wz / (scale * 0.82), saltedSeed(biomeSeed, 503)));
        double mountainBands = 0.60 * ridge + 0.40 * clamp01(fbm(wx / (scale * 1.7), wz / (scale * 1.7), saltedSeed(biomeSeed, 601)) * 0.5 + 0.5);
        return new Climate(temperature, humidity, mountainBands, warpX, warpZ);
    }

    private static int saltedSeed(long biomeSeed, int salt) {
        if (biomeSeed == 0L) return salt;
        long mixed = biomeSeed + 0x9E3779B97F4A7C15L * salt;
        mixed = (mixed ^ (mixed >>> 30)) * 0xBF58476D1CE4E5B9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94D049BB133111EBL;
        return (int)(mixed ^ (mixed >>> 31));
    }

    private static double fbm(double x, double z, int seed) {
        double value = 0.0;
        double amplitude = 0.58;
        double sum = 0.0;
        for (int octave = 0; octave < 4; octave++) {
            value += valueNoise(x, z, seed + octave * 1013) * amplitude;
            sum += amplitude;
            x = x * 2.03 + 17.17;
            z = z * 2.03 - 11.31;
            amplitude *= 0.5;
        }
        return value / sum;
    }

    private static double valueNoise(double x, double z, int seed) {
        int x0 = (int)Math.floor(x);
        int z0 = (int)Math.floor(z);
        double tx = smooth(x - x0);
        double tz = smooth(z - z0);
        double a = lerp(hashUnit(x0, z0, seed), hashUnit(x0 + 1, z0, seed), tx);
        double b = lerp(hashUnit(x0, z0 + 1, seed), hashUnit(x0 + 1, z0 + 1, seed), tx);
        return lerp(a, b, tz);
    }

    private static double hashUnit(int x, int z, int seed) {
        int value = x * 0x1f1f1f1f ^ z * 0x6c8e9cf5 ^ seed * 0x9e3779b9;
        value ^= value >>> 16;
        value *= 0x7feb352d;
        value ^= value >>> 15;
        return (Math.floorMod(value, 65536) / 32767.5) - 1.0;
    }

    private static double smooth(double value) { return value * value * (3.0 - 2.0 * value); }
    private static double lerp(double a, double b, double delta) { return a + (b - a) * delta; }
    private static double clamp01(double value) { return Math.max(0.0, Math.min(1.0, value)); }

    private record Climate(double temperature, double humidity, double mountains, double warpX, double warpZ) {}

    public static void registerCodec() {
        Registry.register(Registries.BIOME_SOURCE, OmniIsleIds.id("island_biomes"), CODEC);
    }
}
