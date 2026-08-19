package com.hack337.omniisle.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.hack337.omniisle.continent.LandmassSampler;
import com.hack337.omniisle.continent.IslandShapeConfig;
import com.hack337.omniisle.OmniIsleIds;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.dynamic.CodecHolder;
import net.minecraft.world.gen.densityfunction.DensityFunction;

public class IslandDensityFunction implements DensityFunction.Base {
    public static final MapCodec<IslandDensityFunction> CODEC = RecordCodecBuilder.mapCodec(
        instance -> instance.group(
            IslandShapeConfig.CODEC.fieldOf("config").forGetter(c -> c.config)
        ).apply(instance, IslandDensityFunction::new)
    );
    public static final CodecHolder<IslandDensityFunction> CODEC_HOLDER = CodecHolder.of(CODEC);
    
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
    public double sample(DensityFunction.NoisePos pos) {
        return this.landmass.sample(pos.blockX(), pos.blockZ());
    }

    @Override
    public double minValue() {
        return -1.0;
    }

    @Override
    public double maxValue() {
        return 1.0;
    }

    @Override
    public CodecHolder<? extends DensityFunction> getCodecHolder() {
        return CODEC_HOLDER;
    }

    public static void registerCodec() {
        Registry.register(Registries.DENSITY_FUNCTION_TYPE, OmniIsleIds.id("island_continents"), CODEC.codec());
    }
}
