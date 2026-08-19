package com.hack337.omniisle.worldgen;

import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.world.biome.BiomeKeys;

/** Adds visible fish populations to OmniIsle river biomes. */
public final class RiverLife {
    private RiverLife() {}

    public static void installSpawns() {
        BiomeModifications.addSpawn(
            BiomeSelectors.includeByKey(BiomeKeys.RIVER),
            SpawnGroup.WATER_AMBIENT, EntityType.SALMON, 24, 2, 5
        );
        BiomeModifications.addSpawn(
            BiomeSelectors.includeByKey(BiomeKeys.RIVER),
            SpawnGroup.WATER_AMBIENT, EntityType.COD, 10, 2, 4
        );
        BiomeModifications.addSpawn(
            BiomeSelectors.includeByKey(BiomeKeys.FROZEN_RIVER),
            SpawnGroup.WATER_AMBIENT, EntityType.SALMON, 18, 1, 4
        );
    }
}
