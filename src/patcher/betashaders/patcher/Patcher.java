package betashaders.patcher;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Builds the jar mod for one specific pack. It reads the pack's own versions of the
 * classes it needs (so whatever the pack changed is kept) and adds small hooks to them.
 *
 * Obfuscated b1.7.3 names used here:
 *   px EntityRenderer, n RenderGlobal, cv RenderBlocks, nw Tessellator, dk WorldRenderer,
 *   gv RenderLiving, kv GameSettings, ls EntityLiving, sn Entity, fd World, uu Block,
 *   dn EffectRenderer, net/minecraft/client/Minecraft.
 */
public final class Patcher implements Opcodes {
    static final String MC = "net/minecraft/client/Minecraft";
    static final String GLSL_FLAG_OWNER = "betashaders/Glsl";

    final ClassPool pool;
    final Log log;
    /** Output jar-mod entries. */
    final Map<String, byte[]> out = new LinkedHashMap<String, byte[]>();
    boolean glslCompatible = true;

    interface Log {
        void info(String s);
        void warn(String s);
    }

    Patcher(ClassPool pool, Log log) {
        this.pool = pool;
        this.log = log;
    }

    // ------------------------------------------------------------------------
    // Entry point
    // ------------------------------------------------------------------------

    Map<String, byte[]> run(boolean shaders, boolean hunger) throws IOException {
        Map<String, byte[]> payload = payload();
        for (Map.Entry<String, byte[]> e : payload.entrySet()) {
            if (e.getKey().endsWith(".class")) pool.extra.put(e.getKey(), e.getValue());
        }

        // Each module is all-or-nothing: if it does not fit this pack, its changes are rolled back
        // and the other modules are still installed.
        final Map<String, byte[]> pl = payload;
        if (shaders) {
            shaders = module("Water + GLSL shaders", new Runnable() {
                public void run() {
                    patchEntityRenderer();
                    patchRenderGlobal();
                    patchRenderLiving();
                    patchRenderBlocks();
                    patchWorldRenderer();
                    patchTessellator(pl.get("net/mine_diver/glsl/mixin/MixinTessellator.class"));
                    patchStartGame();
                    addGlslClasses(pl);
                }
            });
        }
        if (hunger) {
            hunger = module("Hunger bar", new Runnable() {
                public void run() { new HungerPatches(Patcher.this).apply(); }
            });
        }
        if (!shaders && !hunger) throw new PatchException("nothing could be installed into this pack");
        module("Settings button", new Runnable() {
            public void run() { patchOptionsScreen(pl); }
        });

        // Runtime classes and resources (everything in the payload except mixin sources).
        for (Map.Entry<String, byte[]> e : payload.entrySet()) {
            String k = e.getKey();
            if (k.startsWith("net/mine_diver/")) continue;          // handled by addGlslClasses
            if (k.startsWith("addon/")) continue;
            if (k.equals(MENU + ".class")) continue;                  // handled by patchOptionsScreen
            if (!shaders && isShaderOnly(k)) continue;
            out.put(k, e.getValue());
        }
        String props = "# written by Beta Shader Patcher\nshaders=" + shaders + "\nhunger=" + hunger
            + "\nglslCompatible=" + glslCompatible + "\n";
        out.put("betashaders/build.properties", props.getBytes("UTF-8"));
        return out;
    }

    static final String MENU = "BetaShaderSettings";

    /** Runs a module; on PatchException restores everything it changed and returns false. */
    private boolean module(String name, Runnable r) {
        Map<String, byte[]> outBefore = new LinkedHashMap<String, byte[]>(out);
        Map<String, byte[]> filesBefore = new LinkedHashMap<String, byte[]>(pool.files);
        boolean glslBefore = glslCompatible;
        try {
            r.run();
            return true;
        } catch (PatchException e) {
            out.clear();
            out.putAll(outBefore);
            pool.files.clear();
            pool.files.putAll(filesBefore);
            pool.clearCache();
            glslCompatible = glslBefore;
            log.warn(name + " skipped for this pack: " + e.getMessage());
            return false;
        }
    }

    /** Options screen: adds a "Shader Settings..." button that opens our settings screen. Optional. */
    private void patchOptionsScreen(Map<String, byte[]> payload) {
        byte[] menu = payload.get(MENU + ".class");
        ClassNode cn = load("co");
        if (menu == null || cn == null || !"da".equals(cn.superName)) {
            log.warn("Options screen not found - no settings button (F7/F8/F9 and betashaders.properties still work)");
            return;
        }
        List<String> missing = missingRefs(Asm.read(menu));
        MethodNode init = Asm.method(cn, "b", "()V");
        MethodNode action = Asm.method(cn, "a", "(Lke;)V");
        if (!missing.isEmpty() || init == null || action == null) {
            log.warn("Options screen differs in this pack - no settings button" + (missing.isEmpty() ? "" : " (" + missing + ")"));
            return;
        }
        log.info("Patching Options screen (co)");
        int n = Asm.insertBeforeReturns(init, new Asm.CodeFactory() {
            public InsnList make() {
                return list(new VarInsnNode(ALOAD, 0), new MethodInsnNode(INVOKESTATIC, MENU, "addButton", "(Lda;)V", false));
            }
        });
        LabelNode notOurs = new LabelNode();
        Asm.insertHead(action, list(new VarInsnNode(ALOAD, 0), new VarInsnNode(ALOAD, 1),
            new MethodInsnNode(INVOKESTATIC, MENU, "click", "(Lda;Lke;)Z", false), new JumpInsnNode(IFEQ, notOurs),
            new InsnNode(RETURN), notOurs));
        report("settings button", n, false);
        save(cn);
        out.put(MENU + ".class", menu);
    }

    private static boolean isShaderOnly(String k) {
        return k.startsWith("betashaders/Water") || k.startsWith("betashaders/Glsl") || k.startsWith("betashaders/GlProgram")
            || k.startsWith("betashaders/water.");
    }

    static Map<String, byte[]> payload() throws IOException {
        InputStream in = Patcher.class.getResourceAsStream("/payload.zip");
        if (in == null) throw new IOException("payload.zip missing from the patcher jar (build it with build.bat / build.sh)");
        Map<String, byte[]> m = new LinkedHashMap<String, byte[]>();
        try {
            ZipInputStream z = new ZipInputStream(in);
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (!e.isDirectory()) m.put(e.getName(), ClassPool.readAll(z));
            }
        } finally {
            in.close();
        }
        return m;
    }

    // ------------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------------

    ClassNode load(String name) {
        byte[] b = pool.classBytes(name);
        if (b == null) return null;
        return Asm.read(b);
    }

    void save(ClassNode cn) {
        out.put(cn.name + ".class", Asm.write(cn, pool));
        // later patches of the same class must see this version
        pool.files.put(cn.name + ".class", out.get(cn.name + ".class"));
    }

    ClassNode require(String name, String what) {
        ClassNode cn = load(name);
        if (cn == null) throw new PatchException("class " + name + " (" + what + ") not found in this pack");
        return cn;
    }

    static final class PatchException extends RuntimeException {
        PatchException(String s) { super(s); }
    }

    private void report(String what, int count, boolean required) {
        if (count > 0) log.info("  " + what + ": " + count);
        else if (required) throw new PatchException("could not find " + what + " - this pack changed it too much");
        else log.warn("  " + what + ": not found (feature skipped)");
    }

    // ------------------------------------------------------------------------
    // EntityRenderer
    // ------------------------------------------------------------------------

    private void patchEntityRenderer() {
        ClassNode cn = require("px", "EntityRenderer");
        log.info("Patching EntityRenderer (px)");
        MethodNode rw = Asm.method(cn, "a", "(FJ)V");
        if (rw == null) throw new PatchException("EntityRenderer.renderWorld(FJ)V not found");
        if (Asm.method(cn, "bs$renderWorld", "(FJ)V") != null) {
            throw new PatchException("this pack already contains Beta Shader Patcher classes - remove the old jar mod first");
        }

        rw.name = "bs$renderWorld";
        rw.access = (rw.access & ~(ACC_PRIVATE | ACC_PROTECTED)) | ACC_PUBLIC;

        // GLSL begin/end render
        InsnList head = new InsnList();
        head.add(new VarInsnNode(ALOAD, 0));
        head.add(new VarInsnNode(FLOAD, 1));
        head.add(new VarInsnNode(LLOAD, 2));
        head.add(new MethodInsnNode(INVOKESTATIC, Asm.HOOKS, "worldHead", "(Lbetashaders/GameRenderer;FJ)V", false));
        Asm.insertHead(rw, head);
        Asm.insertBeforeReturns(rw, new Asm.CodeFactory() {
            public InsnList make() {
                InsnList l = new InsnList();
                l.add(new MethodInsnNode(INVOKESTATIC, Asm.HOOKS, "worldReturn", "()V", false));
                return l;
            }
        });

        report("camera setup", Asm.wrapCalls(cn, rw, Asm.call("px", "a", "(FI)V"), 1, Asm.Arg.NONE, 0), true);
        report("terrain passes", Asm.wrapCalls(cn, rw, Asm.call("n", "a", "(Lls;ID)I"), 2, Asm.Arg.param(1), 0), true);
        report("render lists", Asm.wrapCalls(cn, rw, Asm.call("n", "a", "(ID)V"), 3, Asm.Arg.param(0), 0), false);
        report("rain/snow", Asm.wrapCalls(cn, rw, Asm.call("px", "c", "(F)V"), 4, Asm.Arg.NONE, 0), false);
        report("hand", Asm.wrapCalls(cn, rw, Asm.call("px", "b", "(FI)V"), 5, Asm.Arg.NONE, 0), false);
        report("chunk updates", Asm.wrapCalls(cn, rw, Asm.call("n", "a", "(Lls;Z)Z"), 6, Asm.Arg.NONE, 1), false);
        report("entities", Asm.wrapCalls(cn, rw, Asm.call("n", "a", "(Lbt;Lyn;F)V"), 7, Asm.Arg.NONE, 0), false);
        report("particles", Asm.wrapCalls(cn, rw, new Asm.CallMatcher() {
            public boolean matches(MethodInsnNode c) { return c.owner.equals("dn") && c.desc.startsWith("(Lsn;F"); }
        }, 8, Asm.Arg.NONE, 0), false);
        report("block outlines", Asm.wrapCalls(cn, rw, new Asm.CallMatcher() {
            public boolean matches(MethodInsnNode c) { return c.owner.equals("n") && c.desc.startsWith("(Lgs;"); }
        }, 9, Asm.Arg.NONE, 0), false);
        report("clouds", Asm.wrapCalls(cn, rw, Asm.call("n", "b", "(F)V"), 10, Asm.Arg.NONE, 0), false);

        int vp = 0;
        for (MethodNode m : cn.methods) vp += Asm.redirect(m, "org/lwjgl/opengl/GL11", "glViewport", "(IIII)V", Asm.HOOKS, "glViewport");
        report("viewport calls", vp, false);

        // New renderWorld that goes through the hooks.
        MethodNode nw = new MethodNode(ACC_PUBLIC, "a", "(FJ)V", null, null);
        nw.instructions.add(new VarInsnNode(ALOAD, 0));
        nw.instructions.add(new VarInsnNode(FLOAD, 1));
        nw.instructions.add(new VarInsnNode(LLOAD, 2));
        nw.instructions.add(new MethodInsnNode(INVOKESTATIC, Asm.HOOKS, "renderWorld", "(Lbetashaders/GameRenderer;FJ)V", false));
        nw.instructions.add(new InsnNode(RETURN));
        cn.methods.add(nw);

        addRendererAccessors(cn);
        save(cn);
    }

    /** Generates the GameRenderer interface methods inside EntityRenderer. */
    void addRendererAccessors(ClassNode cn) {
        if (cn.interfaces.contains("betashaders/GameRenderer")) return;
        String mcField = null;
        for (FieldNode f : cn.fields) if (f.desc.equals("L" + MC + ";") && (f.access & ACC_STATIC) == 0) mcField = f.name;
        if (mcField == null) throw new PatchException("EntityRenderer has no Minecraft field");
        need(pool.hasField(MC, "i", "Lls;"), "Minecraft.renderViewEntity (i)");
        need(pool.hasField(MC, "f", "Lfd;"), "Minecraft.theWorld (f)");
        need(pool.hasField(MC, "d", "I") && pool.hasField(MC, "e", "I"), "Minecraft.displayWidth/Height (d, e)");
        for (String f : new String[] {"aM", "aN", "aO", "bl", "bm", "bn"}) need(pool.hasField("ls", f, "D"), "Entity position field " + f);
        need(pool.hasMethod("fd", "a", "(III)I"), "World.getBlockId");
        need(pool.hasMethod("fd", "e", "(III)I"), "World.getBlockMetadata");
        cn.interfaces.add("betashaders/GameRenderer");

        // Object bs$mc()
        MethodNode m = new MethodNode(ACC_PUBLIC, "bs$mc", "()Ljava/lang/Object;", null, null);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new FieldInsnNode(GETFIELD, cn.name, mcField, "L" + MC + ";"));
        m.instructions.add(new InsnNode(ARETURN));
        cn.methods.add(m);

        // float[] bs$fog()
        m = new MethodNode(ACC_PUBLIC, "bs$fog", "()[F", null, null);
        if (Asm.hasField(cn, "g", "F") && Asm.hasField(cn, "h", "F") && Asm.hasField(cn, "i", "F")) {
            m.instructions.add(new InsnNode(ICONST_3));
            m.instructions.add(new IntInsnNode(NEWARRAY, T_FLOAT));
            String[] f = {"g", "h", "i"};
            for (int k = 0; k < 3; k++) {
                m.instructions.add(new InsnNode(DUP));
                Asm.pushInt(m.instructions, k);
                m.instructions.add(new VarInsnNode(ALOAD, 0));
                m.instructions.add(new FieldInsnNode(GETFIELD, cn.name, f[k], "F"));
                m.instructions.add(new InsnNode(FASTORE));
            }
        } else {
            m.instructions.add(new InsnNode(ACONST_NULL));
        }
        m.instructions.add(new InsnNode(ARETURN));
        cn.methods.add(m);

        // boolean bs$cam(float, double[])
        m = new MethodNode(ACC_PUBLIC, "bs$cam", "(F[D)Z", null, null);
        InsnList il = m.instructions;
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new FieldInsnNode(GETFIELD, cn.name, mcField, "L" + MC + ";"));
        il.add(new FieldInsnNode(GETFIELD, MC, "i", "Lls;"));
        il.add(new VarInsnNode(ASTORE, 3));
        LabelNode ok = new LabelNode();
        il.add(new VarInsnNode(ALOAD, 3));
        il.add(new JumpInsnNode(IFNONNULL, ok));
        il.add(new InsnNode(ICONST_0));
        il.add(new InsnNode(IRETURN));
        il.add(ok);
        String[][] axes = {{"bl", "aM"}, {"bm", "aN"}, {"bn", "aO"}};
        for (int k = 0; k < 3; k++) {
            il.add(new VarInsnNode(ALOAD, 2));
            Asm.pushInt(il, k);
            il.add(new VarInsnNode(ALOAD, 3));
            il.add(new FieldInsnNode(GETFIELD, "ls", axes[k][0], "D"));
            il.add(new VarInsnNode(ALOAD, 3));
            il.add(new FieldInsnNode(GETFIELD, "ls", axes[k][1], "D"));
            il.add(new VarInsnNode(ALOAD, 3));
            il.add(new FieldInsnNode(GETFIELD, "ls", axes[k][0], "D"));
            il.add(new InsnNode(DSUB));
            il.add(new VarInsnNode(FLOAD, 1));
            il.add(new InsnNode(F2D));
            il.add(new InsnNode(DMUL));
            il.add(new InsnNode(DADD));
            il.add(new InsnNode(DASTORE));
        }
        il.add(new InsnNode(ICONST_1));
        il.add(new InsnNode(IRETURN));
        cn.methods.add(m);

        cn.methods.add(worldQuery(cn, mcField, "bs$block", "a"));
        cn.methods.add(worldQuery(cn, mcField, "bs$meta", "e"));
        cn.methods.add(intField(cn, mcField, "bs$width", "d"));
        cn.methods.add(intField(cn, mcField, "bs$height", "e"));
    }

    private void need(boolean ok, String what) {
        if (!ok) throw new PatchException("this pack has no " + what);
    }

    private static MethodNode worldQuery(ClassNode cn, String mcField, String name, String worldMethod) {
        MethodNode m = new MethodNode(ACC_PUBLIC, name, "(III)I", null, null);
        InsnList il = m.instructions;
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new FieldInsnNode(GETFIELD, cn.name, mcField, "L" + MC + ";"));
        il.add(new FieldInsnNode(GETFIELD, MC, "f", "Lfd;"));
        il.add(new VarInsnNode(ASTORE, 4));
        LabelNode ok = new LabelNode();
        il.add(new VarInsnNode(ALOAD, 4));
        il.add(new JumpInsnNode(IFNONNULL, ok));
        il.add(new InsnNode(ICONST_0));
        il.add(new InsnNode(IRETURN));
        il.add(ok);
        il.add(new VarInsnNode(ALOAD, 4));
        il.add(new VarInsnNode(ILOAD, 1));
        il.add(new VarInsnNode(ILOAD, 2));
        il.add(new VarInsnNode(ILOAD, 3));
        il.add(new MethodInsnNode(INVOKEVIRTUAL, "fd", worldMethod, "(III)I", false));
        il.add(new InsnNode(IRETURN));
        return m;
    }

    private static MethodNode intField(ClassNode cn, String mcField, String name, String field) {
        MethodNode m = new MethodNode(ACC_PUBLIC, name, "()I", null, null);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new FieldInsnNode(GETFIELD, cn.name, mcField, "L" + MC + ";"));
        m.instructions.add(new FieldInsnNode(GETFIELD, MC, field, "I"));
        m.instructions.add(new InsnNode(IRETURN));
        return m;
    }

    // ------------------------------------------------------------------------
    // RenderGlobal / RenderLiving: GLSL state tracking
    // ------------------------------------------------------------------------

    private void patchRenderGlobal() {
        ClassNode cn = require("n", "RenderGlobal");
        log.info("Patching RenderGlobal (n)");
        MethodNode sky = Asm.method(cn, "a", "(F)V");
        report("sky (celestial position)", sky == null ? 0 : Asm.wrapCalls(cn, sky, Asm.call("fd", "e", "(F)F"), 11, Asm.Arg.NONE, 0), false);
        report("GL state calls", redirectGlState(cn), false);
        save(cn);
    }

    private void patchRenderLiving() {
        ClassNode cn = load("gv");
        if (cn == null) {
            log.warn("RenderLiving (gv) not found, skipped");
            return;
        }
        log.info("Patching RenderLiving (gv)");
        report("GL state calls", redirectGlState(cn), false);
        save(cn);
    }

    private int redirectGlState(ClassNode cn) {
        int n = 0;
        List<MethodNode> methods = new ArrayList<MethodNode>(cn.methods);
        for (MethodNode m : methods) {
            if (m.name.startsWith("bs$")) continue;
            n += Asm.redirect(m, "org/lwjgl/opengl/GL11", "glEnable", "(I)V", Asm.HOOKS, "glEnable");
            n += Asm.redirect(m, "org/lwjgl/opengl/GL11", "glDisable", "(I)V", Asm.HOOKS, "glDisable");
        }
        return n;
    }

    // ------------------------------------------------------------------------
    // RenderBlocks: face normals for GLSL lighting
    // ------------------------------------------------------------------------

    private void patchRenderBlocks() {
        ClassNode cn = require("cv", "RenderBlocks");
        log.info("Patching RenderBlocks (cv)");
        String[] faces = {"a", "b", "c", "d", "e", "f"};
        float[][] normals = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        int n = 0;
        for (int k = 0; k < faces.length; k++) {
            MethodNode m = Asm.method(cn, faces[k], "(Luu;DDDI)V");
            if (m == null) continue;
            InsnList il = new InsnList();
            LabelNode skip = new LabelNode();
            il.add(new FieldInsnNode(GETSTATIC, GLSL_FLAG_OWNER, "ACTIVE", "Z"));
            il.add(new JumpInsnNode(IFEQ, skip));
            il.add(new FieldInsnNode(GETSTATIC, "nw", "a", "Lnw;"));
            for (float v : normals[k]) Asm.pushFloat(il, v);
            il.add(new MethodInsnNode(INVOKEVIRTUAL, "nw", "b", "(FFF)V", false));
            il.add(skip);
            Asm.insertHead(m, il);
            n++;
        }
        report("block faces", n, false);
        save(cn);
    }

    // ------------------------------------------------------------------------
    // WorldRenderer: block ids for GLSL (mc_Entity)
    // ------------------------------------------------------------------------

    private void patchWorldRenderer() {
        ClassNode cn = load("dk");
        MethodNode m = cn == null ? null : Asm.method(cn, "a", "()V");
        if (m == null) {
            log.warn("WorldRenderer.updateRenderer not found, block ids for shaders skipped");
            return;
        }
        log.info("Patching WorldRenderer (dk)");
        report("block render calls", Asm.wrapCalls(cn, m, Asm.call("cv", "b", "(Luu;III)Z"), 13, Asm.Arg.fieldOf(0, "uu", "bn"), 0), false);
        Asm.insertBeforeReturns(m, new Asm.CodeFactory() {
            public InsnList make() {
                InsnList l = new InsnList();
                l.add(new MethodInsnNode(INVOKESTATIC, Asm.HOOKS, "chunkDone", "()V", false));
                return l;
            }
        });
        save(cn);
    }

    // ------------------------------------------------------------------------
    // Tessellator: copy the GLSL mod's MixinTessellator members in
    // ------------------------------------------------------------------------

    private void patchTessellator(byte[] mixinBytes) {
        ClassNode cn = load("nw");
        if (cn == null || mixinBytes == null) {
            log.warn("Tessellator (nw) not found, GLSL block ids skipped");
            return;
        }
        log.info("Patching Tessellator (nw)");
        String[][] shadows = {{"r", "I"}, {"b", "Z"}, {"p", "I"}, {"n", "Z"}, {"g", "[I"}, {"o", "I"}};
        for (String[] s : shadows) {
            if (!Asm.hasField(cn, s[0], s[1])) {
                log.warn("  Tessellator was changed by this pack (field " + s[0] + "), GLSL block ids skipped");
                return;
            }
        }
        MethodNode ctor = Asm.method(cn, "<init>", "(I)V");
        MethodNode reset = Asm.method(cn, "d", "()V");
        MethodNode addVertex = Asm.method(cn, "a", "(DDD)V");
        MethodNode draw = Asm.method(cn, "a", "()I");
        if (draw == null) draw = Asm.method(cn, "a", "()V");
        if (ctor == null || reset == null || addVertex == null || draw == null) {
            log.warn("  Tessellator methods differ in this pack, GLSL block ids skipped");
            return;
        }

        ClassNode mixin = Asm.read(mixinBytes);
        String mixinName = mixin.name;
        for (FieldNode f : mixin.fields) {
            if (isShadow(f.visibleAnnotations) || isShadow(f.invisibleAnnotations)) continue;
            f.visibleAnnotations = null;
            f.invisibleAnnotations = null;
            cn.fields.add(f);
        }
        String[][] copy = {{"onCor", "bs$onCor"}, {"onReset", "bs$onReset"}, {"onAddVertex", "bs$onAddVertex"},
                           {"onDraw", "bs$onDraw"}, {"setEntity", "setEntity"}};
        for (String[] c : copy) {
            MethodNode src = null;
            for (MethodNode m : mixin.methods) if (m.name.equals(c[0])) src = m;
            if (src == null) throw new PatchException("GLSL mixin method " + c[0] + " missing");
            src.name = c[1];
            src.desc = stripCallbackInfo(src.desc);
            src.visibleAnnotations = null;
            src.invisibleAnnotations = null;
            src.localVariables = null;
            if (!c[1].equals("setEntity")) src.access = (src.access & ~(ACC_PRIVATE | ACC_PROTECTED)) | ACC_PUBLIC;
            for (AbstractInsnNode insn : src.instructions.toArray()) {
                if (insn instanceof FieldInsnNode && ((FieldInsnNode) insn).owner.equals(mixinName)) ((FieldInsnNode) insn).owner = cn.name;
                if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals(mixinName)) ((MethodInsnNode) insn).owner = cn.name;
            }
            cn.methods.add(src);
        }
        cn.interfaces.add("net/mine_diver/glsl/util/TessellatorShaders");

        final String owner = cn.name;
        Asm.insertBeforeReturns(ctor, new Asm.CodeFactory() {
            public InsnList make() {
                InsnList l = new InsnList();
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new VarInsnNode(ILOAD, 1));
                l.add(new MethodInsnNode(INVOKEVIRTUAL, owner, "bs$onCor", "(I)V", false));
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new MethodInsnNode(INVOKESTATIC, Asm.HOOKS, "registerTessellator", "(Ljava/lang/Object;)V", false));
                return l;
            }
        });

        InsnList r = new InsnList();
        r.add(new VarInsnNode(ALOAD, 0));
        r.add(new MethodInsnNode(INVOKEVIRTUAL, owner, "bs$onReset", "()V", false));
        Asm.insertHead(reset, r);

        InsnList v = new InsnList();
        LabelNode skip = new LabelNode();
        v.add(new FieldInsnNode(GETSTATIC, GLSL_FLAG_OWNER, "ACTIVE", "Z"));
        v.add(new JumpInsnNode(IFEQ, skip));
        v.add(new VarInsnNode(ALOAD, 0));
        v.add(new MethodInsnNode(INVOKEVIRTUAL, owner, "bs$onAddVertex", "()V", false));
        v.add(skip);
        Asm.insertHead(addVertex, v);

        // glDrawArrays(mode, first, count) -> this.bs$drawArrays(mode, first, count)
        int drawCalls = 0;
        for (AbstractInsnNode insn : draw.instructions.toArray()) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode c = (MethodInsnNode) insn;
                if (c.owner.equals("org/lwjgl/opengl/GL11") && c.name.equals("glDrawArrays") && c.desc.equals("(III)V")) {
                    int base = draw.maxLocals;
                    draw.maxLocals += 3;
                    InsnList l = new InsnList();
                    l.add(new VarInsnNode(ISTORE, base + 2));
                    l.add(new VarInsnNode(ISTORE, base + 1));
                    l.add(new VarInsnNode(ISTORE, base));
                    l.add(new VarInsnNode(ALOAD, 0));
                    l.add(new VarInsnNode(ILOAD, base));
                    l.add(new VarInsnNode(ILOAD, base + 1));
                    l.add(new VarInsnNode(ILOAD, base + 2));
                    l.add(new MethodInsnNode(INVOKEVIRTUAL, owner, "bs$drawArrays", "(III)V", false));
                    draw.instructions.insertBefore(c, l);
                    draw.instructions.remove(c);
                    drawCalls++;
                }
            }
        }
        MethodNode da = new MethodNode(ACC_PUBLIC, "bs$drawArrays", "(III)V", null, null);
        LabelNode glsl = new LabelNode();
        da.instructions.add(new MethodInsnNode(INVOKESTATIC, GLSL_FLAG_OWNER, "tessellatorActive", "()Z", false));
        da.instructions.add(new JumpInsnNode(IFNE, glsl));
        da.instructions.add(new VarInsnNode(ILOAD, 1));
        da.instructions.add(new VarInsnNode(ILOAD, 2));
        da.instructions.add(new VarInsnNode(ILOAD, 3));
        da.instructions.add(new MethodInsnNode(INVOKESTATIC, "org/lwjgl/opengl/GL11", "glDrawArrays", "(III)V", false));
        da.instructions.add(new InsnNode(RETURN));
        da.instructions.add(glsl);
        da.instructions.add(new VarInsnNode(ALOAD, 0));
        da.instructions.add(new VarInsnNode(ILOAD, 1));
        da.instructions.add(new VarInsnNode(ILOAD, 2));
        da.instructions.add(new VarInsnNode(ILOAD, 3));
        da.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, owner, "bs$onDraw", "(III)V", false));
        da.instructions.add(new InsnNode(RETURN));
        cn.methods.add(da);
        report("tessellator draw calls", drawCalls, false);
        save(cn);
    }

    private static boolean isShadow(List<AnnotationNode> list) {
        if (list == null) return false;
        for (AnnotationNode a : list) if (a.desc.endsWith("/Shadow;")) return true;
        return false;
    }

    private static String stripCallbackInfo(String desc) {
        Type[] args = Type.getArgumentTypes(desc);
        List<Type> keep = new ArrayList<Type>();
        for (Type t : args) if (!t.getDescriptor().contains("spongepowered")) keep.add(t);
        return Type.getMethodDescriptor(Type.getReturnType(desc), keep.toArray(new Type[0]));
    }

    // ------------------------------------------------------------------------
    // Minecraft.startGame: 24-bit depth buffer for GLSL
    // ------------------------------------------------------------------------

    private void patchStartGame() {
        ClassNode cn = load(MC);
        MethodNode m = cn == null ? null : Asm.method(cn, "a", "()V");
        if (m == null) {
            log.warn("Minecraft.startGame not found, depth buffer patch skipped");
            return;
        }
        int n = Asm.wrapCalls(cn, m, Asm.call("org/lwjgl/opengl/Display", "create", "()V"), 12, Asm.Arg.NONE, 0);
        if (n > 0) {
            log.info("Patching Minecraft.startGame (depth buffer)");
            save(cn);
        } else {
            log.info("  startGame already picks its own pixel format (fine)");
        }
    }

    // ------------------------------------------------------------------------
    // GLSL mod classes, checked (and fixed up) against this pack
    // ------------------------------------------------------------------------

    private void addGlslClasses(Map<String, byte[]> payload) {
        for (Map.Entry<String, byte[]> e : payload.entrySet()) {
            String k = e.getKey();
            if (!k.startsWith("net/mine_diver/glsl/") || k.contains("/mixin/")) continue;
            ClassNode cn = Asm.read(e.getValue());
            fixGlslClass(cn);
            if (cn.name.equals("net/mine_diver/glsl/Shaders")) guardOptionalTextures(cn);
            List<String> missing = missingRefs(cn);
            if (!missing.isEmpty()) {
                glslCompatible = false;
                log.warn("GLSL shaders turned off for this pack: " + cn.name + " needs " + missing);
            }
            out.put(k, Asm.write(cn, pool));
        }
    }

    /** Known pack differences: e.g. Back2Beta made thirdPersonView (kv.A) an int like later versions. */
    /**
     * The GLSL mod binds /terrain_nh.png and /terrain_s.png (normal and specular maps) every frame.
     * Most texture packs do not have them, and some packs' RenderEngine (e.g. Back2Beta) crash
     * when they reload a texture that does not exist (opening the Texture Packs screen).
     * Only ask the RenderEngine for them when the current texture pack really has the file.
     */
    private void guardOptionalTextures(ClassNode cn) {
        if (!pool.hasField(MC, "D", "Lik;") || !pool.hasField("ik", "a", "Li;")
            || !pool.hasMethod("i", "a", "(Ljava/lang/String;)Ljava/io/InputStream;") || !Asm.hasField(cn, "mc", "L" + MC + ";")) {
            log.warn("  texture pack lookup not found - normal/specular map guard skipped");
            return;
        }
        int n = 0;
        for (MethodNode m : cn.methods) {
            for (AbstractInsnNode insn : m.instructions.toArray()) {
                if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals("ji") && ((MethodInsnNode) insn).name.equals("b")
                    && ((MethodInsnNode) insn).desc.equals("(Ljava/lang/String;)I")) {
                    m.instructions.set(insn, new MethodInsnNode(INVOKESTATIC, cn.name, "bs$optionalTexture", "(Lji;Ljava/lang/String;)I", false));
                    n++;
                }
            }
        }
        if (n == 0) return;
        String G = "betashaders/Glsl";
        MethodNode m = new MethodNode(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, "bs$optionalTexture", "(Lji;Ljava/lang/String;)I", null, null);
        InsnList il = m.instructions;
        LabelNode known = new LabelNode(), load = new LabelNode();
        il.add(new FieldInsnNode(GETSTATIC, cn.name, "mc", "L" + MC + ";"));
        il.add(new FieldInsnNode(GETFIELD, MC, "D", "Lik;"));
        il.add(new FieldInsnNode(GETFIELD, "ik", "a", "Li;"));
        il.add(new VarInsnNode(ASTORE, 2));
        il.add(new VarInsnNode(ALOAD, 2));
        il.add(new VarInsnNode(ALOAD, 1));
        il.add(new MethodInsnNode(INVOKESTATIC, G, "optionalTexture", "(Ljava/lang/Object;Ljava/lang/String;)I", false));
        il.add(new VarInsnNode(ISTORE, 3));
        il.add(new VarInsnNode(ILOAD, 3));
        il.add(new JumpInsnNode(IFGE, known));
        il.add(new VarInsnNode(ALOAD, 1));
        il.add(new VarInsnNode(ALOAD, 2));
        il.add(new VarInsnNode(ALOAD, 1));
        il.add(new MethodInsnNode(INVOKEVIRTUAL, "i", "a", "(Ljava/lang/String;)Ljava/io/InputStream;", false));
        il.add(new MethodInsnNode(INVOKESTATIC, G, "rememberTexture", "(Ljava/lang/String;Ljava/lang/Object;)I", false));
        il.add(new VarInsnNode(ISTORE, 3));
        il.add(known);
        il.add(new VarInsnNode(ILOAD, 3));
        il.add(new JumpInsnNode(IFNE, load));
        il.add(new InsnNode(ICONST_0));
        il.add(new InsnNode(IRETURN));
        il.add(load);
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new VarInsnNode(ALOAD, 1));
        il.add(new MethodInsnNode(INVOKEVIRTUAL, "ji", "b", "(Ljava/lang/String;)I", false));
        il.add(new InsnNode(IRETURN));
        cn.methods.add(m);
        log.info("  shader pack normal/specular maps only loaded when the texture pack has them: " + n);
    }

    private void fixGlslClass(ClassNode cn) {
        String desc = pool.fieldDesc("kv", "A");
        if (!"I".equals(desc)) return;
        boolean changed = false;
        for (FieldNode f : cn.fields) {
            if (f.name.equals("preShadowPassThirdPersonView") && f.desc.equals("Z")) {
                f.desc = "I";
                changed = true;
            }
        }
        for (MethodNode m : cn.methods) {
            for (AbstractInsnNode insn : m.instructions.toArray()) {
                if (insn instanceof FieldInsnNode) {
                    FieldInsnNode f = (FieldInsnNode) insn;
                    if ((f.owner.equals("kv") && f.name.equals("A") && f.desc.equals("Z"))
                        || (f.owner.equals(cn.name) && f.name.equals("preShadowPassThirdPersonView") && f.desc.equals("Z"))) {
                        f.desc = "I";
                        changed = true;
                    }
                }
            }
        }
        if (changed) log.info("  adapted " + cn.name + " to this pack's int thirdPersonView");
    }

    private List<String> missingRefs(ClassNode cn) {
        List<String> missing = new ArrayList<String>();
        for (MethodNode m : cn.methods) {
            for (AbstractInsnNode insn : m.instructions.toArray()) {
                String owner = null, name = null, desc = null;
                boolean field = false;
                if (insn instanceof FieldInsnNode) {
                    FieldInsnNode f = (FieldInsnNode) insn;
                    owner = f.owner; name = f.name; desc = f.desc; field = true;
                } else if (insn instanceof MethodInsnNode) {
                    MethodInsnNode c = (MethodInsnNode) insn;
                    owner = c.owner; name = c.name; desc = c.desc;
                } else if (insn instanceof TypeInsnNode) {
                    String t = ((TypeInsnNode) insn).desc;
                    if (!t.startsWith("[") && isGameClass(t) && !pool.hasClass(t)) missing.add(t);
                    continue;
                } else {
                    continue;
                }
                if (owner.startsWith("[") || !isGameClass(owner)) continue;
                boolean ok = field ? pool.hasField(owner, name, desc) : pool.hasMethod(owner, name, desc);
                if (!ok) missing.add(owner + "." + name + desc);
            }
        }
        return missing;
    }

    static boolean isGameClass(String internalName) {
        return internalName.indexOf('/') < 0 || internalName.startsWith("net/minecraft/");
    }

    /** Shared with the hunger module. */
    static InsnList list(AbstractInsnNode... insns) {
        InsnList l = new InsnList();
        for (AbstractInsnNode i : insns) l.add(i);
        return l;
    }
}
