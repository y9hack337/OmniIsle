package com.hack337.omniisle.client;

import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_MIDDLE;
import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.datafixers.util.Pair;
import com.hack337.omniisle.mixin.client.CreateWorldBridge;
import com.hack337.omniisle.worldgen.BiomeLayout;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.repository.PackRepository;

public final class OmniIsleEditorScreen extends Screen {
    private enum Tool { LAND, ERASER, BIOME, PICKER, CLEAR_BIOME }

    private final CreateWorldScreen parent;
    private final IslandDraft state;
    private final Identifier previewId;
    private DynamicTexture previewTexture;
    private boolean previewDirty = true;
    private int dirtyLeft, dirtyTop, dirtyRight = IslandDraft.RESOLUTION, dirtyBottom = IslandDraft.RESOLUTION;
    private com.hack337.omniisle.continent.IslandMask previewMask;
    private BrushSizeSlider brushSlider;
    private Button undoButton;
    private Button redoButton;
    private long lastPreviewUpload;
    private Tool tool = Tool.LAND;
    private Tool stroke;
    private int strokeButton = -1;
    private BiomePreview.Type brushBiome = BiomePreview.Type.PLAINS;
    private int brushRadius = 7;
    private int previewX;
    private int previewY;
    private int previewSize;
    private int controlsX;
    private int controlsY;
    private int controlsWidth = 230;
    private int controlsHeight;
    private int rowStep;
    private int biomeListX;
    private int biomeListY;
    private int biomeListWidth = 204;
    private int biomeListHeight;
    private boolean compactLayout;
    private int biomeScroll;
    private boolean showStructures;
    private int lastPaintX = -1;
    private int lastPaintZ = -1;
    private BiomePreview.Type draggedWeight;
    private boolean saving;
    private Component status = Component.empty();
    private Button landButton;
    private Button eraserButton;
    private Button biomeButton;
    private Button pickerButton;
    private Button newShapeButton;
    private Button newBiomesButton;
    private Button doneButton;

    public OmniIsleEditorScreen(CreateWorldScreen parent) {
        super(Component.translatable("omniisle.editor.title"));
        this.parent = parent;
        this.state = EditorDraftStore.openDraft(parent);
        this.previewId = Identifier.fromNamespaceAndPath("omniisle", "editor/preview_" + Integer.toHexString(System.identityHashCode(this)));
    }

    @Override
    protected void init() {
        // At GUI scale 5 the logical window is often only about 512 pixels wide.
        // Keep the editor usable there by moving the long checklist to its own page.
        compactLayout = width < 620 || height < 310;
        // The distribution switch lives on the biome page in the compact layout.
        controlsWidth = Math.max(184, Math.min(230, width - 136));
        int half = (controlsWidth - 4) / 2;
        rowStep = height < 256 ? 22 : 24;
        controlsHeight = (compactLayout ? 6 : 7) * rowStep + 20;
        biomeListWidth = Math.max(204, Math.min(290, 204 + (width - 750) / 4));
        state.endStroke();
        stroke = null;
        draggedWeight = null;
        previewSize = compactLayout
            ? Math.max(100, Math.min(274, Math.min(height - 96, width - controlsWidth - 36)))
            : Math.max(124, Math.min(468, Math.min(height - 110, width - 290 - biomeListWidth)));
        int totalWidth = compactLayout
            ? previewSize + 14 + controlsWidth
            : previewSize + 18 + controlsWidth + 18 + biomeListWidth;
        previewX = Math.max(10, (width - totalWidth) / 2);
        previewY = Math.max(38, (height - Math.max(previewSize, controlsHeight) - 20) / 2);
        controlsX = previewX + previewSize + (compactLayout ? 14 : 18);
        controlsY = previewY;
        biomeListX = controlsX + controlsWidth + 18;
        biomeListY = previewY;
        biomeListHeight = previewSize;
        int y = previewY;

        CycleButton<IslandDraft.Preset> preset = CycleButton
            .<IslandDraft.Preset>builder(value -> Component.translatable(value.translationKey), state.preset())
            .withValues(java.util.List.of(IslandDraft.Preset.values()))
            .create(controlsX, y, controlsWidth, 20, Component.translatable("omniisle.editor.preset"), (button, value) -> {
                state.setPreset(value);
                updateHistory();
                invalidatePreview();
            });
        addRenderableWidget(preset);
        y += rowStep;

        addRenderableWidget(new IslandSizeSlider(controlsX, y, controlsWidth, 20));
        y += rowStep;

        landButton = addRenderableWidget(Button.builder(Component.translatable("omniisle.editor.land.short"), button -> selectTool(Tool.LAND))
            .bounds(controlsX, y, half, 20).tooltip(Tooltip.create(Component.translatable("omniisle.editor.land.tooltip"))).build());
        eraserButton = addRenderableWidget(Button.builder(Component.translatable("omniisle.editor.eraser.short"), button -> selectTool(Tool.ERASER))
            .bounds(controlsX + half + 4, y, half, 20).tooltip(Tooltip.create(Component.translatable("omniisle.editor.eraser.tooltip"))).build());
        y += rowStep;

        biomeButton = addRenderableWidget(Button.builder(Component.empty(), button -> ClientScreenNavigator.open(minecraft, new BiomeSelectionScreen(this, state, true)))
            .bounds(controlsX, y, controlsWidth - 74, 20).tooltip(Tooltip.create(Component.translatable("omniisle.editor.paint.tooltip"))).build());
        pickerButton = addRenderableWidget(Button.builder(Component.translatable("omniisle.editor.picker.short"), button -> selectTool(Tool.PICKER))
            .bounds(controlsX + controlsWidth - 70, y, 70, 20).tooltip(Tooltip.create(Component.translatable("omniisle.editor.picker.tooltip"))).build());
        updateToolButtons();
        y += rowStep;

        brushSlider = addRenderableWidget(new BrushSizeSlider(controlsX, y, controlsWidth, 20));
        brushSlider.setTooltip(Tooltip.create(Component.translatable("omniisle.editor.brush_size.tooltip")));
        y += rowStep;

        newShapeButton = addRenderableWidget(Button.builder(Component.translatable("omniisle.editor.new_shape.short"), button -> {
            state.rerollShape();
            updateHistory();
            invalidatePreview();
        }).bounds(controlsX, y, half, 20).tooltip(Tooltip.create(Component.translatable("omniisle.editor.new_shape.tooltip"))).build());
        newBiomesButton = addRenderableWidget(Button.builder(Component.translatable(compactLayout ? "omniisle.editor.biomes.short" : "omniisle.editor.new_biomes.short"), button -> {
            if (compactLayout) {
                ClientScreenNavigator.open(minecraft, new BiomeSelectionScreen(this, state));
            } else {
                state.rerollBiomes();
                invalidatePreview();
            }
        }).bounds(controlsX + half + 4, y, half, 20).tooltip(Tooltip.create(Component.translatable(
            compactLayout ? "omniisle.editor.biomes.tooltip" : "omniisle.editor.new_biomes.tooltip"))).build());

        if (!compactLayout) {
            y += rowStep;
            addRenderableWidget(distributionButton(state, controlsX, y, controlsWidth, this::invalidatePreview));
        }

        y += rowStep;
        undoButton = addRenderableWidget(Button.builder(Component.translatable("omniisle.editor.undo"), button -> history(false))
            .bounds(controlsX, y, half, 20).tooltip(Tooltip.create(Component.translatable("omniisle.editor.undo.tooltip"))).build());
        redoButton = addRenderableWidget(Button.builder(Component.translatable("omniisle.editor.redo"), button -> history(true))
            .bounds(controlsX + half + 4, y, half, 20).tooltip(Tooltip.create(Component.translatable("omniisle.editor.redo.tooltip"))).build());
        updateHistory();

        int bottomY = bottomY();
        doneButton = addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> commitDesign())
            .bounds(width / 2 - 154, bottomY, 150, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), button -> onClose())
            .bounds(width / 2 + 4, bottomY, 150, 20).build());

        if (previewTexture == null) {
            previewTexture = createPreviewTexture();
            minecraft.getTextureManager().register(previewId, previewTexture);
        }
        invalidatePreview();
    }

    static CycleButton<BiomeLayout.Mode> distributionButton(IslandDraft state, int x, int y,
                                                                      int buttonWidth, Runnable changed) {
        return CycleButton
            .<BiomeLayout.Mode>builder(mode -> Component.translatable("omniisle.distribution." + mode.id), state.distribution())
            .withValues(java.util.List.of(BiomeLayout.Mode.CLIMATE, BiomeLayout.Mode.ZONES, BiomeLayout.Mode.RANDOM))
            .withTooltip(mode -> Tooltip.create(Component.translatable("omniisle.distribution." + mode.id + ".tooltip")))
            .create(x, y, buttonWidth, 20, Component.translatable("omniisle.editor.distribution"), (button, value) -> {
                state.setDistribution(value);
                changed.run();
            });
    }

    private int bottomY() {
        int contentBottom = Math.max(previewY + previewSize, controlsY + controlsHeight + 6);
        return Math.min(height - 29, contentBottom + 20);
    }

    /** Bridges the constructor signature changed by Minecraft 1.21.5. */
    private static DynamicTexture createPreviewTexture() {
        try {
            var named = DynamicTexture.class.getDeclaredConstructor(
                String.class, int.class, int.class, boolean.class);
            named.setAccessible(true);
            return named.newInstance("OmniIsle biome preview",
                IslandDraft.RESOLUTION, IslandDraft.RESOLUTION, false);
        } catch (ReflectiveOperationException ignored) {
            try {
                var legacy = DynamicTexture.class.getDeclaredConstructor(
                    int.class, int.class, boolean.class);
                legacy.setAccessible(true);
                return legacy.newInstance(IslandDraft.RESOLUTION, IslandDraft.RESOLUTION, false);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException("Unsupported NativeImageBackedTexture constructor", exception);
            }
        }
    }

    private void selectTool(Tool selected) {
        stroke = null;
        state.endStroke();
        updateHistory();
        tool = selected;
        updateToolButtons();
    }

    BiomePreview.Type currentBrush() { return brushBiome; }

    void chooseBiome(BiomePreview.Type biome) {
        brushBiome = biome;
        selectTool(Tool.BIOME);
    }

    private void updateToolButtons() {
        if (!state.isBiomeEnabled(brushBiome)) {
            brushBiome = state.enabledBiomes(BiomePreview.Category.LAND).get(0);
            if (tool == Tool.BIOME) tool = Tool.PICKER;
        }
        if (biomeButton == null || pickerButton == null) return;
        var label = Component.translatable("omniisle.editor.paint.short", Component.translatable(brushBiome.translationKey()));
        var brush = Component.literal(shortened(controlsWidth < 220 && tool == Tool.BIOME
            ? Component.translatable(brushBiome.translationKey()) : label, controlsWidth - 104));
        biomeButton.setMessage(tool == Tool.BIOME ? brush.withStyle(ChatFormatting.GREEN) : brush);
        var picker = Component.translatable("omniisle.editor.picker.short");
        pickerButton.setMessage(tool == Tool.PICKER ? picker.withStyle(ChatFormatting.GREEN) : picker);
        landButton.setMessage(Component.translatable("omniisle.editor.land.short")
            .withStyle(tool == Tool.LAND ? ChatFormatting.GREEN : ChatFormatting.WHITE));
        eraserButton.setMessage(Component.translatable("omniisle.editor.eraser.short")
            .withStyle(tool == Tool.ERASER ? ChatFormatting.GREEN : ChatFormatting.WHITE));
    }

    private void updateHistory() {
        if (undoButton == null || redoButton == null) return;
        undoButton.active = state.canUndo();
        redoButton.active = state.canRedo();
    }

    private void history(boolean redo) {
        if (saving || stroke != null || draggedWeight != null) return;
        if (redo) state.redoStroke();
        else state.undoStroke();
        updateHistory();
        invalidatePreview();
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (saving) return true;
        int key = event.key(), modifiers = event.modifiers();
        if ((modifiers & org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL) != 0
                && (key == org.lwjgl.glfw.GLFW.GLFW_KEY_Z || key == org.lwjgl.glfw.GLFW.GLFW_KEY_Y)) {
            history(key == org.lwjgl.glfw.GLFW.GLFW_KEY_Y || (modifiers & org.lwjgl.glfw.GLFW.GLFW_MOD_SHIFT) != 0);
            return true;
        }
        return super.keyPressed(event);
    }

    private void invalidatePreview() {
        previewMask = null;
        dirtyLeft = dirtyTop = 0;
        dirtyRight = dirtyBottom = IslandDraft.RESOLUTION;
        previewDirty = true;
    }

    // Biome paint never moves the coastline or the automatic layout.
    private void invalidateDab(int x, int z) {
        dirtyLeft = Math.min(dirtyLeft, Math.max(0, x - brushRadius));
        dirtyTop = Math.min(dirtyTop, Math.max(0, z - brushRadius));
        dirtyRight = Math.max(dirtyRight, Math.min(IslandDraft.RESOLUTION, x + brushRadius + 1));
        dirtyBottom = Math.max(dirtyBottom, Math.min(IslandDraft.RESOLUTION, z + brushRadius + 1));
        previewDirty = true;
    }

    private void refreshPreviewTexture() {
        long now = System.nanoTime();
        if (!previewDirty || now - lastPreviewUpload < 16_000_000L || previewTexture == null) return;
        NativeImage image = previewTexture.getPixels();
        if (previewMask == null && state.hasLand()) previewMask = WorldPackBuilder.terrainMask(state);
        for (int z = dirtyTop; z < dirtyBottom; z++) {
            for (int x = dirtyLeft; x < dirtyRight; x++) {
                int color = previewBiome(x, z).color;
                image.setPixel(x, z, color);
            }
        }
        previewTexture.upload();
        dirtyLeft = dirtyTop = IslandDraft.RESOLUTION;
        dirtyRight = dirtyBottom = 0;
        previewDirty = false;
        lastPreviewUpload = now;
    }

    private BiomePreview.Type previewBiome(int x, int z) {
        double wx = state.worldX(x), wz = state.worldZ(z);
        double value = previewMask == null ? (state.isLand(x, z) ? 0.3 : -1.0) : previewMask.sampleTerrainValue(wx, wz);
        // Keep water pixels selectable as ocean even on the shallow shelf.
        return state.surfaceBiome(state.isLand(x, z) ? value : Math.min(-0.17, value), wx, wz);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        refreshPreviewTexture();
        super.extractRenderState(context, mouseX, mouseY, delta);
        int headerY = Math.max(6, previewY - 38);
        int headerWidth = Math.min(300, width - 24);
        drawPanel(context, (width - headerWidth) / 2, headerY, headerWidth, 22, 0xFF26312D);
        Component heading = title;
        if (!saving && isInsidePreview(mouseX, mouseY)) {
            int x = pixel(mouseX, previewX), z = pixel(mouseY, previewY);
            BiomePreview.Type biome = previewBiome(x, z);
            heading = Component.translatable("omniisle.editor.point", Component.translatable(biome.translationKey()),
                Math.round(state.worldX(x)), Math.round(state.worldZ(z)));
            drawBrushCursor(context, mouseX, mouseY);
        }
        context.centeredText(font, Component.literal(shortened(heading, headerWidth - 12)), width / 2, headerY + 7, 0xFFF4E8C1);
        if (tool == Tool.BIOME) {
            drawSwatch(context, controlsX + 8, controlsY + 3 * rowStep + 10, brushBiome.color);
        }
        if (!status.getString().isEmpty()) {
            context.centeredText(font, status, width / 2, height - 11,
                saving ? 0xFFFFA000 : 0xFFFF5555);
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        super.extractBackground(context, mouseX, mouseY, delta);
        context.fill(0, 0, width, height, 0x24000000);

        drawPanel(context, previewX - 6, previewY - 6, previewSize + 12, previewSize + 12, 0xFF25312E);
        context.blit(RenderPipelines.GUI_TEXTURED, previewId, previewX, previewY, 0.0F, 0.0F,
            previewSize, previewSize, IslandDraft.RESOLUTION, IslandDraft.RESOLUTION,
            IslandDraft.RESOLUTION, IslandDraft.RESOLUTION);
        context.outline(previewX - 1, previewY - 1, previewSize + 2, previewSize + 2, 0xFFB6C1AA);

        drawPanel(context, controlsX - 6, controlsY - 6, controlsWidth + 12, controlsHeight + 12, 0xFF2A302B);
        if (!compactLayout) {
            drawPanel(context, biomeListX - 4, biomeListY - 4,
                biomeListWidth + 8, biomeListHeight + 8, 0xFF202B2C);
            drawChoiceList(context, mouseX, mouseY);
        }

        int bottomY = bottomY();
        drawPanel(context, width / 2 - 162, bottomY - 5, 324, 30, 0xFF2A302B);
    }

    private static void drawPanel(GuiGraphicsExtractor context, int x, int y, int panelWidth,
                                           int panelHeight, int interior) {
        context.fill(x, y, x + panelWidth, y + panelHeight, 0xFF090B0A);
        context.fill(x + 1, y + 1, x + panelWidth - 1, y + panelHeight - 1, 0xFF788078);
        context.fill(x + 2, y + 2, x + panelWidth - 2, y + panelHeight - 2, 0xFF343A35);
        context.fill(x + 4, y + 4, x + panelWidth - 4, y + panelHeight - 4, interior);
        context.horizontalLine(x + 4, x + panelWidth - 5, y + 4, 0xFF566158);
        context.verticalLine(x + 4, y + 4, y + panelHeight - 5, 0xFF566158);
        context.horizontalLine(x + 4, x + panelWidth - 5, y + panelHeight - 5, 0xFF141916);
        context.verticalLine(x + panelWidth - 5, y + 4, y + panelHeight - 5, 0xFF141916);
    }

    private void drawBrushCursor(GuiGraphicsExtractor context, int mouseX, int mouseY) {
        int radius = Math.max(2, (int)Math.round(brushRadius * previewSize / (double)IslandDraft.RESOLUTION));
        Tool cursor = stroke == null ? tool : stroke;
        if (cursor == Tool.PICKER) {
            context.fill(mouseX - 4, mouseY, mouseX + 5, mouseY + 1, 0xFFFFFFFF);
            context.fill(mouseX, mouseY - 4, mouseX + 1, mouseY + 5, 0xFFFFFFFF);
            return;
        }
        int color = cursor == Tool.BIOME ? brushBiome.color : cursor == Tool.LAND ? 0xFFFFFFFF : 0xFFFF6666;
        ring(context, mouseX, mouseY, radius + 1, 0xDD151515);
        ring(context, mouseX, mouseY, radius, color);
    }

    private void ring(GuiGraphicsExtractor context, int cx, int cy, int radius, int color) {
        for (int i = 0; i <= radius; i++) {
            int j = (int)Math.round(Math.sqrt(radius * radius - i * i));
            if (i > j) break;
            for (int dx = -1; dx <= 1; dx += 2) {
                for (int dz = -1; dz <= 1; dz += 2) {
                    dot(context, cx + dx * i, cy + dz * j, color);
                    dot(context, cx + dx * j, cy + dz * i, color);
                }
            }
        }
    }

    private void dot(GuiGraphicsExtractor context, int x, int y, int color) {
        if (isInsidePreview(x, y)) context.fill(x, y, x + 1, y + 1, color);
    }

    private void drawChoiceList(GuiGraphicsExtractor context, int mouseX, int mouseY) {
        context.fill(biomeListX, biomeListY, biomeListX + biomeListWidth, biomeListY + biomeListHeight, 0xF0101717);
        context.outline(biomeListX, biomeListY, biomeListWidth, biomeListHeight, 0xFF819086);
        int middle = biomeListX + biomeListWidth / 2;
        context.fill(showStructures ? middle : biomeListX + 1, biomeListY + 1,
            showStructures ? biomeListX + biomeListWidth - 1 : middle, biomeListY + 19, 0xFF435A47);
        context.centeredText(font, Component.translatable("omniisle.editor.biomes"),
            biomeListX + biomeListWidth / 4, biomeListY + 6, showStructures ? 0xFFAAAAAA : 0xFFFFFFFF);
        context.centeredText(font, Component.translatable("omniisle.editor.structures"),
            biomeListX + biomeListWidth * 3 / 4, biomeListY + 6, showStructures ? 0xFFFFFFFF : 0xFFAAAAAA);
        int rowHeight = 15;
        int firstY = biomeListY + 20;
        int visibleRows = Math.max(1, (biomeListHeight - 22) / rowHeight);
        int itemCount = showStructures ? IslandDraft.STRUCTURE_OPTIONS.size() : IslandDraft.OVERWORLD_BIOMES.size();
        int maxScroll = Math.max(0, itemCount - visibleRows);
        biomeScroll = Math.min(biomeScroll, maxScroll);
        for (int visible = 0; visible < visibleRows; visible++) {
            int index = visible + biomeScroll;
            if (index >= itemCount) break;
            int y = firstY + visible * rowHeight;
            boolean hovered = mouseX >= biomeListX + 2 && mouseX < biomeListX + biomeListWidth - 2
                && mouseY >= y && mouseY < y + rowHeight;
            if (hovered) context.fill(biomeListX + 2, y, biomeListX + biomeListWidth - 2, y + rowHeight, 0x6652684F);
            boolean checked;
            Component label;
            int markerColor;
            int labelWidth = biomeListWidth - 40;
            if (showStructures) {
                IslandDraft.StructureOption option = IslandDraft.STRUCTURE_OPTIONS.get(index);
                checked = state.isStructureEnabled(option);
                label = Component.translatable(option.translationKey);
                markerColor = 0xFFE1B866;
            } else {
                BiomePreview.Type biome = IslandDraft.OVERWORLD_BIOMES.get(index);
                checked = state.isBiomeEnabled(biome);
                label = Component.translatable(biome.translationKey());
                markerColor = biome.color;
                if (tool == Tool.BIOME && biome == brushBiome) {
                    context.fill(biomeListX + 2, y + 1, biomeListX + 15, y + 14, 0xFFFAE3A0);
                }
                if (BiomeWeightBar.shown(state, biome)) {
                    labelWidth -= BiomeWeightBar.RESERVED;
                    BiomeWeightBar.draw(context, font, state, biome, weightRowRight(), y);
                }
            }
            drawSwatch(context, biomeListX + 8, y + 7, markerColor);
            int boxX = biomeListX + 17;
            context.outline(boxX, y + 3, 9, 9, 0xFFD0D0D0);
            if (checked) {
                context.fill(boxX + 2, y + 5, boxX + 7, y + 10, 0xFF55FF55);
            }
            context.text(font, shortened(label, labelWidth), biomeListX + 30, y + 3,
                checked ? 0xFFFFFFFF : 0xFF777777, false);
        }
        if (maxScroll > 0) {
            int trackY = biomeListY + 20;
            int trackH = biomeListHeight - 23;
            int thumbH = Math.max(12, trackH * visibleRows / itemCount);
            int thumbY = trackY + (trackH - thumbH) * biomeScroll / maxScroll;
            context.fill(biomeListX + biomeListWidth - 4, trackY,
                biomeListX + biomeListWidth - 2, trackY + trackH, 0xFF303840);
            context.fill(biomeListX + biomeListWidth - 4, thumbY,
                biomeListX + biomeListWidth - 2, thumbY + thumbH, 0xFFB0B8C0);
        }
    }

    static void drawSwatch(GuiGraphicsExtractor context, int centerX, int centerY, int color) {
        context.fill(centerX - 5, centerY - 5, centerX + 6, centerY + 6, 0xFF090B0A);
        context.fill(centerX - 4, centerY - 4, centerX + 5, centerY + 5, color);
    }

    private String shortened(Component label, int maxWidth) {
        String value = label.getString();
        if (font.width(value) <= maxWidth) return value;
        String ellipsis = "…";
        return font.plainSubstrByWidth(value, Math.max(0, maxWidth - font.width(ellipsis))) + ellipsis;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();
        if (saving || stroke != null || draggedWeight != null) return true;
        if (button == MOUSE_BUTTON_LEFT && isInsideBiomeList(mouseX, mouseY)) {
            if (mouseY < biomeListY + 20) {
                showStructures = mouseX >= biomeListX + biomeListWidth / 2;
                biomeScroll = 0;
                return true;
            }
            int index = biomeScroll + ((int)mouseY - (biomeListY + 20)) / 15;
            int itemCount = showStructures ? IslandDraft.STRUCTURE_OPTIONS.size() : IslandDraft.OVERWORLD_BIOMES.size();
            if (index >= 0 && index < itemCount && index - biomeScroll < (biomeListHeight - 22) / 15) {
                if (!showStructures && mouseX < biomeListX + 16) {
                    BiomePreview.Type color = IslandDraft.OVERWORLD_BIOMES.get(index);
                    if (state.isBiomeEnabled(color) && color.category != BiomePreview.Category.CAVE) {
                        chooseBiome(color);
                        return true;
                    }
                }
                if (!showStructures && BiomeWeightBar.shown(state, IslandDraft.OVERWORLD_BIOMES.get(index))
                    && BiomeWeightBar.contains(weightRowRight(), mouseX)) {
                    draggedWeight = IslandDraft.OVERWORLD_BIOMES.get(index);
                    BiomeWeightBar.apply(state, draggedWeight, weightRowRight(), mouseX);
                    invalidatePreview();
                    return true;
                }
                if (showStructures) {
                    state.toggleStructure(IslandDraft.STRUCTURE_OPTIONS.get(index));
                } else if (!state.toggleBiome(IslandDraft.OVERWORLD_BIOMES.get(index))) {
                    status = Component.translatable("omniisle.editor.error.one_biome");
                    return true;
                }
                updateToolButtons();
                status = Component.empty();
                invalidatePreview();
            }
            return true;
        }
        if (isInsidePreview(mouseX, mouseY)
                && (button == MOUSE_BUTTON_LEFT || button == MOUSE_BUTTON_RIGHT || button == MOUSE_BUTTON_MIDDLE)) {
            if (button == MOUSE_BUTTON_MIDDLE || (button == MOUSE_BUTTON_LEFT && tool == Tool.PICKER)) {
                chooseBiome(previewBiome(pixel(mouseX, previewX), pixel(mouseY, previewY)));
                return true;
            }
            lastPaintX = -1;
            state.beginStroke();
            strokeButton = button;
            boolean biomeMode = tool == Tool.BIOME || tool == Tool.PICKER;
            stroke = button == MOUSE_BUTTON_LEFT ? tool : biomeMode ? Tool.CLEAR_BIOME : Tool.ERASER;
            applyBrush(mouseX, mouseY, stroke);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (!saving && isInsidePreview(mouseX, mouseY) && verticalAmount != 0) {
            brushSlider.adjust((int)Math.signum(verticalAmount));
            return true;
        }
        if (isInsideBiomeList(mouseX, mouseY)) {
            int visibleRows = Math.max(1, (biomeListHeight - 22) / 15);
            int itemCount = showStructures ? IslandDraft.STRUCTURE_OPTIONS.size() : IslandDraft.OVERWORLD_BIOMES.size();
            int maxScroll = Math.max(0, itemCount - visibleRows);
            biomeScroll = Math.max(0, Math.min(maxScroll, biomeScroll - (int)Math.signum(verticalAmount)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();
        if (draggedWeight != null) {
            BiomeWeightBar.apply(state, draggedWeight, weightRowRight(), mouseX);
            invalidatePreview();
            return true;
        }
        if (!saving && stroke != null && button == strokeButton) {
            if (isInsidePreview(mouseX, mouseY)) applyBrush(mouseX, mouseY, stroke);
            else lastPaintX = -1;
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (stroke != null && event.button() != strokeButton) return true;
        state.endStroke();
        updateHistory();
        stroke = null;
        lastPaintX = -1;
        lastPaintZ = -1;
        draggedWeight = null;
        return super.mouseReleased(event);
    }

    private int pixel(double position, int origin) {
        return Math.max(0, Math.min(IslandDraft.RESOLUTION - 1,
            (int)((position - origin) * IslandDraft.RESOLUTION / previewSize)));
    }

    private void dab(int x, int z, Tool selectedTool) {
        if (selectedTool == Tool.BIOME || selectedTool == Tool.CLEAR_BIOME) {
            state.paintBiome(x, z, brushRadius, selectedTool == Tool.BIOME ? brushBiome : null);
            invalidateDab(x, z);
        } else {
            state.paint(x, z, brushRadius, selectedTool == Tool.LAND);
        }
    }

    private void applyBrush(double mouseX, double mouseY, Tool selectedTool) {
        int px = pixel(mouseX, previewX);
        int pz = pixel(mouseY, previewY);
        if (lastPaintX >= 0) {
            int dx = px - lastPaintX;
            int dz = pz - lastPaintZ;
            int steps = Math.max(Math.abs(dx), Math.abs(dz));
            for (int i = 1; i <= steps; i++) {
                dab(lastPaintX + dx * i / steps, lastPaintZ + dz * i / steps, selectedTool);
            }
        } else {
            dab(px, pz, selectedTool);
        }
        lastPaintX = px;
        lastPaintZ = pz;
        if (selectedTool == Tool.LAND || selectedTool == Tool.ERASER) invalidatePreview();
    }

    private int weightRowRight() { return biomeListX + biomeListWidth - 6; }

    private boolean isInsidePreview(double x, double y) {
        return x >= previewX && y >= previewY && x < previewX + previewSize && y < previewY + previewSize;
    }

    private boolean isInsideBiomeList(double x, double y) {
        return !compactLayout && x >= biomeListX && y >= biomeListY
            && x < biomeListX + biomeListWidth && y < biomeListY + biomeListHeight;
    }

    void refreshPreview() { invalidatePreview(); }

    private void commitDesign() {
        if (saving || stroke != null || draggedWeight != null) return;
        if (!state.hasLand()) {
            status = Component.translatable("omniisle.editor.error.empty");
            return;
        }
        Pair<Path, PackRepository> pair = ((CreateWorldBridge)parent).omniisle$getScannedPack(
            parent.getUiState().getSettings().dataConfiguration());
        if (pair == null) {
            status = Component.translatable("omniisle.editor.error.datapack");
            return;
        }
        saving = true;
        doneButton.active = false;
        status = Component.translatable("omniisle.editor.saving");
        IslandDraft snapshot = state.copy();
        CompletableFuture.runAsync(() -> {
            try {
                WorldPackBuilder.export(pair.getFirst(), snapshot);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }).whenComplete((ignored, throwable) -> minecraft.execute(() -> {
            if (throwable != null) {
                saving = false;
                doneButton.active = true;
                Throwable cause = throwable.getCause() == null ? throwable : throwable.getCause();
                status = Component.literal(cause.getMessage() == null ? cause.toString() : cause.getMessage());
                return;
            }
            PackRepository manager = pair.getSecond();
            manager.reload();
            String generatedId = manager.getAvailableIds().stream()
                .filter(id -> id.endsWith(WorldPackBuilder.FILE_NAME)).findFirst().orElse(null);
            if (generatedId == null || (!manager.getSelectedIds().contains(generatedId) && !manager.addPack(generatedId))) {
                saving = false;
                doneButton.active = true;
                status = Component.translatable("omniisle.editor.error.datapack");
                return;
            }
            EditorDraftStore.saveDraft(parent, snapshot);
            ((CreateWorldBridge)parent).omniisle$applyPack(
                manager, true, configuration -> ClientScreenNavigator.open(minecraft, parent));
        }));
    }

    @Override
    public void onClose() { if (saving) return; ClientScreenNavigator.open(minecraft, parent); }

    @Override
    public void removed() {
        if (previewTexture != null && minecraft != null) {
            minecraft.getTextureManager().release(previewId);
            previewTexture = null;
        }
    }

    private static final double SIZE_RANGE = IslandDraft.MAX_ISLAND_SIZE - IslandDraft.MIN_ISLAND_SIZE;

    private final class IslandSizeSlider extends AbstractSliderButton {
        private IslandSizeSlider(int x, int y, int width, int height) {
            super(x, y, width, height, Component.empty(), (state.islandSize() - (double)IslandDraft.MIN_ISLAND_SIZE) / SIZE_RANGE);
            updateMessage();
        }
        @Override protected void updateMessage() {
            setMessage(Component.translatable("omniisle.editor.size", state.islandSize()));
        }
        @Override protected void applyValue() {
            int size = IslandDraft.MIN_ISLAND_SIZE + (int)Math.round(value * SIZE_RANGE / 100.0) * 100;
            state.setIslandSize(size);
            updateMessage();
            invalidatePreview();
        }
    }

    private final class BrushSizeSlider extends AbstractSliderButton {
        private void adjust(int delta) {
            brushRadius = Math.max(1, Math.min(18, brushRadius + delta));
            value = (brushRadius - 1.0) / 17.0;
            updateMessage();
        }
        private BrushSizeSlider(int x, int y, int width, int height) {
            super(x, y, width, height, Component.empty(), (brushRadius - 1.0) / 17.0);
            updateMessage();
        }
        @Override protected void updateMessage() {
            setMessage(Component.translatable("omniisle.editor.brush_size", brushRadius));
        }
        @Override protected void applyValue() {
            brushRadius = 1 + (int)Math.round(value * 17.0);
            updateMessage();
        }
    }
}
