package betashaders;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.EXTFramebufferObject;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GLContext;

/**
 * Planar water reflections.
 *
 * Per frame (only when a water surface is near the camera):
 *   1. render the world once, mirrored about the water plane and clipped at it,
 *      into a reduced-resolution texture (no water, hand, weather or chunk rebuilds);
 *   2. in the normal pass, draw the translucent water layer with a shader that
 *      samples that texture in screen space, with waves, Fresnel and fog.
 * When there is no water nearby nothing extra is rendered.
 */
public final class Water {
    private static final int WATER_STILL = 9, WATER_FLOWING = 8;

    private static boolean failed;
    private static int supported = -1;
    private static int frame;

    private static double planeY = Double.NaN;
    private static int planeBlock = -1;
    private static boolean haveWater;
    private static final double[] cam = new double[3];
    private static final float[] score = new float[128];

    private static int fbo, tex, depthRb, fboW, fboH;
    private static boolean texValid;
    private static boolean reflReady;
    private static boolean invValid;                  // camera inverse captured this frame
    private static int sceneTex, sceneW, sceneH, sceneFrame = -1;
    private static boolean sceneReady;

    private static GlProgram program;
    private static boolean programFailed;
    private static boolean waterBound, ownProgram;
    private static int boundUnits;
    private static final Map<Integer, int[]> uniforms = new HashMap<Integer, int[]>();
    private static final String[] UNIFORM_NAMES = {
        "ws_reflection", "ws_texture", "ws_screen", "ws_time", "ws_planeY", "ws_camWorld",
        "ws_camRel", "ws_viewInv", "ws_reflectivity", "ws_waves", "ws_fogMode", "ws_fogOn", "ws_enabled",
        "ws_scene", "ws_refraction"
    };

    private static final FloatBuffer matBuf = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer invBuf = BufferUtils.createFloatBuffer(16);
    private static final float[] mat = new float[16];
    private static final float[] inv = new float[16];
    private static final DoubleBuffer clipBuf = BufferUtils.createDoubleBuffer(4);
    private static final long startNanos = System.nanoTime();

    private Water() { }

    // ---- frame setup -----------------------------------------------------------

    /** Returns true when the reflection pass should be rendered this frame. */
    static boolean prepare(GameRenderer r, float pt) {
        reflReady = false;
        invValid = false;
        sceneReady = false;
        if (!Config.water || failed || !supported()) return false;
        if (!r.bs$cam(pt, cam)) return false;
        if (frame % 8 == 0 || Double.isNaN(planeY)) scan(r);
        frame++;
        if (!haveWater) return false;

        double above = cam[1] - planeY;
        if (above < 0.12 || above > 200) return false;   // under water, or too high to matter

        reflReady = texValid;
        if (Config.reflectionInterval > 1 && texValid && frame % Config.reflectionInterval != 0) {
            return false;                                 // reuse last frame's reflection
        }
        return true;
    }

    /** Finds the water surface around the camera. A cheap column scan every 8 frames. */
    private static void scan(GameRenderer r) {
        int cx = floor(cam[0]), cy = floor(cam[1]), cz = floor(cam[2]);
        int radius = Config.scanRadius;
        int top = Math.min(cy, 126), bottom = Math.max(0, cy - 64);
        java.util.Arrays.fill(score, 0f);
        boolean any = false;
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dz = -radius; dz <= radius; dz += 2) {
                int x = cx + dx, z = cz + dz;
                for (int y = top; y >= bottom; y--) {
                    int id = r.bs$block(x, y, z);
                    if (id == 0) continue;
                    if ((id == WATER_STILL || id == WATER_FLOWING) && r.bs$meta(x, y, z) == 0) {
                        score[y] += 1f / (1f + (dx * dx + dz * dz) * 0.02f);
                        any = true;
                    }
                    break;
                }
            }
        }
        int best = -1;
        for (int y = 0; y < score.length; y++) {
            if (score[y] > 0 && (best < 0 || score[y] > score[best])) best = y;
        }
        // Hysteresis: keep the current plane while it is still a strong candidate (no flicker between lakes).
        if (planeBlock >= 0 && best >= 0 && score[planeBlock] >= score[best] * 0.5f) best = planeBlock;
        haveWater = any && best >= 0;
        if (haveWater && best != planeBlock) {
            planeBlock = best;
            planeY = best + 1.0 - 1.0 / 9.0;              // top of a still water block
            texValid = false;
        }
    }

    // ---- reflection pass ------------------------------------------------------

    static void beginReflection(GameRenderer r) {
        int w = Math.max(16, Math.round(r.bs$width() * Config.reflectionScale));
        int h = Math.max(16, Math.round(r.bs$height() * Config.reflectionScale));
        if (fbo == 0 || w != fboW || h != fboH) createFbo(w, h);
        EXTFramebufferObject.glBindFramebufferEXT(EXTFramebufferObject.GL_FRAMEBUFFER_EXT, fbo);
        GL11.glViewport(0, 0, fboW, fboH);
    }

    /** Runs right after EntityRenderer.setupCameraTransform, in both passes. */
    static void afterCamera(GameRenderer r) {
        if (Hooks.reflecting) {
            GL11.glViewport(0, 0, fboW, fboH);
            double h = planeY - cam[1];                   // plane height relative to the camera entity
            GL11.glTranslated(0, h, 0);
            GL11.glScalef(1f, -1f, 1f);
            GL11.glTranslated(0, -h, 0);
            GL11.glFrontFace(GL11.GL_CW);                 // mirroring flips triangle winding
            clipBuf.clear();
            clipBuf.put(0).put(1).put(0).put(-h + 0.03);  // keep only what is above the water
            clipBuf.flip();
            GL11.glClipPlane(GL11.GL_CLIP_PLANE0, clipBuf);
            GL11.glEnable(GL11.GL_CLIP_PLANE0);
        } else if (Config.water && !failed) {
            matBuf.clear();
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, matBuf);
            matBuf.get(mat);
            if (invert(mat, inv)) {
                invBuf.clear();
                invBuf.put(inv);
                invBuf.flip();
                invValid = true;
            } else {
                reflReady = false;
            }
        }
    }

    static void viewport() {
        GL11.glViewport(0, 0, fboW, fboH);
    }

    static void endReflection(GameRenderer r, boolean ok) {
        GL11.glDisable(GL11.GL_CLIP_PLANE0);
        GL11.glFrontFace(GL11.GL_CCW);
        EXTFramebufferObject.glBindFramebufferEXT(EXTFramebufferObject.GL_FRAMEBUFFER_EXT, 0);
        GL11.glViewport(0, 0, r.bs$width(), r.bs$height());
        if (ok && !failed) {
            texValid = true;
            reflReady = true;
        }
    }

    // ---- water surface ----------------------------------------------------------

    static void beginWater() {
        if (Hooks.reflecting || waterBound || failed || !invValid) return;
        if (Glsl.ACTIVE) {
            int p = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            if (p == 0) return;
            if (reflReady) bind(6, tex);
            setUniforms(locations(p), 6, false);
            ownProgram = false;
        } else {
            GlProgram prog = program();
            if (prog == null) return;
            copyScene();
            GL20.glUseProgram(prog.id);
            if (reflReady) bind(1, tex);
            if (sceneReady) bind(2, sceneTex);
            setUniforms(locations(prog.id), 1, true);
            ownProgram = true;
        }
        waterBound = true;
    }

    static void endWater() {
        if (!waterBound) return;
        waterBound = false;
        for (int unit = 1; unit <= 6; unit++) {
            if ((boundUnits & (1 << unit)) == 0) continue;
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        boundUnits = 0;
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        if (ownProgram) GL20.glUseProgram(0);
    }

    private static void bind(int unit, int texture) {
        boundUnits |= 1 << unit;
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /** Copies what is already drawn (terrain, entities) once per frame, for refraction. */
    private static void copyScene() {
        if (sceneFrame == frame && sceneReady) return;
        sceneFrame = frame;
        GameRenderer r = Hooks.renderer;
        if (r == null) return;
        int w = r.bs$width(), h = r.bs$height();
        GL13.glActiveTexture(GL13.GL_TEXTURE2);
        if (sceneTex == 0 || w != sceneW || h != sceneH) {
            if (sceneTex != 0) GL11.glDeleteTextures(sceneTex);
            sceneTex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, sceneTex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB8, w, h, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            sceneW = w;
            sceneH = h;
        } else {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, sceneTex);
        }
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        sceneReady = true;
    }

    private static int[] locations(int prog) {
        int[] loc = uniforms.get(prog);
        if (loc == null) {
            loc = new int[UNIFORM_NAMES.length];
            for (int i = 0; i < loc.length; i++) loc[i] = GL20.glGetUniformLocation(prog, UNIFORM_NAMES[i]);
            uniforms.put(prog, loc);
        }
        return loc;
    }

    private static void setUniforms(int[] loc, int unit, boolean own) {
        GameRenderer r = Hooks.renderer;
        if (loc[0] >= 0) GL20.glUniform1i(loc[0], unit);
        if (own && loc[1] >= 0) GL20.glUniform1i(loc[1], 0);
        if (loc[2] >= 0 && r != null) GL20.glUniform2f(loc[2], r.bs$width(), r.bs$height());
        if (loc[3] >= 0) GL20.glUniform1f(loc[3], (float) (((System.nanoTime() - startNanos) / 1e9) % 3600.0));
        if (loc[4] >= 0) GL20.glUniform1f(loc[4], haveWater && !Double.isNaN(planeY) ? (float) (planeY - cam[1]) : -10000f);
        if (loc[5] >= 0) GL20.glUniform3f(loc[5], (float) (cam[0] % 4096.0), (float) cam[1], (float) (cam[2] % 4096.0));
        if (loc[6] >= 0) GL20.glUniform3f(loc[6], inv[12], inv[13], inv[14]);
        if (loc[7] >= 0) GL20.glUniformMatrix4(loc[7], false, invBuf);
        if (loc[8] >= 0) GL20.glUniform1f(loc[8], Config.reflectivity);
        if (loc[9] >= 0) GL20.glUniform1f(loc[9], Config.waves);
        if (loc[10] >= 0) GL20.glUniform1i(loc[10], GL11.glGetInteger(GL11.GL_FOG_MODE));
        if (loc[11] >= 0) GL20.glUniform1i(loc[11], GL11.glIsEnabled(GL11.GL_FOG) ? 1 : 0);
        if (loc[12] >= 0) GL20.glUniform1i(loc[12], reflReady ? 1 : 0);
        if (own && loc[13] >= 0) GL20.glUniform1i(loc[13], 2);
        if (loc[14] >= 0) GL20.glUniform1i(loc[14], own && sceneReady ? 1 : 0);
    }

    private static GlProgram program() {
        if (program == null && !programFailed) {
            try {
                program = new GlProgram(GlProgram.source("water.vsh"), GlProgram.source("water.fsh"));
            } catch (Exception e) {
                programFailed = true;
                fail("water shader failed to compile", e);
            }
        }
        return program;
    }

    // ---- GL resources -----------------------------------------------------------

    private static boolean supported() {
        if (supported < 0) {
            ContextCapabilities c = GLContext.getCapabilities();
            supported = c.GL_EXT_framebuffer_object && c.OpenGL20 ? 1 : 0;
            if (supported == 0) {
                System.out.println("[BetaShaders] water reflections need OpenGL 2.0 + EXT_framebuffer_object; turned off");
            }
        }
        return supported == 1;
    }

    private static void createFbo(int w, int h) {
        deleteFbo();
        tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);

        depthRb = EXTFramebufferObject.glGenRenderbuffersEXT();
        EXTFramebufferObject.glBindRenderbufferEXT(EXTFramebufferObject.GL_RENDERBUFFER_EXT, depthRb);
        EXTFramebufferObject.glRenderbufferStorageEXT(EXTFramebufferObject.GL_RENDERBUFFER_EXT, GL14.GL_DEPTH_COMPONENT24, w, h);
        EXTFramebufferObject.glBindRenderbufferEXT(EXTFramebufferObject.GL_RENDERBUFFER_EXT, 0);

        fbo = EXTFramebufferObject.glGenFramebuffersEXT();
        EXTFramebufferObject.glBindFramebufferEXT(EXTFramebufferObject.GL_FRAMEBUFFER_EXT, fbo);
        EXTFramebufferObject.glFramebufferTexture2DEXT(EXTFramebufferObject.GL_FRAMEBUFFER_EXT,
            EXTFramebufferObject.GL_COLOR_ATTACHMENT0_EXT, GL11.GL_TEXTURE_2D, tex, 0);
        EXTFramebufferObject.glFramebufferRenderbufferEXT(EXTFramebufferObject.GL_FRAMEBUFFER_EXT,
            EXTFramebufferObject.GL_DEPTH_ATTACHMENT_EXT, EXTFramebufferObject.GL_RENDERBUFFER_EXT, depthRb);
        int status = EXTFramebufferObject.glCheckFramebufferStatusEXT(EXTFramebufferObject.GL_FRAMEBUFFER_EXT);
        EXTFramebufferObject.glBindFramebufferEXT(EXTFramebufferObject.GL_FRAMEBUFFER_EXT, 0);
        if (status != EXTFramebufferObject.GL_FRAMEBUFFER_COMPLETE_EXT) {
            fail("reflection framebuffer incomplete (status 0x" + Integer.toHexString(status) + ")", null);
            return;
        }
        fboW = w;
        fboH = h;
        texValid = false;
    }

    private static void deleteFbo() {
        if (fbo != 0) EXTFramebufferObject.glDeleteFramebuffersEXT(fbo);
        if (depthRb != 0) EXTFramebufferObject.glDeleteRenderbuffersEXT(depthRb);
        if (tex != 0) GL11.glDeleteTextures(tex);
        fbo = depthRb = tex = 0;
    }

    static void fail(String why, Throwable t) {
        failed = true;
        reflReady = false;
        System.out.println("[BetaShaders] water reflections turned off: " + why + (t != null ? ": " + t : ""));
        if (t != null) t.printStackTrace(System.out);
    }

    // ---- math -------------------------------------------------------------------

    private static int floor(double d) {
        int i = (int) d;
        return d < i ? i - 1 : i;
    }

    /** 4x4 inverse of a column-major matrix. */
    static boolean invert(float[] m, float[] out) {
        float[] o = out;
        o[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10];
        o[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10];
        o[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9];
        o[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9];
        o[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10];
        o[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10];
        o[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9];
        o[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9];
        o[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6];
        o[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6];
        o[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5];
        o[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5];
        o[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6];
        o[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6];
        o[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5];
        o[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5];
        float det = m[0] * o[0] + m[1] * o[4] + m[2] * o[8] + m[3] * o[12];
        if (det == 0f) return false;
        det = 1f / det;
        for (int i = 0; i < 16; i++) o[i] *= det;
        return true;
    }
}
