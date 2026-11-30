package dev.nazhif.visionbrowser;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Full-screen modern settings (key K): sidebar categories, page chips, scrollable cards with switches and sliders. */
public final class SettingsScreen extends Screen {
    private static final int SIDE = 118, ROW = 28, SROW = 38, GAP = 5;
    private static int tab = 0, scroll = 0;
    private static int[] pageOf = new int[ChatPanel.TABS.size()];

    private record Rect(int x, int y, int w, int h) {
        boolean has(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }
    private record Row(ChatPanel.Entry e, Rect r) { }

    private final Screen parent;
    private int px, py, pw, ph;
    private final List<Row> rows = new ArrayList<>();
    private final List<Rect> tabRects = new ArrayList<>();
    private final List<Rect> pageRects = new ArrayList<>();
    private Rect resetRect;
    private Row drag;
    private int contentTop, contentBottom, totalHeight;
    private long resetUntil;

    public SettingsScreen(Screen parent) {
        super(Component.literal("VisionBrowser Settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        minecraft.mouseHandler.releaseMouse();
        if (pageOf.length != ChatPanel.TABS.size()) pageOf = new int[ChatPanel.TABS.size()];
    }

    private ChatPanel.Page page() {
        ChatPanel.Tab t = ChatPanel.TABS.get(tab);
        return t.pages().get(Math.min(pageOf[tab], t.pages().size() - 1));
    }

    private void layout() {
        pw = Math.min(width - 30, 640);
        ph = Math.min(height - 30, 400);
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        tabRects.clear(); pageRects.clear(); rows.clear();
        for (int i = 0; i < ChatPanel.TABS.size(); i++) tabRects.add(new Rect(px + 10, py + 46 + i * 26, SIDE - 20, 22));
        resetRect = new Rect(px + 10, py + ph - 32, SIDE - 20, 22);
        int cx = px + SIDE + 8;
        int x = cx;
        ChatPanel.Tab t = ChatPanel.TABS.get(tab);
        for (int i = 0; i < t.pages().size(); i++) {
            int w = font.width(t.pages().get(i).name()) + 20;
            pageRects.add(new Rect(x, py + 14, w, 20));
            x += w + 5;
        }
        contentTop = py + 46;
        contentBottom = py + ph - 12;
        int y = contentTop - scroll;
        int rw = pw - SIDE - 24;
        for (ChatPanel.Entry e : page().entries()) {
            int h = e instanceof ChatPanel.Header ? 18 : e instanceof ChatPanel.Slider ? SROW : ROW;
            rows.add(new Row(e, new Rect(cx, y, rw, h)));
            y += h + GAP;
        }
        totalHeight = y + scroll - contentTop;
        int max = Math.max(0, totalHeight - (contentBottom - contentTop));
        scroll = Math.max(0, Math.min(max, scroll));
    }

    private boolean visible(Rect r) { return r.y >= contentTop - 1 && r.y + r.h <= contentBottom + 1; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float pt) {
        layout();
        int accent = IslandArt.accent() & 0xFFFFFF;
        g.fill(0, 0, width, height, 0xB0050509);
        DynamicIsland.roundedRect(g, px, py, pw, ph, 14, 0xF00E0E16);
        DynamicIsland.roundedRect(g, px + 4, py + 4, SIDE - 4, ph - 8, 11, 0xFF14141E);
        g.text(font, "VisionBrowser", px + 12, py + 14, 0xFFFFFFFF, false);
        g.text(font, "Settings  [K]", px + 12, py + 26, 0xFF7E86A0, false);
        for (int i = 0; i < tabRects.size(); i++) {
            Rect r = tabRects.get(i);
            boolean on = i == tab, hot = r.has(mx, my);
            if (on) DynamicIsland.roundedRect(g, r.x, r.y, r.w, r.h, 8, 0xFF000000 | accent);
            else if (hot) DynamicIsland.roundedRect(g, r.x, r.y, r.w, r.h, 8, 0x26FFFFFF);
            g.text(font, ChatPanel.TABS.get(i).name(), r.x + 9, r.y + 7, on ? 0xFF101018 : 0xFFD6DAE8, false);
        }
        boolean armed = System.currentTimeMillis() < resetUntil;
        DynamicIsland.roundedRect(g, resetRect.x, resetRect.y, resetRect.w, resetRect.h, 8, armed ? 0xFFD94848 : (resetRect.has(mx, my) ? 0x40FF6060 : 0x22FFFFFF));
        String rl = armed ? "Click to confirm" : "Reset all";
        g.text(font, rl, resetRect.x + (resetRect.w - font.width(rl)) / 2, resetRect.y + 7, 0xFFFFFFFF, false);

        ChatPanel.Tab t = ChatPanel.TABS.get(tab);
        for (int i = 0; i < pageRects.size(); i++) {
            Rect r = pageRects.get(i);
            boolean on = i == Math.min(pageOf[tab], t.pages().size() - 1), hot = r.has(mx, my);
            DynamicIsland.roundedRect(g, r.x, r.y, r.w, r.h, 10, on ? (0xE0000000 | accent) : hot ? 0x40FFFFFF : 0x1EFFFFFF);
            g.text(font, t.pages().get(i).name(), r.x + 10, r.y + 6, on ? 0xFF101018 : 0xFFD6DAE8, false);
        }
        g.text(font, "ESC / K to close", px + pw - 12 - font.width("ESC / K to close"), py + 20, 0xFF6C7490, false);

        for (Row row : rows) {
            if (!visible(row.r)) continue;
            draw(g, row, mx, my, accent);
        }
        if (totalHeight > contentBottom - contentTop) {
            int trackH = contentBottom - contentTop;
            int barH = Math.max(18, trackH * trackH / totalHeight);
            int max = totalHeight - trackH;
            int by = contentTop + (max == 0 ? 0 : (trackH - barH) * scroll / max);
            DynamicIsland.roundedRect(g, px + pw - 8, by, 3, barH, 1, 0x66FFFFFF);
        }
        String status = switch (tab) {
            case 0 -> SonoraRemote.status();
            default -> "";
        };
        if (!status.isEmpty()) g.text(font, DynamicIsland.ellipsize(font, "Sonora: " + status, pw - SIDE - 40), px + SIDE + 10, py + ph - 10, 0xFF7E86A0, false);
        super.extractRenderState(g, mx, my, pt);
    }

    private void draw(GuiGraphicsExtractor g, Row row, int mx, int my, int accent) {
        Rect r = row.r;
        Font f = font;
        ChatPanel.Entry e = row.e;
        if (e instanceof ChatPanel.Header h) {
            g.text(f, h.label().toUpperCase(), r.x + 2, r.y + 8, 0xFF8E9AC0, false);
            return;
        }
        boolean hot = r.has(mx, my);
        DynamicIsland.roundedRect(g, r.x, r.y, r.w, r.h, 9, hot ? 0x26FFFFFF : 0x16FFFFFF);
        if (e instanceof ChatPanel.Toggle t) {
            g.text(f, t.label(), r.x + 12, r.y + (r.h - 8) / 2, 0xFFE4E7F2, false);
            boolean on = t.get().getAsBoolean();
            int sx = r.x + r.w - 40, sy = r.y + (r.h - 14) / 2;
            DynamicIsland.roundedRect(g, sx, sy, 28, 14, 7, on ? (0xFF000000 | accent) : 0xFF3A3F52);
            int kx = on ? sx + 15 : sx + 1;
            DynamicIsland.roundedRect(g, kx, sy + 1, 12, 12, 6, 0xFFFFFFFF);
        } else if (e instanceof ChatPanel.Slider s) {
            float v = s.get().get();
            float tt = Math.max(0f, Math.min(1f, (v - s.min()) / (s.max() - s.min())));
            String val = s.fmt().apply(v);
            g.text(f, s.label(), r.x + 12, r.y + 7, 0xFFE4E7F2, false);
            g.text(f, val, r.x + r.w - 12 - f.width(val), r.y + 7, 0xFFFFFFFF, false);
            int tx = r.x + 12, tw = r.w - 24, ty = r.y + 25;
            DynamicIsland.roundedRect(g, tx, ty, tw, 4, 2, 0xFF2E3243);
            int fw = Math.round(tw * tt);
            if (fw > 0) DynamicIsland.roundedRect(g, tx, ty, Math.max(4, fw), 4, 2, 0xFF000000 | accent);
            int kr = (hot || drag == row) ? 6 : 5;
            DynamicIsland.roundedRect(g, tx + fw - kr, ty + 2 - kr, kr * 2, kr * 2, kr, 0xFFFFFFFF);
        } else if (e instanceof ChatPanel.Cycle c) {
            g.text(f, c.label(), r.x + 12, r.y + (r.h - 8) / 2, 0xFFE4E7F2, false);
            String val = c.value().get();
            int vw = Math.max(110, f.width(val) + 30);
            int bx = r.x + r.w - 10 - vw;
            DynamicIsland.roundedRect(g, bx, r.y + 4, vw, r.h - 8, 8, 0x2AFFFFFF);
            g.text(f, "<", bx + 7, r.y + (r.h - 8) / 2, 0xFFB8C0DC, false);
            g.text(f, ">", bx + vw - 13, r.y + (r.h - 8) / 2, 0xFFB8C0DC, false);
            g.text(f, val, bx + (vw - f.width(val)) / 2, r.y + (r.h - 8) / 2, 0xFFFFFFFF, false);
        } else if (e instanceof ChatPanel.Action a) {
            DynamicIsland.roundedRect(g, r.x, r.y, r.w, r.h, 9, hot ? (0xC0000000 | accent) : (0x60000000 | accent));
            g.text(f, a.label(), r.x + (r.w - f.width(a.label())) / 2, r.y + (r.h - 8) / 2, 0xFFFFFFFF, false);
        }
    }

    private void setSlider(Row row, double mx) {
        ChatPanel.Slider s = (ChatPanel.Slider) row.e;
        int tx = row.r.x + 12, tw = row.r.w - 24;
        float t = VisionSettings.clamp((float) ((mx - tx) / tw), 0f, 1f);
        s.set().set(s.min() + t * (s.max() - s.min()));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean dbl) {
        double mx = event.x(), my = event.y();
        for (int i = 0; i < tabRects.size(); i++) if (tabRects.get(i).has(mx, my)) { tab = i; scroll = 0; return true; }
        for (int i = 0; i < pageRects.size(); i++) if (pageRects.get(i).has(mx, my)) { pageOf[tab] = i; scroll = 0; return true; }
        if (resetRect.has(mx, my)) {
            long now = System.currentTimeMillis();
            if (now < resetUntil) { resetUntil = 0; ChatPanel.resetAll(); } else resetUntil = now + 3000;
            return true;
        }
        for (Row row : rows) {
            if (!visible(row.r) || !row.r.has(mx, my)) continue;
            ChatPanel.Entry e = row.e;
            if (e instanceof ChatPanel.Toggle t) t.flip().run();
            else if (e instanceof ChatPanel.Action a) a.run().run();
            else if (e instanceof ChatPanel.Cycle c) c.step().accept(mx < row.r.x + row.r.w - 10 - 55 ? -1 : (mx > row.r.x + row.r.w - 65 ? 1 : 1));
            else if (e instanceof ChatPanel.Slider) { drag = row; setSlider(row, mx); }
            return true;
        }
        return super.mouseClicked(event, dbl);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (drag != null) { setSlider(drag, event.x()); return true; }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (drag != null) {
            ChatPanel.Slider s = (ChatPanel.Slider) drag.e;
            drag = null;
            VisionSettings.save();
            if (s.commit() != null) s.commit().run();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        scroll -= (int) (v * 24);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE || event.key() == InputConstants.KEY_K) { onClose(); return true; }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
