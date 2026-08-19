package com.hack337.omniisle.command;

import com.mojang.brigadier.Command;
import com.hack337.omniisle.worldgen.OmniBiomeSource;
import java.util.StringJoiner;
import java.util.LinkedHashMap;
import java.util.Map;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.Heightmap;

public final class OmniCommands {
    private OmniCommands() {}

    public static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("omniisle")
                .requires(OmniCommands::hasGameMasterPermission)
                .then(Commands.literal("verify").executes(context -> {
                    ServerLevel world = context.getSource().getLevel();
                    BiomeSource source = world.getChunkSource().getGenerator().getBiomeSource();
                    Climate.Sampler sampler = world.getChunkSource().randomState().sampler();
                    int[][] points = {
                        {0, 0}, {256, 0}, {-256, 0}, {0, 256}, {0, -256},
                        {768, 0}, {-768, 0}, {0, 768}, {0, -768}, {1536, 1536}
                    };
                    StringJoiner samples = new StringJoiner(", ");
                    for (int[] point : points) {
                        Holder<Biome> biome = source.getNoiseBiome(point[0] >> 2, 16, point[1] >> 2, sampler);
                        world.getChunk(point[0] >> 4, point[1] >> 4);
                        int topY = world.getHeight(Heightmap.Types.WORLD_SURFACE, point[0], point[1]);
                        String topBlock = world.getBlockState(new BlockPos(point[0], topY - 1, point[1])).getBlock().getDescriptionId();
                        samples.add(point[0] + "/" + point[1] + "=" + biome.getRegisteredName() + "@" + topY + ":" + topBlock);
                    }
                    Map<String, String> found = new LinkedHashMap<>();
                    for (int z = -2048; z <= 2048; z += 64) {
                        for (int x = -2048; x <= 2048; x += 64) {
                            Holder<Biome> biome = source.getNoiseBiome(x >> 2, 16, z >> 2, sampler);
                            found.putIfAbsent(biome.getRegisteredName(), x + "/" + z);
                        }
                    }
                    context.getSource().sendSuccess(() -> Component.literal(
                        "BiomeSource=" + source.getClass().getName() +
                        ", rework=" + (source instanceof OmniBiomeSource) +
                        "; samples: " + samples +
                        "; surface scan (biome=first x/z): " + found
                    ), false);
                    return Command.SINGLE_SUCCESS;
                }))
            );
    }

    private static boolean hasGameMasterPermission(Object source) {
        try {
            return (boolean) source.getClass().getMethod("hasPermissionLevel", int.class).invoke(source, 2);
        } catch (ReflectiveOperationException ignored) {
            // Minecraft 1.21.11 replaced numeric levels with permission objects.
        }
        try {
            Object permissions = source.getClass().getMethod("getPermissions").invoke(source);
            Class<?> levelType = Class.forName("net.minecraft.command.permission.PermissionLevel");
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object gameMasters = Enum.valueOf((Class<? extends Enum>) levelType, "GAMEMASTERS");
            Class<?> permissionType = Class.forName("net.minecraft.command.permission.Permission");
            Class<?> levelPermissionType = Class.forName("net.minecraft.command.permission.Permission$Level");
            Object permission = levelPermissionType.getConstructor(levelType).newInstance(gameMasters);
            return (boolean) permissions.getClass().getMethod("hasPermission", permissionType)
                .invoke(permissions, permission);
        } catch (ReflectiveOperationException exception) {
            return false;
        }
    }
}
