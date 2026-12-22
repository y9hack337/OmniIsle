package com.hack337.omniisle.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hack337.omniisle.continent.IslandMask;
import com.hack337.omniisle.platform.TargetPlatform;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds the temporary datapack that CreateWorldScreen later copies into the new world. */
public final class WorldPackBuilder {
    public static final String FILE_NAME = "omniisle-generated.zip";
    private static final double COAST_TRANSITION_WIDTH = 192.0;
    private static final double OCEAN_TRANSITION_WIDTH = 400.0;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private record StructureDefinition(String setName, String structure, String biomeTag,
                                       Set<BiomePreview.Type> biomes, boolean deepDark) {}
    private record Point(int chunkX, int chunkZ) {}
    private record Sample(double continentalness, BiomePreview.Type biome, boolean deepDark) {}

    private static final List<StructureDefinition> STRUCTURES = List.of(
        structure("villages", "minecraft:village_plains", "village_plains", BiomePreview.Type.PLAINS),
        structure("pillager_outposts", "minecraft:pillager_outpost", "pillager_outpost", BiomePreview.Type.PLAINS),
        structure("woodland_mansions", "minecraft:mansion", "woodland_mansion", BiomePreview.Type.DARK_FOREST),
        structure("desert_pyramids", "minecraft:desert_pyramid", "desert_pyramid", BiomePreview.Type.DESERT),
        structure("igloos", "minecraft:igloo", "igloo", BiomePreview.Type.SNOWY_PLAINS),
        structure("jungle_temples", "minecraft:jungle_pyramid", "jungle_temple", BiomePreview.Type.JUNGLE),
        structure("swamp_huts", "minecraft:swamp_hut", "swamp_hut", BiomePreview.Type.SWAMP),
        structure("trail_ruins", "minecraft:trail_ruins", "trail_ruins", BiomePreview.Type.TAIGA),
        structure("trial_chambers", "minecraft:trial_chambers", "trial_chambers", BiomePreview.Type.PLAINS),
        new StructureDefinition("ancient_cities", "minecraft:ancient_city", "ancient_city",
            EnumSet.of(BiomePreview.Type.STONY_PEAKS, BiomePreview.Type.JAGGED_PEAKS), true),
        structure("strongholds", "minecraft:stronghold", "stronghold", BiomePreview.Type.PLAINS),
        structure("ruined_portals", "minecraft:ruined_portal", "ruined_portal_standard", BiomePreview.Type.PLAINS),
        structure("mineshafts", "minecraft:mineshaft", "mineshaft", BiomePreview.Type.PLAINS),
        structure("ocean_monuments", "minecraft:monument", "ocean_monument", BiomePreview.Type.DEEP_OCEAN),
        structure("ocean_ruins", "minecraft:ocean_ruin_cold", "ocean_ruin_cold", BiomePreview.Type.COLD_OCEAN),
        structure("shipwrecks", "minecraft:shipwreck", "shipwreck", BiomePreview.Type.OCEAN),
        structure("buried_treasures", "minecraft:buried_treasure", "buried_treasure", BiomePreview.Type.BEACH)
    );

    private WorldPackBuilder() {}

    static IslandMask terrainMask(IslandDraft state) {
        double halfSpan = state.worldSpan() * 0.5;
        return new IslandMask(IslandDraft.RESOLUTION, IslandDraft.RESOLUTION,
            -halfSpan, halfSpan, -halfSpan, halfSpan,
            COAST_TRANSITION_WIDTH, OCEAN_TRANSITION_WIDTH, state.packedMask());
    }

    public static void export(Path dataPackDirectory, IslandDraft source) throws IOException {
        IslandDraft state = source.copy();
        if (!state.hasLand()) throw new IOException("The island contains no land");
        Files.createDirectories(dataPackDirectory);
        Path target = dataPackDirectory.resolve(FILE_NAME);
        Path temporary = dataPackDirectory.resolve(FILE_NAME + ".tmp");
        double halfSpan = state.worldSpan() * 0.5;
        IslandMask mask = terrainMask(state);

        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary), StandardCharsets.UTF_8)) {
            putEntry(zip, "pack.mcmeta", packMetadata());
            putEntry(zip, "data/omniisle/worldgen/density_function/overworld/continents.json",
                createDensityJson(state, halfSpan));
            putEntry(zip, "data/omniisle/worldgen/world_preset/omniisle.json", createPresetJson(state));
            exportStructureSets(zip, state, mask, halfSpan);
        } catch (Throwable throwable) {
            Files.deleteIfExists(temporary);
            if (throwable instanceof IOException io) throw io;
            throw new IOException("Could not build OmniIsle datapack", throwable);
        }
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String packMetadata() {
        if (TargetPlatform.PACK_FORMAT_MINOR >= 0) {
            return "{\n  \"pack\": {\n    \"min_format\": [" + TargetPlatform.PACK_FORMAT + ", "
                + TargetPlatform.PACK_FORMAT_MINOR + "],\n    \"max_format\": " + TargetPlatform.PACK_FORMAT
                + ",\n    \"description\": \"OmniIsle generated island\"\n  }\n}\n";
        }
        return "{\n  \"pack\": {\n    \"pack_format\": " + TargetPlatform.PACK_FORMAT
            + ",\n    \"description\": \"OmniIsle generated island\"\n  }\n}\n";
    }

    private static String createDensityJson(IslandDraft state, double halfSpan) {
        JsonObject mask = new JsonObject();
        mask.addProperty("width", IslandDraft.RESOLUTION);
        mask.addProperty("height", IslandDraft.RESOLUTION);
        mask.addProperty("min_x", -halfSpan);
        mask.addProperty("max_x", halfSpan);
        mask.addProperty("min_z", -halfSpan);
        mask.addProperty("max_z", halfSpan);
        mask.addProperty("coast_width", COAST_TRANSITION_WIDTH);
        mask.addProperty("ocean_transition_width", OCEAN_TRANSITION_WIDTH);
        mask.addProperty("data", state.packedMask());
        JsonObject config = new JsonObject();
        config.add("entries", new JsonArray());
        config.add("mask", mask);
        config.addProperty("biome_seed", state.biomeSeed());
        JsonObject argument = new JsonObject();
        argument.addProperty("type", "omniisle:island_continents");
        argument.add("config", config);
        JsonObject root = new JsonObject();
        root.addProperty("type", "minecraft:flat_cache");
        root.add("argument", argument);
        return GSON.toJson(root) + "\n";
    }

    private static String createPresetJson(IslandDraft state) throws IOException {
        try (var input = WorldPackBuilder.class.getResourceAsStream(
            "/data/omniisle/worldgen/world_preset/omniisle.json")) {
            if (input == null) throw new IOException("Missing OmniIsle world preset template");
            try (InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                JsonObject biomeSource = root.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
                    .getAsJsonObject("generator").getAsJsonObject("biome_source");
                biomeSource.addProperty("biome_seed", state.biomeSeed());
                biomeSource.addProperty("distribution", state.distribution().id);
                biomeSource.addProperty("island_half_span", state.worldSpan() * 0.5);
                JsonObject weights = new JsonObject();
                state.landWeightsById().forEach(weights::addProperty);
                biomeSource.add("land_weights", weights);
                JsonArray cells = new JsonArray();
                state.layout().cells().forEach(cells::add);
                biomeSource.add("biome_cells", cells);
                List<BiomePreview.Type> palette = new ArrayList<>();
                String paint = state.packedBiomes(palette);
                if (!paint.isEmpty()) {
                    JsonArray paths = new JsonArray();
                    palette.forEach(type -> paths.add(type.id));
                    biomeSource.add("paint_palette", paths);
                    biomeSource.addProperty("biome_paint", paint);
                }
                // An absent enabled list means "use the whole palette" in older presets.
                if (state.enabledBiomes(BiomePreview.Category.RIVER).isEmpty()) {
                    biomeSource.add("river_biomes", new JsonArray());
                }
                addEnabledBiomes(biomeSource, "enabled_land_biomes", state, BiomePreview.Category.LAND);
                addEnabledBiomes(biomeSource, "enabled_shore_biomes", state, BiomePreview.Category.SHORE);
                addEnabledBiomes(biomeSource, "enabled_ocean_biomes", state, BiomePreview.Category.OCEAN);
                addEnabledBiomes(biomeSource, "enabled_river_biomes", state, BiomePreview.Category.RIVER);
                addEnabledBiomes(biomeSource, "enabled_cave_biomes", state, BiomePreview.Category.CAVE);
                return GSON.toJson(root) + "\n";
            }
        }
    }

    private static void addEnabledBiomes(JsonObject biomeSource, String key, IslandDraft state,
                                         BiomePreview.Category category) {
        JsonArray enabled = new JsonArray();
        state.enabledBiomes(category).forEach(type -> enabled.add(type.biomeId()));
        biomeSource.add(key, enabled);
    }

    private static void exportStructureSets(ZipOutputStream zip, IslandDraft state,
                                           IslandMask mask, double halfSpan) throws IOException {
        int minChunk = (int)Math.floor(-halfSpan / 16.0);
        int maxChunk = (int)Math.ceil(halfSpan / 16.0);
        int width = maxChunk - minChunk + 1;
        Sample[] samples = new Sample[width * width];
        for (int cz = minChunk; cz <= maxChunk; cz++) {
            for (int cx = minChunk; cx <= maxChunk; cx++) {
                int x = cx * 16 + 8;
                int z = cz * 16 + 8;
                double continentalness = mask.sampleTerrainValue(x, z);
                BiomePreview.Type biome = state.surfaceBiome(continentalness, x, z);
                samples[(cz - minChunk) * width + cx - minChunk] =
                    new Sample(continentalness, biome, BiomePreview.isDeepDark(x, z, state.biomeSeed()));
            }
        }

        List<Point> used = new ArrayList<>();
        for (int structureIndex = 0; structureIndex < STRUCTURES.size(); structureIndex++) {
            StructureDefinition definition = STRUCTURES.get(structureIndex);
            if (!TargetPlatform.HAS_TRIAL_CHAMBERS && definition.setName.equals("trial_chambers")) continue;
            boolean enabled = state.isStructureEnabled(IslandDraft.StructureOption.values()[structureIndex]);
            Point point = enabled ? locateStructure(definition, state, samples, minChunk, maxChunk, width, used, 64, true)
                : new Point(0, 0);
            // Paint can replace an entire category. Skip just the impossible placement,
            // keeping the remaining structure sets and the island export usable.
            if (point == null) {
                enabled = false;
                point = new Point(0, 0);
            }
            if (enabled) used.add(point);
            String json = "{\n  \"structures\": [{\n    \"structure\": \"" + definition.structure +
                "\",\n    \"weight\": 1\n  }],\n  \"placement\": {\n    \"type\": \"omniisle:fixed\",\n" +
                "    \"chunk_x\": " + point.chunkX + ",\n    \"chunk_z\": " + point.chunkZ +
                ",\n    \"enabled\": " + enabled + "\n  }\n}\n";
            putEntry(zip, "data/minecraft/worldgen/structure_set/" + definition.setName + ".json", json);
            if (enabled) {
                Sample pointSample = samples[(point.chunkZ - minChunk) * width + point.chunkX - minChunk];
                putEntry(zip, "data/minecraft/tags/worldgen/biome/has_structure/" + definition.biomeTag + ".json",
                    "{\n  \"replace\": false,\n  \"values\": [\n    \"" + pointSample.biome.biomeId() + "\"\n  ]\n}\n");
            }
        }
    }

    /**
     * Best chunk for a structure. When none fits, the rules relax step by step: any enabled biome of
     * the category, then closer neighbours, then deep dark for mineshafts and trial chambers. A small
     * island would otherwise run out of room.
     */
    private static Point locateStructure(StructureDefinition definition, IslandDraft state, Sample[] samples,
                                     int minChunk, int maxChunk, int width, List<Point> used,
                                     int spacing, boolean avoidDeepDark) {
        Set<BiomePreview.Type> accepted = EnumSet.noneOf(BiomePreview.Type.class);
        definition.biomes.forEach(type -> accepted.addAll(state.compatibleChoices(type)));
        Point best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int cz = minChunk; cz <= maxChunk; cz++) {
            for (int cx = minChunk; cx <= maxChunk; cx++) {
                Sample sample = samples[(cz - minChunk) * width + cx - minChunk];
                if (!accepted.contains(sample.biome)) continue;
                if (definition.deepDark && !sample.deepDark) continue;
                if (avoidDeepDark && sample.deepDark
                    && (definition.setName.equals("trial_chambers") || definition.setName.equals("mineshafts"))) continue;
                boolean tooClose = false;
                for (Point other : used) {
                    int dx = cx - other.chunkX;
                    int dz = cz - other.chunkZ;
                    if (dx * dx + dz * dz < spacing) { tooClose = true; break; }
                }
                if (tooClose) continue;
                boolean oceanOrShore = sample.biome.name().contains("OCEAN") || sample.biome == BiomePreview.Type.BEACH;
                double score = oceanOrShore ? -Math.abs(sample.continentalness + 0.40) : sample.continentalness;
                score -= (Math.abs(cx) + Math.abs(cz)) * 0.00001;
                if (score > bestScore) { bestScore = score; best = new Point(cx, cz); }
            }
        }
        if (best == null) {
            Set<BiomePreview.Type> fallback = fallbackBiomes(definition.biomes, state);
            if (!fallback.equals(accepted) || definition.deepDark) {
                return locateStructure(new StructureDefinition(definition.setName, definition.structure,
                    definition.biomeTag, fallback, false), state, samples, minChunk, maxChunk, width, used,
                    spacing, avoidDeepDark);
            }
            if (spacing > 0) {
                return locateStructure(definition, state, samples, minChunk, maxChunk, width, used, spacing / 4, avoidDeepDark);
            }
            if (avoidDeepDark) {
                return locateStructure(definition, state, samples, minChunk, maxChunk, width, used, 0, false);
            }
            return null;
        }
        return best;
    }

    private static Set<BiomePreview.Type> fallbackBiomes(Set<BiomePreview.Type> requested,
                                                                IslandDraft state) {
        EnumSet<BiomePreview.Type> result = EnumSet.noneOf(BiomePreview.Type.class);
        BiomePreview.Category category = requested.iterator().next().category;
        result.addAll(state.enabledBiomes(category));
        return result;
    }

    private static StructureDefinition structure(String name, String structure, String tag, BiomePreview.Type biome) {
        return new StructureDefinition(name, structure, tag, EnumSet.of(biome), false);
    }

    private static void putEntry(ZipOutputStream zip, String name, String contents) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(contents.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
