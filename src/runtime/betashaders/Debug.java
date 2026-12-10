package betashaders;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;

import javax.imageio.ImageIO;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/**
 * Diagnostics: frame-time averaging and on-request screenshots of the rendered world.
 * Used by the automated test harness; idle (one volatile read per frame) otherwise.
 */
public final class Debug {
    /** Set to a file name to save the next rendered world frame to .minecraft/screenshots/. */
    public static volatile String shotRequest;
    /** Average milliseconds per frame over the last 120 frames. */
    public static volatile double avgFrameMs;
    /** Test harness: runs once on the render thread at the end of the next world frame. */
    public static volatile Runnable runOnRender;

    private static long last;
    private static double acc;
    private static int n;

    private Debug() { }

    static void frame(GameRenderer r) {
        long now = System.nanoTime();
        if (last != 0) {
            acc += (now - last) / 1e6;
            if (++n == 120) {
                avgFrameMs = acc / n;
                acc = 0;
                n = 0;
            }
        }
        last = now;
        Runnable run = runOnRender;
        if (run != null) {
            runOnRender = null;
            run.run();
        }
        String shot = shotRequest;
        if (shot != null && !shot.startsWith("hud_")) {
            shotRequest = null;
            if (shot.startsWith("front_")) GL11.glReadBuffer(GL11.GL_FRONT);   // last shown frame, menus included
            save(r.bs$width(), r.bs$height(), shot);
            if (shot.startsWith("front_")) GL11.glReadBuffer(GL11.GL_BACK);
        }
    }

    /** After the HUD is drawn: takes screenshot requests named "hud_..." (world + HUD). */
    static void afterHud() {
        String shot = shotRequest;
        if (shot == null || !shot.startsWith("hud_")) return;
        shotRequest = null;
        java.nio.IntBuffer vp = BufferUtils.createIntBuffer(16);
        GL11.glGetInteger(GL11.GL_VIEWPORT, vp);
        save(vp.get(2), vp.get(3), shot);
    }

    private static void save(int w, int h, String name) {
        try {
            ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 3);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glReadPixels(0, 0, w, h, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, buf);
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int i = ((h - 1 - y) * w + x) * 3;
                    img.setRGB(x, y, ((buf.get(i) & 255) << 16) | ((buf.get(i + 1) & 255) << 8) | (buf.get(i + 2) & 255));
                }
            }
            File dir = new File("screenshots");
            dir.mkdirs();
            File f = new File(dir, name + ".png");
            ImageIO.write(img, "png", f);
            System.out.println("[BetaShaders] saved " + f.getAbsolutePath() + " (avg frame " + String.format("%.2f", avgFrameMs) + " ms)");
        } catch (Throwable t) {
            System.out.println("[BetaShaders] screenshot failed: " + t);
        }
    }
}
