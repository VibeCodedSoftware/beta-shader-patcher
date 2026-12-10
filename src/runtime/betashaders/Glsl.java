package betashaders;

import java.io.File;
import java.io.InputStream;
import java.util.Properties;

import net.mine_diver.glsl.Shaders;
import net.mine_diver.glsl.util.TessellatorShaders;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.PixelFormat;

/**
 * Bridge to the GLSL Shaders mod (daxnitro's shaders, Beta port by mine_diver, CC0).
 * Every call that used to be a Fabric mixin goes through here so it can be
 * switched off at runtime (reflection pass, F8 toggle, crash fallback).
 */
public final class Glsl {
    /** True while GLSL hooks should forward to the Shaders mod (main pass, enabled, working). */
    public static boolean ACTIVE;

    private static int available = -1;   // -1 unknown, 0 no, 1 yes
    private static boolean failed;

    private Glsl() { }

    static boolean shouldRun() {
        return Config.glsl && !failed && isAvailable();
    }

    static boolean isAvailable() {
        if (available < 0) {
            available = 0;
            if (!patchedCompatible()) {
                System.out.println("[BetaShaders] GLSL shaders disabled: the patcher found this pack incompatible with them");
            } else if (!new File("shaders").isDirectory()) {
                System.out.println("[BetaShaders] GLSL shaders disabled: no 'shaders' folder in " + new File(".").getAbsolutePath());
            } else {
                try {
                    Class.forName("net.mine_diver.glsl.Shaders");
                    available = 1;
                } catch (Throwable t) {
                    System.out.println("[BetaShaders] GLSL shaders disabled: " + t);
                }
            }
        }
        return available == 1;
    }

    private static boolean patchedCompatible() {
        try {
            InputStream in = Glsl.class.getResourceAsStream("/betashaders/build.properties");
            if (in == null) return true;
            try {
                Properties p = new Properties();
                p.load(in);
                return !"false".equals(p.getProperty("glslCompatible"));
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return true;
        }
    }

    static void fail(String why, Throwable t) {
        failed = true;
        ACTIVE = false;
        System.out.println("[BetaShaders] " + why + ": " + t);
        t.printStackTrace(System.out);
    }

    /** Called instead of Display.create() during startup. Returns true if the display was created here. */
    static boolean createDisplay() {
        Config.load();
        if (!Config.glsl || !isAvailable()) return false;
        try {
            Display.create(new PixelFormat().withDepthBits(24));
            return true;
        } catch (Throwable t) {
            System.out.println("[BetaShaders] 24-bit depth buffer unavailable, using default display: " + t);
            return false;
        }
    }

    static void beginRender(Object mc, float pt, long finishNanos) { Shaders.beginRender((Minecraft) mc, pt, finishNanos); }
    static void endRender() { Shaders.endRender(); }

    static void setClearColor(float[] fog) {
        if (fog != null) Shaders.setClearColor(fog[0], fog[1], fog[2]);
    }

    static void setCamera(float pt) { Shaders.setCamera(pt); }
    static void beginTerrain() { Shaders.beginTerrain(); }
    static void endTerrain() { Shaders.endTerrain(); }
    static void beginWater() { Shaders.beginWater(); }
    static void endWater() { Shaders.endWater(); }
    static void beginWeather() { Shaders.beginWeather(); }
    static void endWeather() { Shaders.endWeather(); }
    static void beginHand() { Shaders.beginHand(); }
    static void endHand() { Shaders.endHand(); }
    static void setCelestialPosition() { Shaders.setCelestialPosition(); }

    static void glEnable(int cap) { Shaders.glEnableWrapper(cap); }
    static void glDisable(int cap) { Shaders.glDisableWrapper(cap); }

    static void setEntity(Object tessellator, int id) {
        if (Shaders.entityAttrib >= 0 && tessellator instanceof TessellatorShaders) {
            ((TessellatorShaders) tessellator).setEntity(id);
        }
    }

    /** Whether the GL hooks in the Tessellator should feed GLSL vertex attributes. */
    public static boolean tessellatorActive() {
        return ACTIVE && Shaders.entityAttrib >= 0;
    }
}
