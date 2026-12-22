package com.hack337.omniisle.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.*;
import com.hack337.omniisle.continent.LandmassSampler;
import com.hack337.omniisle.continent.IslandShapeConfig;
import com.hack337.omniisle.OmniIsleIds;

public class IslandDensityFunction implements DensityFunction, DensitySampler {
    public static final MapCodec<IslandDensityFunction> CODEC = RecordCodecBuilder.mapCodec(
        instance -> instance.group(
            IslandShapeConfig.CODEC.fieldOf("config").forGetter(c -> c.config)
        ).apply(instance, IslandDensityFunction::new)
    );
    private final IslandShapeConfig config;
    private final LandmassSampler landmass;

    private IslandDensityFunction(IslandShapeConfig config) {
        this.config = config;
        this.landmass = new LandmassSampler(config);
    }

    public IslandShapeConfig shapeConfig() {
        return this.config;
    }

    @Override
    public DensitySampler compileSampler(CompileContext context) { return this; }

    @Override
    public DensityFunction rewriteChildren(DfRewriteRule rule) { return this; }

    @Override
    public Interval range() { return config.mask != null ? Interval.ofSymmetric(1) : Interval.INFINITE; }

    @Override
    public int domainAxes() { return AXIS_X | AXIS_Z; }

    @Override
    public float sampleValue(SamplerContext context, int x, int y, int z) {
        return (float) landmass.sample(x, z);
    }

    @Override
    public void sampleVolume(SamplerContext context, DensityBuffer buffer, DensityVolume volume) {
        // The entire column shares the same coast distance.
        for (int z = 0; z < volume.sizeZ(); z++) {
            for (int x = 0; x < volume.sizeX(); x++) {
                float value = sampleValue(context, volume.blockX(x), 0, volume.blockZ(z));
                for (int y = 0; y < volume.sizeY(); y++) {
                    buffer.set(volume.indexUnchecked(x, y, z), value);
                }
            }
        }
    }

    @Override
    public MapCodec<IslandDensityFunction> codec() { return CODEC; }

    public static void registerCodec() {
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, OmniIsleIds.id("island_continents"), CODEC);
    }
}
