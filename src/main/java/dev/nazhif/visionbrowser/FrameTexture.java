package dev.nazhif.visionbrowser;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicReference;

/** A texture that is fed with decoded frames from any thread and uploaded on the render thread. */
final class FrameTexture {
    private record Frame(NativeImage image, int w, int h) { }

    private final String name;
    private final AtomicReference<Frame> pending = new AtomicReference<>();
    private Identifier texture;
    private int counter;
    private volatile int width, height;

    FrameTexture(String name) { this.name = name; }

    int width() { return width; }
    int height() { return height; }

    /** any thread */
    void push(BufferedImage bi) {
        int w = bi.getWidth(), h = bi.getHeight();
        int[] px = bi.getRGB(0, 0, w, h, null, 0, w);
        NativeImage ni = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = px[y * w + x];
                int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
                ni.setPixelABGR(x, y, 0xFF000000 | (b << 16) | (g << 8) | r);
            }
        }
        width = w;
        height = h;
        Frame old = pending.getAndSet(new Frame(ni, w, h));
        if (old != null) old.image().close();
    }

    /** render thread: uploads the newest frame and returns the texture (null before the first frame) */
    Identifier pump() {
        Frame f = pending.getAndSet(null);
        if (f != null) {
            Minecraft mc = Minecraft.getInstance();
            Identifier id = Identifier.fromNamespaceAndPath("visionbrowser", name + "_" + (++counter));
            mc.getTextureManager().register(id, new DynamicTexture(() -> "Vision " + name, f.image()));
            Identifier old = texture;
            texture = id;
            if (old != null) mc.getTextureManager().release(old);
        }
        return texture;
    }
}
