package com.hack337.omniisle;

import com.hack337.omniisle.worldgen.IslandDensityFunction;
import com.hack337.omniisle.worldgen.OmniBiomeSource;
import com.hack337.omniisle.worldgen.SingleStructurePlacement;
import com.hack337.omniisle.command.OmniCommands;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod("omniisle")
public final class OmniIsleMod {
    private static final DeferredRegister<MapCodec<? extends DensityFunction>> DENSITY_FUNCTION_TYPES =
        DeferredRegister.create(BuiltInRegistries.DENSITY_FUNCTION_TYPE, "omniisle");
    private static final DeferredRegister<MapCodec<? extends BiomeSource>> BIOME_SOURCES =
        DeferredRegister.create(BuiltInRegistries.BIOME_SOURCE, "omniisle");
    private static final DeferredRegister<MapCodec<? extends StructurePlacement>> STRUCTURE_PLACEMENTS =
        DeferredRegister.create(BuiltInRegistries.STRUCTURE_PLACEMENT, "omniisle");

    static {
        DENSITY_FUNCTION_TYPES.register("island_continents", () -> IslandDensityFunction.CODEC);
        BIOME_SOURCES.register("island_biomes", () -> OmniBiomeSource.CODEC);
        STRUCTURE_PLACEMENTS.register("fixed", () -> SingleStructurePlacement.CODEC);
    }

    public OmniIsleMod(IEventBus modBus) {
        DENSITY_FUNCTION_TYPES.register(modBus);
        BIOME_SOURCES.register(modBus);
        STRUCTURE_PLACEMENTS.register(modBus);
        NeoForge.EVENT_BUS.addListener(OmniCommands::registerCommands);
    }
}
