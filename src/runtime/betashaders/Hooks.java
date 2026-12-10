package betashaders;

import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;

/**
 * Entry points called from the bytecode the patcher injects into the game.
 *
 * Call-site hooks use a pre/post pair: {@link #pre(int, int)} runs before the
 * original call and may veto it, {@link #post(int, int)} runs after it.
 * The int argument is hook specific (the render pass for terrain calls,
 * the block id for chunk building, otherwise 0).
 */
public final class Hooks {
    public static final int CAMERA = 1;     // EntityRenderer.setupCameraTransform(FI)V
    public static final int SORT = 2;       // RenderGlobal.sortAndRender(EntityLiving, pass, partial)
    public static final int LISTS = 3;      // RenderGlobal.renderAllRenderLists(pass, partial)
    public static final int RAIN = 4;       // EntityRenderer.renderRainSnow
    public static final int HAND = 5;       // EntityRenderer.renderHand
    public static final int UPDATE = 6;     // RenderGlobal.updateRenderers (chunk rebuilds)
    public static final int ENTITIES = 7;   // RenderGlobal.renderEntities
    public static final int PARTICLES = 8;  // EffectRenderer.renderParticles / renderLitParticles
    public static final int OUTLINE = 9;    // block selection box, block breaking, chunk borders
    public static final int CLOUDS = 10;    // RenderGlobal.renderClouds
    public static final int STARS = 11;     // World.getStarBrightness inside renderSky
    public static final int DISPLAY = 12;   // Display.create() inside Minecraft.startGame
    public static final int BLOCK = 13;     // RenderBlocks.renderBlockByRenderType inside WorldRenderer.updateRenderer

    /** True while the mirrored reflection pass is being rendered. */
    public static boolean reflecting;

    static GameRenderer renderer;
    static float partialTicks;
    static Object tessellator;
    private static int depth;
    private static boolean loggedStart;

    private Hooks() { }

    /** Replaces EntityRenderer.renderWorld(float, long). */
    public static void renderWorld(GameRenderer r, float pt, long finishNanos) {
        if (depth > 0) {
            // Nested call, e.g. the GLSL shadow pass re-entering renderWorld.
            r.bs$renderWorld(pt, finishNanos);
            return;
        }
        depth++;
        try {
            if (!loggedStart) {
                loggedStart = true;
                Config.load();
                System.out.println("[BetaShaders] runtime active (water=" + Config.water + ", glsl=" + Config.glsl + ")");
            }
            renderer = r;
            partialTicks = pt;
            Config.pollKeys();

            if (Water.prepare(r, pt)) {
                reflecting = true;
                Glsl.ACTIVE = false;
                boolean ok = false;
                try {
                    Water.beginReflection(r);
                    r.bs$renderWorld(pt, finishNanos);
                    ok = true;
                } catch (Throwable t) {
                    Water.fail("reflection pass crashed", t);
                } finally {
                    reflecting = false;
                    Water.endReflection(r, ok);
                }
            }

            Glsl.ACTIVE = Glsl.shouldRun();
            try {
                r.bs$renderWorld(pt, finishNanos);
            } catch (RuntimeException e) {
                if (!Glsl.ACTIVE) throw e;
                Glsl.fail("GLSL shaders crashed, turning them off", e);
            } catch (LinkageError e) {
                if (!Glsl.ACTIVE) throw e;
                Glsl.fail("GLSL shaders are not compatible with this pack, turning them off", e);
            }
            Debug.frame(r);
        } catch (RuntimeException e) {
            logCrash(e);
            throw e;
        } catch (Error e) {
            logCrash(e);
            throw e;
        } finally {
            depth--;
        }
    }

    private static void logCrash(Throwable t) {
        System.out.println("[BetaShaders] exception while rendering the world (reflecting=" + reflecting + ", glsl=" + Glsl.ACTIVE + "):");
        t.printStackTrace(System.out);
    }

    /** Injected at the head of the original renderWorld. */
    public static void worldHead(GameRenderer r, float pt, long finishNanos) {
        if (Glsl.ACTIVE) Glsl.beginRender(r.bs$mc(), pt, finishNanos);
    }

    /** Injected before every return of the original renderWorld. */
    public static void worldReturn() {
        if (Glsl.ACTIVE) Glsl.endRender();
    }

    public static boolean pre(int id, int arg) {
        switch (id) {
            case CAMERA:
                if (Glsl.ACTIVE && renderer != null) Glsl.setClearColor(renderer.bs$fog());
                return true;
            case SORT:
                if (reflecting && arg == 1) return false;           // never reflect the water itself
                if (Glsl.ACTIVE) {
                    if (arg == 0) Glsl.beginTerrain();
                    else if (arg == 1) Glsl.beginWater();
                }
                if (arg == 1) Water.beginWater();
                return true;
            case LISTS:
                if (reflecting && arg == 1) return false;
                if (Glsl.ACTIVE) Glsl.beginWater();
                if (arg == 1) Water.beginWater();
                return true;
            case RAIN:
                if (reflecting) return false;
                if (Glsl.ACTIVE) Glsl.beginWeather();
                return true;
            case HAND:
                if (reflecting) return false;
                if (Glsl.ACTIVE) Glsl.beginHand();
                return true;
            case UPDATE:
                return !reflecting;                                // chunk rebuilds only once per frame
            case ENTITIES:
                return !reflecting || Config.reflectEntities;
            case PARTICLES:
                return !reflecting || Config.reflectParticles;
            case OUTLINE:
                return !reflecting;
            case CLOUDS:
                return !reflecting || Config.reflectClouds;
            case DISPLAY:
                return !Glsl.createDisplay();
            case BLOCK:
                if (Glsl.ACTIVE) Glsl.setEntity(tessellator, arg);
                return true;
            default:
                return true;
        }
    }

    public static void post(int id, int arg) {
        switch (id) {
            case CAMERA:
                if (Glsl.ACTIVE) Glsl.setCamera(partialTicks);
                Water.afterCamera(renderer);
                break;
            case SORT:
                if (arg == 1) Water.endWater();
                if (Glsl.ACTIVE) {
                    if (arg == 0) Glsl.endTerrain();
                    else if (arg == 1) Glsl.endWater();
                }
                break;
            case LISTS:
                if (arg == 1) Water.endWater();
                if (Glsl.ACTIVE) Glsl.endWater();
                break;
            case RAIN:
                if (Glsl.ACTIVE) Glsl.endWeather();
                break;
            case HAND:
                if (Glsl.ACTIVE) Glsl.endHand();
                break;
            case STARS:
                if (Glsl.ACTIVE) Glsl.setCelestialPosition();
                break;
            default:
                break;
        }
    }

    /** Injected at the end of WorldRenderer.updateRenderer. */
    public static void chunkDone() {
        if (Glsl.ACTIVE) Glsl.setEntity(tessellator, -1);
    }

    /** Injected at the end of the Tessellator constructor. */
    public static void registerTessellator(Object t) {
        if (tessellator == null) tessellator = t;
    }

    // ---- GL call redirects -------------------------------------------------

    public static void glEnable(int cap) {
        if (Glsl.ACTIVE) Glsl.glEnable(cap);
        else GL11.glEnable(cap);
    }

    public static void glDisable(int cap) {
        if (Glsl.ACTIVE) Glsl.glDisable(cap);
        else GL11.glDisable(cap);
    }

    public static void glViewport(int x, int y, int w, int h) {
        if (reflecting) Water.viewport();
        else GL11.glViewport(x, y, w, h);
    }

    static boolean displayActive() {
        try {
            return Display.isActive();
        } catch (Throwable t) {
            return false;
        }
    }
}
