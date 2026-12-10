package betashaders;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Logic of the in-game settings screen (Options > Shader Settings...). The screen itself
 * (BetaShaderSettings, in the game's package) only lays out buttons and forwards clicks here.
 */
public final class SettingsMenu {
    public static final String TITLE = "Beta Shader Patcher Settings";
    public static final String BUTTON = "Shader Settings...";
    /** Button id used on the Options screen (chosen to not clash with the game's ids). */
    public static final int OPTIONS_BUTTON_ID = 7310;

    public static final int WATER = 0, GLSL = 1, QUALITY = 2, RES = 3, INTERVAL = 4, MOBS = 5, CLOUDS = 6,
        PARTICLES = 7, REFLECTIVITY = 8, WAVES = 9, HUNGER = 10;

    private static final float[] RES_STEPS = {0.35f, 0.5f, 0.75f, 1.0f};
    private static final float[] REFLECTIVITY_STEPS = {0.5f, 0.7f, 0.85f, 1.0f};
    private static final float[] WAVE_STEPS = {0f, 0.5f, 1.0f, 1.6f};
    private static final String[] WAVE_NAMES = {"Off", "Calm", "Normal", "Rough"};

    private static Boolean shadersInstalled, hungerInstalled;

    private SettingsMenu() { }

    private static void readBuild() {
        if (shadersInstalled != null) return;
        Properties p = new Properties();
        try {
            InputStream in = SettingsMenu.class.getResourceAsStream("/betashaders/build.properties");
            if (in != null) try { p.load(in); } finally { in.close(); }
        } catch (Exception ignored) { }
        shadersInstalled = !"false".equals(p.getProperty("shaders"));
        hungerInstalled = "true".equals(p.getProperty("hunger"));
    }

    /** Settings shown, in order (two columns). */
    public static int[] items() {
        Config.load();
        readBuild();
        List<Integer> l = new ArrayList<Integer>();
        if (shadersInstalled) {
            int[] s = {WATER, GLSL, QUALITY, RES, INTERVAL, MOBS, CLOUDS, PARTICLES, REFLECTIVITY, WAVES};
            for (int i : s) l.add(i);
        }
        if (hungerInstalled) l.add(HUNGER);
        int[] out = new int[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = l.get(i);
        return out;
    }

    public static String label(int id) {
        switch (id) {
            case WATER: return "Water Reflections: " + onOff(Config.water);
            case GLSL: return Glsl.isAvailable() ? "Shader Pack: " + onOff(Config.glsl) : "Shader Pack: none installed";
            case QUALITY: return "Quality: " + cap(Config.quality);
            case RES: return "Reflection Detail: " + Math.round(Config.reflectionScale * 100) + "%";
            case INTERVAL: return "Reflection FPS: " + (Config.reflectionInterval == 1 ? "Full" : Config.reflectionInterval == 2 ? "Half" : "Third");
            case MOBS: return "Reflect Mobs: " + onOff(Config.reflectEntities);
            case CLOUDS: return "Reflect Clouds: " + onOff(Config.reflectClouds);
            case PARTICLES: return "Reflect Particles: " + onOff(Config.reflectParticles);
            case REFLECTIVITY: return "Reflectivity: " + Math.round(Config.reflectivity * 100) + "%";
            case WAVES: return "Waves: " + WAVE_NAMES[nearest(WAVE_STEPS, Config.waves)];
            case HUNGER: return "Hunger Bar: " + onOff(Config.hunger);
            default: return "?";
        }
    }

    /** Short help line shown under the buttons while one is hovered. */
    public static String tip(int id) {
        switch (id) {
            case WATER: return "Mirror-like water with waves (F7)";
            case GLSL: return Glsl.isAvailable() ? "GLSL shader pack: shadows, god rays, bloom (F8)" : "Put a shader pack in .minecraft/shaders";
            case QUALITY: return "Preset for the reflection settings below (F9)";
            case RES: return "Sharper reflections cost more FPS";
            case INTERVAL: return "Half = reflection redrawn every 2nd frame, about half the cost";
            case MOBS: case CLOUDS: case PARTICLES: return "What shows up in water reflections";
            case REFLECTIVITY: return "How strongly the water mirrors the world";
            case WAVES: return "Wave strength on water";
            case HUNGER: return "Off: food heals you directly, like vanilla beta";
            default: return "";
        }
    }

    public static void click(int id) {
        switch (id) {
            case WATER: Config.water = !Config.water; break;
            case GLSL: if (Glsl.isAvailable()) Config.glsl = !Config.glsl; break;
            case QUALITY:
                Config.applyQuality("fast".equals(Config.quality) ? "balanced" : "balanced".equals(Config.quality) ? "fancy" : "fast");
                Config.clearOverrides();
                break;
            case RES:
                Config.reflectionScale = RES_STEPS[(nearest(RES_STEPS, Config.reflectionScale) + 1) % RES_STEPS.length];
                Config.override("reflectionScale");
                break;
            case INTERVAL:
                Config.reflectionInterval = Config.reflectionInterval % 3 + 1;
                Config.override("reflectionInterval");
                break;
            case MOBS: Config.reflectEntities = !Config.reflectEntities; Config.override("reflectEntities"); break;
            case CLOUDS: Config.reflectClouds = !Config.reflectClouds; Config.override("reflectClouds"); break;
            case PARTICLES: Config.reflectParticles = !Config.reflectParticles; Config.override("reflectParticles"); break;
            case REFLECTIVITY:
                Config.reflectivity = REFLECTIVITY_STEPS[(nearest(REFLECTIVITY_STEPS, Config.reflectivity) + 1) % REFLECTIVITY_STEPS.length];
                break;
            case WAVES: Config.waves = WAVE_STEPS[(nearest(WAVE_STEPS, Config.waves) + 1) % WAVE_STEPS.length]; break;
            case HUNGER: Config.hunger = !Config.hunger; break;
            default: return;
        }
        Config.save();
    }

    private static Method display;

    /** Minecraft.displayGuiScreen(screen), looked up once by its parameter type. */
    public static void display(Object mc, Object screen) {
        try {
            if (display == null) {
                Class<?> screenClass = screen.getClass();
                while (screenClass.getSuperclass() != null && !screenClass.getSuperclass().getName().equals("ub")) {
                    screenClass = screenClass.getSuperclass();
                }
                for (Method m : mc.getClass().getMethods()) {
                    Class<?>[] t = m.getParameterTypes();
                    if (m.getName().equals("a") && t.length == 1 && t[0] == screenClass && m.getReturnType() == void.class) {
                        display = m;
                        break;
                    }
                }
                if (display == null) throw new IllegalStateException("Minecraft.displayGuiScreen not found");
            }
            display.invoke(mc, screen);
        } catch (Exception e) {
            System.out.println("[BetaShaders] could not open screen: " + e);
        }
    }

    private static int nearest(float[] steps, float v) {
        int best = 0;
        for (int i = 1; i < steps.length; i++) if (Math.abs(steps[i] - v) < Math.abs(steps[best] - v)) best = i;
        return best;
    }

    private static String onOff(boolean b) {
        return b ? "ON" : "OFF";
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
