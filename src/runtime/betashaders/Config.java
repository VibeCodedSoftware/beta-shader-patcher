package betashaders;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;

import org.lwjgl.input.Keyboard;

/**
 * Settings in .minecraft/betashaders.properties (created on first launch).
 *
 * Hotkeys: F7 water reflections on/off, F8 GLSL shaders on/off,
 * F9 cycle reflection quality (fast / balanced / fancy).
 */
public final class Config {
    public static final File FILE = new File("betashaders.properties");

    public static boolean water = true;
    public static boolean glsl = true;
    /** Hunger bar (when the hunger module is installed). */
    public static boolean hunger = true;
    public static String quality = "balanced";

    /** Reflection resolution relative to the window (0.25 - 1.0). */
    public static float reflectionScale;
    /** Render the reflection every N frames and reuse it in between (1 = every frame). */
    public static int reflectionInterval;
    public static boolean reflectEntities;
    public static boolean reflectParticles;
    public static boolean reflectClouds;

    /** How far (blocks) to look around the camera for a water surface to mirror. */
    public static int scanRadius = 24;
    /** 0..1, how mirror-like the water is. */
    public static float reflectivity = 0.85f;
    /** 0..2, wave distortion strength. */
    public static float waves = 1.0f;

    public static int keyWater = Keyboard.KEY_F7;
    public static int keyGlsl = Keyboard.KEY_F8;
    public static int keyQuality = Keyboard.KEY_F9;

    private static final Set<String> overridden = new HashSet<String>();
    private static boolean loaded;
    private static boolean wasWater, wasGlsl, wasQuality;

    private Config() { }

    public static void load() {
        if (loaded) return;
        loaded = true;
        Properties p = new Properties();
        if (FILE.isFile()) {
            try {
                InputStream in = new FileInputStream(FILE);
                try { p.load(in); } finally { in.close(); }
            } catch (Exception e) {
                System.out.println("[BetaShaders] could not read " + FILE + ": " + e);
            }
        }
        water = bool(p, "water", true);
        glsl = bool(p, "glsl", true);
        hunger = bool(p, "hunger", true);
        applyQuality(p.getProperty("quality", "balanced").trim());
        for (String k : new String[] {"reflectionScale", "reflectionInterval", "reflectEntities", "reflectParticles", "reflectClouds"}) {
            if (p.getProperty(k) != null) overridden.add(k);
        }
        reflectionScale = clamp(num(p, "reflectionScale", reflectionScale), 0.25f, 1.0f);
        reflectionInterval = Math.max(1, Math.min(4, (int) num(p, "reflectionInterval", reflectionInterval)));
        reflectEntities = bool(p, "reflectEntities", reflectEntities);
        reflectParticles = bool(p, "reflectParticles", reflectParticles);
        reflectClouds = bool(p, "reflectClouds", reflectClouds);
        scanRadius = Math.max(4, Math.min(64, (int) num(p, "scanRadius", scanRadius)));
        reflectivity = clamp(num(p, "reflectivity", reflectivity), 0f, 1f);
        waves = clamp(num(p, "waves", waves), 0f, 2f);
        keyWater = key(p, "keyWater", keyWater);
        keyGlsl = key(p, "keyGlsl", keyGlsl);
        keyQuality = key(p, "keyQuality", keyQuality);
        if (!FILE.isFile()) save();
    }

    static void applyQuality(String q) {
        if ("fast".equalsIgnoreCase(q)) {
            quality = "fast";
            reflectionScale = 0.35f; reflectionInterval = 2;
            reflectEntities = false; reflectParticles = false; reflectClouds = false;
        } else if ("fancy".equalsIgnoreCase(q)) {
            quality = "fancy";
            reflectionScale = 1.0f; reflectionInterval = 1;
            reflectEntities = true; reflectParticles = true; reflectClouds = true;
        } else {
            quality = "balanced";
            reflectionScale = 0.5f; reflectionInterval = 1;
            reflectEntities = true; reflectParticles = false; reflectClouds = true;
        }
    }

    static void pollKeys() {
        if (!Hooks.displayActive()) return;
        boolean w = Keyboard.isKeyDown(keyWater);
        boolean g = Keyboard.isKeyDown(keyGlsl);
        boolean q = Keyboard.isKeyDown(keyQuality);
        if (w && !wasWater) {
            water = !water;
            System.out.println("[BetaShaders] water reflections " + (water ? "ON" : "OFF"));
            save();
        }
        if (g && !wasGlsl) {
            glsl = !glsl;
            System.out.println("[BetaShaders] GLSL shaders " + (glsl ? "ON" : "OFF"));
            save();
        }
        if (q && !wasQuality) {
            applyQuality("fast".equals(quality) ? "balanced" : "balanced".equals(quality) ? "fancy" : "fast");
            overridden.clear();
            System.out.println("[BetaShaders] reflection quality: " + quality);
            save();
        }
        wasWater = w;
        wasGlsl = g;
        wasQuality = q;
    }

    static void save() {
        try {
            Writer out = new OutputStreamWriter(new FileOutputStream(FILE), "UTF-8");
            try {
                out.write("# Beta Shader Patcher settings. Delete this file to restore defaults.\n");
                out.write("# Hotkeys in game: F7 water on/off, F8 GLSL shaders on/off, F9 reflection quality.\n\n");
                out.write("# Planar water reflections\nwater=" + water + "\n");
                out.write("# GLSL shader pack from the 'shaders' folder (SEUS etc.). Heavy on old GPUs.\nglsl=" + glsl + "\n");
                out.write("# Hunger bar (if installed). Off = food heals directly, like vanilla beta.\nhunger=" + hunger + "\n\n");
                out.write("# Preset: fast | balanced | fancy (F9 cycles it).\nquality=" + quality + "\n");
                out.write("# Remove the '#' in front of a line below to override the preset.\n");
                out.write("# Reflection resolution as a fraction of the window (0.25 - 1.0). Biggest FPS knob.\n" + o("reflectionScale") + "reflectionScale=" + reflectionScale + "\n");
                out.write("# Re-render the reflection every N frames (1-4). 2 roughly halves the cost.\n" + o("reflectionInterval") + "reflectionInterval=" + reflectionInterval + "\n");
                out.write(o("reflectEntities") + "reflectEntities=" + reflectEntities + "\n");
                out.write(o("reflectParticles") + "reflectParticles=" + reflectParticles + "\n");
                out.write(o("reflectClouds") + "reflectClouds=" + reflectClouds + "\n\n");
                out.write("# Blocks around you searched for a water surface. No water found = no extra cost.\nscanRadius=" + scanRadius + "\n");
                out.write("# Look\nreflectivity=" + reflectivity + "\nwaves=" + waves + "\n\n");
                out.write("# LWJGL key codes (F7=65, F8=66, F9=67)\n");
                out.write("keyWater=" + keyWater + "\nkeyGlsl=" + keyGlsl + "\nkeyQuality=" + keyQuality + "\n");
            } finally {
                out.close();
            }
        } catch (Exception e) {
            System.out.println("[BetaShaders] could not write " + FILE + ": " + e);
        }
    }

    /** Marks a preset value as set by the user (written uncommented). */
    static void override(String k) {
        overridden.add(k);
    }

    static void clearOverrides() {
        overridden.clear();
    }

    private static String o(String k) {
        return overridden.contains(k) ? "" : "#";
    }

    private static boolean bool(Properties p, String k, boolean d) {
        String v = p.getProperty(k);
        return v == null ? d : "true".equalsIgnoreCase(v.trim());
    }

    private static float num(Properties p, String k, float d) {
        String v = p.getProperty(k);
        if (v == null) return d;
        try { return Float.parseFloat(v.trim()); } catch (NumberFormatException e) { return d; }
    }

    private static int key(Properties p, String k, int d) {
        return (int) num(p, k, d);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }
}
