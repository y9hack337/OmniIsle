package com.hack337.omniisle.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.hack337.omniisle.OmniIsleIds;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;

/** A single exact start chunk for a structure set. */
public final class SingleStructurePlacement extends RandomSpreadStructurePlacement {
    private static final MapCodec<SingleStructurePlacement> FIXED = RecordCodecBuilder.mapCodec(instance -> instance.group(
        Codec.intRange(-1_875_000, 1_875_000).fieldOf("chunk_x").forGetter(p -> p.chunkX),
        Codec.intRange(-1_875_000, 1_875_000).fieldOf("chunk_z").forGetter(p -> p.chunkZ),
        Codec.BOOL.optionalFieldOf("enabled", true).forGetter(p -> p.enabled)
    ).apply(instance, SingleStructurePlacement::new));

    // Vanilla /locate only visits ring and random-spread placements. Keep that
    // superclass and adapt the fixed placement codec to its return type.
    public static final MapCodec<RandomSpreadStructurePlacement> CODEC =
        FIXED.xmap(p -> p, SingleStructurePlacement.class::cast);

    private final int chunkX;
    private final int chunkZ;
    private final boolean enabled;

    public SingleStructurePlacement(int chunkX, int chunkZ, boolean enabled) {
        super(4096, 0, RandomSpreadType.LINEAR, 0);
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.enabled = enabled;
    }

    @Override
    public ChunkPos getPotentialStructureChunk(long seed, int x, int z) {
        return new ChunkPos(chunkX, chunkZ);
    }

    @Override
    protected boolean isPlacementChunk(ChunkGeneratorStructureState state, int x, int z) {
        return enabled && x == chunkX && z == chunkZ;
    }

    @Override
    public MapCodec<RandomSpreadStructurePlacement> codec() { return CODEC; }

    public static void registerType() {
        Registry.register(BuiltInRegistries.STRUCTURE_PLACEMENT, OmniIsleIds.id("fixed"), CODEC);
    }
}
