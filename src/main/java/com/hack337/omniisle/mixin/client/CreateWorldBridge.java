package com.hack337.omniisle.mixin.client;

import com.mojang.datafixers.util.Pair;
import java.nio.file.Path;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.resource.DataConfiguration;
import net.minecraft.resource.ResourcePackManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(CreateWorldScreen.class)
public interface CreateWorldBridge {
    @Invoker("getScannedPack")
    Pair<Path, ResourcePackManager> omniisle$getScannedPack(DataConfiguration configuration);

    @Invoker("method_49011")
    void omniisle$applyPack(ResourcePackManager manager);
}
