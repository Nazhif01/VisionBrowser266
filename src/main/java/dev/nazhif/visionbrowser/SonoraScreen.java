package dev.nazhif.visionbrowser;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Mirrors the Sonora music app inside Minecraft and forwards mouse / keyboard to it. */
public final class SonoraScreen extends Screen {
    private static final int BAR = 26;
    private final Screen parent;
    private int px, py, pw, ph;       // picture rectangle
    private int pressed = -1;

    public SonoraScreen(Screen parent) {
        super(Component.literal("Sonora"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        minecraft.mouseHandler.releaseMouse();
        SonoraRemote.start();
        VisionSettings.systemMedia = true;
        VisionSettings.systemMediaApp = "sonora";
        SystemMedia.ensureState();
    }

    private void layout() {
        int tw = SonoraRemote.TEX.width(), th = SonoraRemote.TEX.height();
        int availW = width - 24, availH = height - 24 - BAR;
        if (tw <= 0 || th <= 0) { pw = availW; ph = availH; }
        else {
            double s = Math.min((double) availW / tw, (double) availH / th);
            pw = (int) (tw * s);
            ph = (int) (th * s);
        }
        px = (width - pw) / 2;
        py = (height - ph - BAR) / 2 + BAR;
    }

    private boolean inside(double x, double y) { return x >= px && x < px + pw && y >= py && y < py + ph; }
    private double nx(double x) { return Math.max(0, Math.min(1, (x - px) / Math.max(1, pw))); }
    private double ny(double y) { return Math.max(0, Math.min(1, (y - py) / Math.max(1, ph))); }
    private int btn(int b) { return b == 0 ? 1 : b == 1 ? 3 : 2; }   // GLFW -> Win32 order used by the helper

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0xE60B0B10);
        layout();
        int top = py - BAR;
        g.fill(px - 6, top - 6, px + pw + 6, py + ph + 6, 0xFF16161E);
        g.fill(px, top + 2, px + pw, top + BAR - 4, 0xFF1E1E2A);
        g.text(font, "Sonora", px + 8, top + 7, 0xFFFFFFFF, false);
        String st = SonoraRemote.status();
        g.text(font, st, px + pw - 36 - font.width(st), top + 7, SonoraRemote.connected() ? 0xFF7CE3A1 : 0xFFE0B060, false);
        boolean hx = mouseX >= px + pw - 24 && mouseX < px + pw - 4 && mouseY >= top + 3 && mouseY < top + BAR - 5;
        g.fill(px + pw - 24, top + 3, px + pw - 4, top + BAR - 5, hx ? 0xFFE5484D : 0xFF2A2A38);
        g.text(font, "x", px + pw - 16, top + 7, 0xFFFFFFFF, false);
        Identifier tex = SonoraRemote.TEX.pump();
        if (tex != null) {
            int tw = SonoraRemote.TEX.width(), th = SonoraRemote.TEX.height();
            g.blit(RenderPipelines.GUI_TEXTURED, tex, px, py, 0f, 0f, pw, ph, tw, th, tw, th, 0xFFFFFFFF);
        } else {
            g.fill(px, py, px + pw, py + ph, 0xFF0F0F14);
            g.centeredText(font, "Waiting for Sonora window...", width / 2, height / 2, 0xFFB0B0C0);
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean dbl) {
        double x = event.x(), y = event.y();
        int top = py - BAR;
        if (x >= px + pw - 24 && x < px + pw - 4 && y >= top + 3 && y < top + BAR - 5) { onClose(); return true; }
        if (inside(x, y)) {
            pressed = event.button();
            SonoraRemote.move(nx(x), ny(y));
            SonoraRemote.down(nx(x), ny(y), btn(event.button()));
            return true;
        }
        return super.mouseClicked(event, dbl);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (pressed != -1) {
            SonoraRemote.up(nx(event.x()), ny(event.y()), btn(pressed));
            pressed = -1;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void mouseMoved(double x, double y) {
        if (inside(x, y)) SonoraRemote.move(nx(x), ny(y));
        super.mouseMoved(x, y);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (pressed != -1) { SonoraRemote.move(nx(event.x()), ny(event.y())); return true; }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        if (inside(x, y)) { SonoraRemote.wheel(nx(x), ny(y), v > 0 ? 1 : -1); return true; }
        return super.mouseScrolled(x, y, h, v);
    }

    private static int vk(int glfw) {
        return switch (glfw) {
            case 259 -> 8; case 258 -> 9; case 257, 335 -> 13; case 261 -> 46;
            case 262 -> 39; case 263 -> 37; case 264 -> 40; case 265 -> 38;
            case 266 -> 33; case 267 -> 34; case 268 -> 36; case 269 -> 35;
            case 32 -> 32;
            default -> (glfw >= 48 && glfw <= 57) || (glfw >= 65 && glfw <= 90) ? glfw : 0;
        };
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE) { onClose(); return true; }
        int v = vk(event.key());
        if (v != 0) SonoraRemote.key(v, true);
        return true;
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        int v = vk(event.key());
        if (v != 0) SonoraRemote.key(v, false);
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (event.codepoint() != 0) SonoraRemote.typed(event.codepoint());
        return true;
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
