package com.hack337.omniisle.client;

import com.hack337.omniisle.worldgen.BiomeLayout;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

/** Inline share slider drawn at the right edge of an enabled land biome row. */
final class BiomeWeightBar {
    static final int BAR_WIDTH = 36;
    static final int TEXT_WIDTH = 24;
    /** Horizontal space the bar takes from the row label. */
    static final int RESERVED = BAR_WIDTH + TEXT_WIDTH + 6;

    private BiomeWeightBar() {}

    static boolean shown(IslandDraft state, BiomePreview.Type type) {
        return type.isLand() && state.isBiomeEnabled(type);
    }

    static void draw(DrawContext context, TextRenderer textRenderer, IslandDraft state,
                     BiomePreview.Type type, int rowRight, int y) {
        if (BiomeLayout.isAltitudeBiome(type.id)) {
            // Peaks have no share: they cover whatever terrain is high enough.
            String label = Text.translatable("omniisle.editor.by_height").getString();
            context.drawTextWithShadow(textRenderer, label, rowRight - textRenderer.getWidth(label), y + 3, 0xFFA0A8AC);
            return;
        }
        int barX = barX(rowRight);
        int fill = (int)Math.round(BAR_WIDTH * state.landWeight(type) / (double)BiomeLayout.MAX_WEIGHT);
        context.fill(barX, y + 5, barX + BAR_WIDTH, y + 10, 0xFF303840);
        context.fill(barX, y + 5, barX + fill, y + 10, type.color | 0xFF000000);
        context.drawStrokedRectangle(barX - 1, y + 4, BAR_WIDTH + 2, 7, 0xFF8A949A);
        int thumb = Math.max(1, Math.min(BAR_WIDTH - 1, fill));
        context.fill(barX + thumb - 1, y + 3, barX + thumb + 1, y + 12, 0xFFF4E8C1);
        String share = Math.round(state.landShare(type)) + "%";
        context.drawTextWithShadow(textRenderer, share, rowRight - textRenderer.getWidth(share), y + 3, 0xFFE8E0B8);
    }

    static boolean contains(int rowRight, double mouseX) {
        int barX = barX(rowRight);
        return mouseX >= barX - 2 && mouseX <= barX + BAR_WIDTH + 2;
    }

    static void apply(IslandDraft state, BiomePreview.Type type, int rowRight, double mouseX) {
        if (BiomeLayout.isAltitudeBiome(type.id)) return;
        double value = (mouseX - barX(rowRight)) / BAR_WIDTH;
        state.setLandWeight(type, (int)Math.round(Math.max(0.0, Math.min(1.0, value)) * BiomeLayout.MAX_WEIGHT));
    }

    private static int barX(int rowRight) {
        return rowRight - TEXT_WIDTH - BAR_WIDTH - 2;
    }
}
