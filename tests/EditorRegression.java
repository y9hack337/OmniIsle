import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hack337.omniisle.client.*;
import com.hack337.omniisle.worldgen.*;
import com.hack337.omniisle.client.BiomePreview.Type;
import com.hack337.omniisle.platform.TargetPlatform;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

/** Run with the mod's main runtime classpath. Argument is a temporary datapack directory. */
public final class EditorRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static JsonObject export(IslandDraft draft, Path dir) throws Exception {
        WorldPackBuilder.export(dir, draft);
        try (ZipFile zip = new ZipFile(dir.resolve(WorldPackBuilder.FILE_NAME).toFile())) {
            var preset = zip.getEntry("data/omniisle/worldgen/world_preset/omniisle.json");
            var root = JsonParser.parseReader(new InputStreamReader(zip.getInputStream(preset))).getAsJsonObject();
            return root.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator").getAsJsonObject("biome_source");
        }
    }

    private static void history() {
        IslandDraft d = new IslandDraft();
        d.setPreset(IslandDraft.Preset.ROUND);
        d.beginStroke();
        for (int x = 70; x <= 100; x++) d.paintBiome(x, 96, 2, Type.CHERRY_GROVE);
        d.endStroke();
        d.beginStroke();
        d.paint(96, 96, 4, false);
        d.endStroke();
        d.undoStroke();
        check(d.isLand(96, 96) && d.surfaceBiome(.3, 0, 0) == Type.CHERRY_GROVE, "land undo restores paint");
        d.undoStroke();
        check(!d.canUndo() && d.packedBiomes(new ArrayList<>()).isEmpty(), "one drag is one undo");
        d.beginStroke();
        d.paintBiome(96, 96, 1, Type.OCEAN);
        d.endStroke();
        check(d.canRedo(), "invalid brush must keep redo");
        d.redoStroke();
        check(d.surfaceBiome(.3, 0, 0) == Type.CHERRY_GROVE, "redo stroke");
        for (int i = 0; i < 40; i++) {
            d.beginStroke();
            d.paintBiome(96, 96, 1, i % 2 == 0 ? Type.DESERT : Type.FOREST);
            d.endStroke();
        }
        check(!d.canRedo(), "new stroke replaces redo");
        int steps = 0;
        while (d.canUndo()) { d.undoStroke(); steps++; }
        check(steps == 32, "bounded history");
        d.rerollShape();
        check(!d.canRedo() && !d.canUndo(), "new terrain resets history");
    }

    public static void main(String[] args) throws Exception {
        history();
        Path dir = Path.of(args[0]);
        IslandDraft d = new IslandDraft();
        d.setPreset(IslandDraft.Preset.ROUND);
        if ("26.3".equals(TargetPlatform.class.getField("MINECRAFT_VERSION").get(null))) {
            IslandDraft painted = d.copy();
            Type forest = Type.valueOf("DAPPLED_FOREST");
            painted.paintBiome(96, 96, 3, forest);
            check(painted.surfaceBiome(.3, 0, 0) == forest, "dappled forest brush");
            JsonObject source = export(painted, dir);
            check(source.getAsJsonArray("paint_palette").get(0).getAsString().equals("dappled_forest"), "26.3 palette");
            try (ZipFile zip = new ZipFile(dir.resolve(WorldPackBuilder.FILE_NAME).toFile())) {
                var entry = zip.getEntry("data/omniisle/worldgen/density_function/overworld/continents.json");
                var root = JsonParser.parseReader(new InputStreamReader(zip.getInputStream(entry))).getAsJsonObject();
                check(root.get("type").getAsString().equals("minecraft:cache")
                    && root.getAsJsonObject("input").getAsJsonObject("config").has("mask"), "26.3 density format");
                var meta = JsonParser.parseReader(new InputStreamReader(zip.getInputStream(zip.getEntry("pack.mcmeta"))));
                var format = meta.getAsJsonObject().getAsJsonObject("pack").getAsJsonArray("min_format");
                check(format.get(0).getAsInt() == 121 && format.get(1).getAsInt() == 0, "26.3 pack version");
            }
        }
        String mask = d.packedMask();
        check(!export(d, dir).has("biome_paint"), "empty layer");
        Type base = d.surfaceBiome(.3, 0, 0);
        d.paintBiome(96, 96, 4, Type.CHERRY_GROVE);
        d.paintBiome(96, 96, 1, Type.LUSH_CAVES);
        d.paintBiome(96, 96, 1, Type.OCEAN);
        d.paintBiome(0, 0, 2, Type.WARM_OCEAN);
        d.paintBiome(0, 0, 1, Type.DESERT);
        check(d.packedMask().equals(mask), "paint must leave terrain intact");
        check(d.surfaceBiome(.3, 0, 0) == Type.CHERRY_GROVE, "land brush");
        IslandDraft copy = d.copy();
        d.paintBiome(96, 96, 4, null);
        check(d.surfaceBiome(.3, 0, 0) == base, "erase restores original");
        check(copy.surfaceBiome(.3, 0, 0) == Type.CHERRY_GROVE, "independent snapshot");
        copy.toggleBiome(Type.CHERRY_GROVE);
        check(copy.surfaceBiome(.3, 0, 0) != Type.CHERRY_GROVE, "disabled paint");
        copy.toggleBiome(Type.CHERRY_GROVE);
        copy.rerollBiomes();
        for (int size : new int[]{1000, 8000, 4000}) {
            copy.setIslandSize(size);
            double span = copy.worldSpan();
            check(BiomePaint.index(span * .5, 0, span) == -1, "outside");
            for (int z = 0; z < 192; z++) for (int x = 0; x < 192; x++) {
                check(BiomePaint.index(copy.worldX(x), copy.worldZ(z), span) == z * 192 + x, "coordinates");
            }
        }
        d.toggleBiome(Type.RIVER);
        check(d.toggleBiome(Type.FROZEN_RIVER), "rivers optional");
        check(export(d, dir).getAsJsonArray("river_biomes").size() == 0, "no automatic rivers");
        IslandDraft allBeach = d.copy();
        allBeach.paintBiome(96, 96, 150, Type.BEACH);
        check(export(allBeach, dir).has("biome_paint"), "export without land placement candidates");
        copy.paintBiome(105, 96, 3, Type.DESERT);
        copy.paintBiome(86, 96, 3, Type.JUNGLE);
        JsonObject source = export(copy, dir);
        List<String> palette = new ArrayList<>();
        source.getAsJsonArray("paint_palette").forEach(v -> palette.add(v.getAsString()));
        String[] pixels = BiomePaint.decode(source.get("biome_paint").getAsString(), palette);
        check(pixels[0].equals("warm_ocean") && pixels[3] == null, "ocean and bounds");
        check(pixels[96 * 192 + 96].equals("cherry_grove"), "saved center");
        check(pixels[96 * 192 + 100].equals("cherry_grove") && pixels[97 * 192 + 100] == null, "circle");
        check(BiomeLayout.riverChannel(52, 0, .01), "wet channel");
        check(!BiomeLayout.riverChannel(65, 0, 0) && !BiomeLayout.riverChannel(52, 0, .04), "dry banks");
        BiomeLayout layout = new BiomeLayout(BiomeLayout.Mode.CLIMATE, 12345, 720, 2720,
            List.of("plains", "cherry_grove"), Map.of(), List.of());
        int count = 0;
        for (int z = -2000; z < 2000; z += 16) for (int x = -2000; x < 2000; x += 16) {
            check(!layout.cherryHill(x, z, 119) && !layout.cherryHill(x, z, 145), "low hills or peaks");
            if (layout.cherryHill(x, z, 130)) count++;
        }
        check(count > 0 && count < 12500, "cherry patch frequency");
        System.out.println("OK. Eligible patches at Y=130: " + count + "/62500. Palette " + palette);
    }
}
