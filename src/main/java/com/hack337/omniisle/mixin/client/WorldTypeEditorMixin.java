package com.hack337.omniisle.mixin.client;

import com.hack337.omniisle.client.OmniIsleEditorScreen;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.gui.screen.world.CreateWorldScreen$WorldTab")
public abstract class WorldTypeEditorMixin {
    private static final Identifier ISLAND_PRESET = Identifier.of("omniisle", "omniisle");

    @Shadow @Final private ButtonWidget customizeButton;
    @Shadow @Final private CreateWorldScreen field_42182;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void omniisle$initializeButton(CreateWorldScreen screen, CallbackInfo ci) {
        omniisle$updateButton(screen.getWorldCreator());
    }

    @Inject(method = "method_48676", at = @At("TAIL"))
    private void omniisle$enableEditor(WorldCreator creator, CallbackInfo ci) {
        omniisle$updateButton(creator);
    }

    @Inject(method = "openCustomizeScreen", at = @At("HEAD"), cancellable = true)
    private void omniisle$openEditor(CallbackInfo ci) {
        if (isIsland(field_42182.getWorldCreator())) {
            field_42182.getWorldCreator().update();
            net.minecraft.client.MinecraftClient.getInstance().setScreen(new OmniIsleEditorScreen(field_42182));
            ci.cancel();
        }
    }

    private void omniisle$updateButton(WorldCreator creator) {
        boolean island = isIsland(creator);
        if (island) customizeButton.active = true;
        customizeButton.setMessage(Text.translatable(island ? "omniisle.editor.open" : "selectWorld.customizeType"));
    }

    private static boolean isIsland(WorldCreator creator) {
        return creator.getWorldType().preset().getKey()
            .map(key -> key.getValue().equals(ISLAND_PRESET)).orElse(false);
    }
}
