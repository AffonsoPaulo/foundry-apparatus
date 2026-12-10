package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.integration.viewer.PreviewCamera;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MaterialCountView;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

/**
 * The interactive 3D preview of a multiblock in JEI and EMI (spec 004 T048): it turns by itself until the player drags
 * it (turn and tilt), the wheel or + / − zoom (only over the preview), the play button pauses and resumes, ◀ ▶ step
 * through the layers, a right-click resets, and the block under the mouse is outlined and named in a tooltip; a click
 * on it opens its recipes. A drag starts from the viewer's own click event (JEI and EMI both give one); EMI gives no drag
 * events for recipes, so while it lasts the mouse button is polled each frame, the same in both.
 *
 * <p>Each structure keeps its camera while the viewer is open; one not drawn for a while is forgotten.
 */
public final class StructurePreview {

    static final int BUTTON = 10;
    /** A camera not drawn for this long is dropped (the viewer was closed or moved on). */
    static final long FORGET_MILLIS = 10_000;
    /** Pixels the mouse may move between press and release and still count as a click on the block. */
    static final double CLICK_SLOP = 3;

    private static final Map<String, State> STATES = new HashMap<>();

    private StructurePreview() {
    }

    /** One structure's preview: its camera and what the mouse is doing to it. */
    static final class State {
        final PreviewCamera camera;
        long previousSeen;
        boolean dragging;
        boolean moved;
        double pressX;
        double pressY;
        double lastX;
        double lastY;
        Optional<ViewerExtras.Cell> hovered = Optional.empty();
        Optional<Control> hoveredControl = Optional.empty();

        final dev.affonso.foundryapparatus.core.model.PreviewSettings settings;

        State(MultiblockStructureView v, long now) {
            settings = v.preview();
            camera = new PreviewCamera(v.preview(), now);
        }
    }

    enum Control {
        PAUSE, ZOOM_IN, ZOOM_OUT, RESET, LAYER_DOWN, LAYER_UP
    }

    private static synchronized State state(MultiblockStructureView v, long now) {
        STATES.values().removeIf(s -> now - s.camera.lastSeen() > FORGET_MILLIS && s.camera.lastSeen() != 0);
        State s = STATES.get(v.machineId().toString());
        if (s == null || !s.settings.equals(v.preview())) { // new, or the pack changed it (a /reload): start from the new settings
            s = new State(v, now);
            STATES.put(v.machineId().toString(), s);
        }
        s.previousSeen = s.camera.lastSeen();
        s.camera.seen(now);
        return s;
    }

    // ------------------------------------------------------------------------------------------ geometry

    static int width() {
        return ViewerExtras.WIDTH;
    }

    static int height() {
        return ViewerExtras.PREVIEW_3D;
    }

    static boolean inside(int top, double mx, double my) {
        return mx >= 0 && mx < width() && my >= top && my < top + height();
    }

    /** Where each control sits: a column at the right edge, the layer arrows at the bottom left. */
    static int[] rect(Control c, int top) {
        int right = width() - BUTTON - 1;
        int bottom = top + height() - BUTTON - 1;
        return switch (c) {
            case PAUSE -> new int[] {right, top + 1};
            case ZOOM_IN -> new int[] {right, top + 1 + (BUTTON + 2)};
            case ZOOM_OUT -> new int[] {right, top + 1 + 2 * (BUTTON + 2)};
            case RESET -> new int[] {right, top + 1 + 3 * (BUTTON + 2)};
            case LAYER_DOWN -> new int[] {1, bottom};
            case LAYER_UP -> new int[] {1 + BUTTON + 2, bottom};
        };
    }

    static Optional<Control> control(int top, double mx, double my) {
        for (Control c : Control.values()) {
            int[] r = rect(c, top);
            if (mx >= r[0] && mx < r[0] + BUTTON && my >= r[1] && my < r[1] + BUTTON) {
                return Optional.of(c);
            }
        }
        return Optional.empty();
    }

    private static float baseScale(MultiblockStructureView v) {
        float across = (float) Math.sqrt(v.sizeX() * v.sizeX() + v.sizeZ() * v.sizeZ());
        float size = Math.max(1, Math.max(across, v.sizeY() * 1.2f));
        return (height() - 10) / size;
    }

    // ------------------------------------------------------------------------------------------ input

    /** A click from the viewer's own events: the controls, and a right-click to reset. True when it was used. */
    public static boolean click(MultiblockStructureView v, int top, double mx, double my, int button) {
        if (!inside(top, mx, my)) {
            return false;
        }
        long now = System.currentTimeMillis();
        State s = state(v, now);
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            s.camera.reset(now);
            return true;
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        Optional<Control> c = control(top, mx, my);
        if (c.isEmpty()) { // a press on the structure: a drag, or a click on a block when it does not move
            s.dragging = true;
            s.moved = false;
            s.pressX = mx;
            s.pressY = my;
            s.lastX = mx;
            s.lastY = my;
            return true;
        }
        switch (c.get()) {
            case PAUSE -> s.camera.togglePause(now);
            case ZOOM_IN -> s.camera.zoom(1);
            case ZOOM_OUT -> s.camera.zoom(-1);
            case RESET -> s.camera.reset(now);
            case LAYER_DOWN -> s.camera.stepLayer(-1, v.sizeY());
            case LAYER_UP -> s.camera.stepLayer(1, v.sizeY());
        }
        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1f));
        return true;
    }

    /** The wheel over the preview zooms (JEI; EMI has no wheel event for recipes, so it has + / −). */
    public static boolean scroll(MultiblockStructureView v, int top, double mx, double my, double amount) {
        if (!inside(top, mx, my) || amount == 0) {
            return false;
        }
        state(v, System.currentTimeMillis()).camera.zoom(Math.signum(amount));
        return true;
    }

    /** A frame gap longer than this means the preview was not on screen: a drag in progress is dropped. */
    static final long STALE_MILLIS = 250;

    /** While a drag lasts, follows the left button each frame: moving turns the view; a release without moving opens recipes. */
    private static void poll(State s, MultiblockStructureView v, double mx, double my, long now) {
        if (!s.dragging) {
            return;
        }
        if (now - s.previousSeen > STALE_MILLIS) {
            s.dragging = false;
            s.moved = false;
            return;
        }
        var window = Minecraft.getInstance().getWindow().getWindow();
        boolean down = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        if (down) {
            if (Math.abs(mx - s.pressX) > CLICK_SLOP || Math.abs(my - s.pressY) > CLICK_SLOP) {
                s.moved = true;
            }
            if (s.moved) {
                s.camera.drag(mx - s.lastX, my - s.lastY, now);
            }
            s.lastX = mx;
            s.lastY = my;
            return;
        }
        s.dragging = false;
        if (!s.moved) {
            // after the frame: opening another page while this one draws would swap the screen mid-render
            s.hovered.flatMap(cell -> stack(v, cell)).ifPresent(stack -> Minecraft.getInstance().tell(() -> RecipeViewers.showRecipesOf(stack)));
        }
        s.moved = false;
    }

    // ------------------------------------------------------------------------------------------ drawing

    /** The layer line, the structure in 3D with the block under the mouse outlined, and the controls. */
    public static void draw(GuiGraphics g, MultiblockStructureView v, int top, double mx, double my) {
        long now = System.currentTimeMillis();
        State s = state(v, now);
        poll(s, v, mx, my, now);
        PreviewCamera cam = s.camera;
        var font = Minecraft.getInstance().font;
        int upTo = cam.upTo(v.sizeY(), now);
        Component layerLine = cam.chosenLayer() < 0
                ? Component.translatable("foundry_apparatus.viewer.structure.layer", upTo + 1, v.sizeY())
                : upTo == v.sizeY() - 1
                        ? Component.translatable("foundry_apparatus.viewer.structure.all_layers")
                        : Component.translatable("foundry_apparatus.viewer.structure.layer_fixed", upTo + 1, v.sizeY());
        g.drawString(font, layerLine, 0, ViewerExtras.LINE, 0xFF404040, false);

        float scale = baseScale(v) * (float) cam.zoom();
        double yaw = cam.yaw(now);
        double pitch = cam.pitch();
        float cx = width() / 2f;
        float cy = top + height() / 2f;
        List<ViewerExtras.Cell> cells = ViewerExtras.cells(v);
        s.hovered = inside(top, mx, my) && control(top, mx, my).isEmpty() && !(s.dragging && s.moved)
                ? PreviewCamera.pick(cells, c -> new PreviewCamera.Cell(c.x(), c.y(), c.z()), v.sizeX(), v.sizeY(), v.sizeZ(), cx, cy, scale,
                        yaw, pitch, upTo, mx, my)
                : Optional.empty();
        s.hoveredControl = inside(top, mx, my) ? control(top, mx, my) : Optional.empty();

        scissor(g, 0, top, width(), top + height());
        var mc = Minecraft.getInstance();
        var blocks = mc.getBlockRenderer();
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 150);
        pose.scale(scale, -scale, scale);
        pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees((float) pitch));
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees((float) yaw));
        pose.translate(-v.sizeX() / 2f, -v.sizeY() / 2f, -v.sizeZ() / 2f);
        com.mojang.blaze3d.platform.Lighting.setupFor3DItems();
        var buffers = g.bufferSource();
        for (ViewerExtras.Cell c : cells) {
            if (c.y() > upTo) {
                continue;
            }
            pose.pushPose();
            pose.translate(c.x(), c.y(), c.z());
            if (c.state().getRenderShape() == net.minecraft.world.level.block.RenderShape.MODEL) {
                blocks.renderSingleBlock(c.state(), pose, buffers, net.minecraft.client.renderer.LightTexture.FULL_BRIGHT,
                        net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
            } else {
                // a block drawn by its block entity (a GeckoLib machine, a chest) shows its plain block model here
                blocks.getModelRenderer().renderModel(pose.last(),
                        buffers.getBuffer(net.minecraft.client.renderer.ItemBlockRenderTypes.getRenderType(c.state(), false)), c.state(),
                        blocks.getBlockModel(c.state()), 1f, 1f, 1f, net.minecraft.client.renderer.LightTexture.FULL_BRIGHT,
                        net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
            }
            pose.popPose();
        }
        s.hovered.ifPresent(c -> net.minecraft.client.renderer.LevelRenderer.renderLineBox(pose,
                buffers.getBuffer(net.minecraft.client.renderer.RenderType.lines()), c.x() - 0.002, c.y() - 0.002, c.z() - 0.002,
                c.x() + 1.002, c.y() + 1.002, c.z() + 1.002, 1f, 1f, 1f, 1f));
        g.flush();
        pose.popPose();
        com.mojang.blaze3d.platform.Lighting.setupForFlatItems();
        g.disableScissor();

        pose.pushPose();
        pose.translate(0, 0, 400); // controls over the structure
        for (Control c : Control.values()) {
            drawControl(g, c, rect(c, top), s.hoveredControl.filter(c::equals).isPresent(), cam.paused());
        }
        pose.popPose();
    }

    /** Cuts drawing to a box given in the current pose's coordinates (scissor works in screen coordinates). */
    private static void scissor(GuiGraphics g, int x0, int y0, int x1, int y1) {
        var m = g.pose().last().pose();
        Vector3f a = m.transformPosition(new Vector3f(x0, y0, 0));
        Vector3f b = m.transformPosition(new Vector3f(x1, y1, 0));
        g.enableScissor((int) Math.floor(Math.min(a.x, b.x)), (int) Math.floor(Math.min(a.y, b.y)),
                (int) Math.ceil(Math.max(a.x, b.x)), (int) Math.ceil(Math.max(a.y, b.y)));
    }

    /** The buttons' sprite sheet: one 10x10 column per button, normal on top and hovered below. */
    static final net.minecraft.resources.ResourceLocation BUTTONS =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "textures/gui/viewer/preview_buttons.png");

    private static void drawControl(GuiGraphics g, Control c, int[] r, boolean hover, boolean paused) {
        int column = switch (c) {
            case PAUSE -> paused ? 1 : 0;
            case ZOOM_IN -> 2;
            case ZOOM_OUT -> 3;
            case RESET -> 4;
            case LAYER_DOWN -> 5;
            case LAYER_UP -> 6;
        };
        g.blit(BUTTONS, r[0], r[1], column * BUTTON, hover ? BUTTON : 0, BUTTON, BUTTON, 7 * BUTTON, 2 * BUTTON);
    }

    // ------------------------------------------------------------------------------------------ tooltip

    private static Optional<ItemStack> stack(MultiblockStructureView v, ViewerExtras.Cell cell) {
        return v.material(cell.symbol()).flatMap(m -> ViewerExtras.stacks(m, v.machineId()).stream().filter(st -> !st.isEmpty()).findFirst())
                .map(st -> st.copyWithCount(1));
    }

    /** What the tooltip says under the mouse: the block (its name, tag, properties) or the control. */
    public static List<Component> tooltip(MultiblockStructureView v, int top, double mx, double my) {
        if (!inside(top, mx, my)) {
            return List.of();
        }
        State s = state(v, System.currentTimeMillis());
        List<Component> out = new ArrayList<>();
        Optional<Control> c = control(top, mx, my);
        if (c.isPresent()) {
            String key = switch (c.get()) {
                case PAUSE -> s.camera.paused() ? "play" : "pause";
                case ZOOM_IN -> "zoom_in";
                case ZOOM_OUT -> "zoom_out";
                case RESET -> "reset";
                case LAYER_DOWN -> "layer_down";
                case LAYER_UP -> "layer_up";
            };
            out.add(Component.translatable("foundry_apparatus.viewer.preview." + key));
            return out;
        }
        if (s.hovered.isEmpty()) {
            return out;
        }
        ViewerExtras.Cell cell = s.hovered.get();
        out.add(cell.state().getBlock().getName());
        v.material(cell.symbol()).ifPresent((MaterialCountView m) -> ViewerExtras.materialTooltip(m).stream().skip(1)
                .forEach(line -> out.add(line.copy().withStyle(ChatFormatting.GRAY))));
        if (RecipeViewers.available()) {
            out.add(Component.translatable("foundry_apparatus.viewer.preview.click_block").withStyle(ChatFormatting.DARK_GRAY));
        }
        return out;
    }
}
