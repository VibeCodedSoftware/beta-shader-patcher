package betashaders.patcher;

import static org.objectweb.asm.Opcodes.*;

import java.util.ArrayList;
import java.util.List;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Hunger bar module. Like the shader module it only injects small hooks into the pack's
 * own classes (whatever the pack changed in them), and the logic lives in betashaders.Hunger.
 *
 * b1.7.3 names: gs EntityPlayer, dc EntityPlayerSP, ls EntityLiving (Y health, c(I) heal),
 * sn Entity (aI world), fd World (q difficulty), nu NBTTagCompound, vr StatBase (e id),
 * yw ItemFood (+ subclasses), um BlockCake, uq GuiIngame.
 */
final class HungerPatches {
    private static final String H = "betashaders/Hunger";
    private static final String HP = "betashaders/HungerPlayer";
    private final Patcher p;

    HungerPatches(Patcher p) { this.p = p; }

    void apply() {
        p.log.info("Patching hunger bar");
        if (p.pool.hasClass("FoodStats")) throw new Patcher.PatchException("this pack already has a hunger system");
        need(p.pool.hasField("ls", "Y", "I"), "EntityLiving.health (Y)");
        need(p.pool.hasMethod("ls", "c", "(I)V"), "EntityLiving.heal (c)");
        need(p.pool.hasField("sn", "aI", "Lfd;"), "Entity.worldObj (aI)");
        need(p.pool.hasField("fd", "q", "I"), "World.difficultySetting (q)");
        need(p.pool.hasField("vr", "e", "I"), "StatBase.statId (e)");
        for (String[] m : new String[][] {{"a", "(Ljava/lang/String;F)V"}, {"g", "(Ljava/lang/String;)F"}, {"b", "(Ljava/lang/String;)Z"}}) {
            need(p.pool.hasMethod("nu", m[0], m[1]), "NBTTagCompound." + m[0] + m[1]);
        }

        patchPlayer();
        patchStats();
        int food = patchFood();
        report("food items and cake", food, true);
        patchHud();
    }

    // ---- EntityPlayer -------------------------------------------------------------

    private void patchPlayer() {
        ClassNode cn = p.require("gs", "EntityPlayer");
        if (cn.interfaces.contains(HP)) throw new Patcher.PatchException("this pack already contains the hunger module");
        cn.interfaces.add(HP);
        cn.fields.add(new FieldNode(ACC_PUBLIC | ACC_TRANSIENT, "bs$food", "Ljava/lang/Object;", null, null));

        MethodNode m = method("bs$food", "()Ljava/lang/Object;");
        add(m, new VarInsnNode(ALOAD, 0), new FieldInsnNode(GETFIELD, "gs", "bs$food", "Ljava/lang/Object;"), new InsnNode(ARETURN));
        cn.methods.add(m);
        m = method("bs$setFood", "(Ljava/lang/Object;)V");
        add(m, new VarInsnNode(ALOAD, 0), new VarInsnNode(ALOAD, 1), new FieldInsnNode(PUTFIELD, "gs", "bs$food", "Ljava/lang/Object;"), new InsnNode(RETURN));
        cn.methods.add(m);

        // boolean bs$hungerActive(): singleplayer only (not in a multiplayer client world)
        m = method("bs$hungerActive", "()Z");
        String mpWorld = findMultiplayerWorld();
        if (mpWorld != null) {
            LabelNode no = new LabelNode();
            add(m, new VarInsnNode(ALOAD, 0), new FieldInsnNode(GETFIELD, "sn", "aI", "Lfd;"),
                new TypeInsnNode(INSTANCEOF, mpWorld), new JumpInsnNode(IFNE, no),
                new InsnNode(ICONST_1), new InsnNode(IRETURN), no, new InsnNode(ICONST_0), new InsnNode(IRETURN));
        } else {
            p.log.warn("  multiplayer world class not found - hunger also runs on multiplayer clients");
            add(m, new InsnNode(ICONST_1), new InsnNode(IRETURN));
        }
        cn.methods.add(m);

        m = method("bs$health", "()I");
        add(m, new VarInsnNode(ALOAD, 0), new FieldInsnNode(GETFIELD, "ls", "Y", "I"), new InsnNode(IRETURN));
        cn.methods.add(m);
        m = method("bs$heal", "(I)V");
        add(m, new VarInsnNode(ALOAD, 0), new VarInsnNode(ILOAD, 1), new MethodInsnNode(INVOKEVIRTUAL, "gs", "c", "(I)V", false), new InsnNode(RETURN));
        cn.methods.add(m);
        m = method("bs$starve", "(I)V");
        add(m, new VarInsnNode(ALOAD, 0), new InsnNode(ACONST_NULL), new VarInsnNode(ILOAD, 1),
            new MethodInsnNode(INVOKEVIRTUAL, "gs", "a", "(Lsn;I)Z", false), new InsnNode(POP), new InsnNode(RETURN));
        cn.methods.add(m);

        m = method("bs$difficulty", "()I");
        LabelNode noWorld = new LabelNode();
        add(m, new VarInsnNode(ALOAD, 0), new FieldInsnNode(GETFIELD, "sn", "aI", "Lfd;"), new VarInsnNode(ASTORE, 1),
            new VarInsnNode(ALOAD, 1), new JumpInsnNode(IFNULL, noWorld),
            new VarInsnNode(ALOAD, 1), new FieldInsnNode(GETFIELD, "fd", "q", "I"), new InsnNode(IRETURN),
            noWorld, new InsnNode(ICONST_2), new InsnNode(IRETURN));
        cn.methods.add(m);

        m = method("bs$armor", "()I");
        if (p.pool.hasMethod("gs", "P", "()I")) {
            add(m, new VarInsnNode(ALOAD, 0), new MethodInsnNode(INVOKEVIRTUAL, "gs", "P", "()I", false), new InsnNode(IRETURN));
        } else {
            add(m, new InsnNode(ICONST_0), new InsnNode(IRETURN));
        }
        cn.methods.add(m);

        m = method("bs$nbtPut", "(Ljava/lang/Object;Ljava/lang/String;F)V");
        add(m, new VarInsnNode(ALOAD, 1), new TypeInsnNode(CHECKCAST, "nu"), new VarInsnNode(ALOAD, 2), new VarInsnNode(FLOAD, 3),
            new MethodInsnNode(INVOKEVIRTUAL, "nu", "a", "(Ljava/lang/String;F)V", false), new InsnNode(RETURN));
        cn.methods.add(m);
        m = method("bs$nbtGet", "(Ljava/lang/Object;Ljava/lang/String;)F");
        add(m, new VarInsnNode(ALOAD, 1), new TypeInsnNode(CHECKCAST, "nu"), new VarInsnNode(ALOAD, 2),
            new MethodInsnNode(INVOKEVIRTUAL, "nu", "g", "(Ljava/lang/String;)F", false), new InsnNode(FRETURN));
        cn.methods.add(m);
        m = method("bs$nbtHas", "(Ljava/lang/Object;Ljava/lang/String;)Z");
        add(m, new VarInsnNode(ALOAD, 1), new TypeInsnNode(CHECKCAST, "nu"), new VarInsnNode(ALOAD, 2),
            new MethodInsnNode(INVOKEVIRTUAL, "nu", "b", "(Ljava/lang/String;)Z", false), new InsnNode(IRETURN));
        cn.methods.add(m);

        // tick: head of onUpdate (w_)
        MethodNode update = Asm.method(cn, "w_", "()V");
        if (update == null) throw new Patcher.PatchException("EntityPlayer.onUpdate (w_) not found");
        Asm.insertHead(update, Patcher.list(new VarInsnNode(ALOAD, 0), new MethodInsnNode(INVOKESTATIC, H, "tick", "(Ljava/lang/Object;)V", false)));
        report("player tick", 1, true);

        // save / load: the NBT method that writes values is the save one
        int nbt = 0;
        for (String name : new String[] {"a", "b"}) {
            MethodNode io = Asm.method(cn, name, "(Lnu;)V");
            if (io == null) continue;
            final String hook = writesNbt(io) ? "save" : "load";
            nbt += Asm.insertBeforeReturns(io, new Asm.CodeFactory() {
                public InsnList make() {
                    return Patcher.list(new VarInsnNode(ALOAD, 0), new VarInsnNode(ALOAD, 1),
                        new MethodInsnNode(INVOKESTATIC, H, hook, "(Ljava/lang/Object;Ljava/lang/Object;)V", false));
                }
            });
        }
        report("save/load", nbt, true);
        p.save(cn);
    }

    private static boolean writesNbt(MethodNode m) {
        for (AbstractInsnNode i : m.instructions.toArray()) {
            if (i instanceof MethodInsnNode) {
                MethodInsnNode c = (MethodInsnNode) i;
                if (c.owner.equals("nu") && c.name.equals("a") && c.desc.startsWith("(Ljava/lang/String;") && c.desc.endsWith(")V")) return true;
            }
        }
        return false;
    }

    /** The client world used in multiplayer: a World subclass created with the name "MpServer". */
    private String findMultiplayerWorld() {
        for (String k : new ArrayList<String>(p.pool.files.keySet())) {
            if (!k.endsWith(".class")) continue;
            String name = k.substring(0, k.length() - 6);
            if (!"fd".equals(superName(name))) continue;
            ClassNode cn = p.load(name);
            for (MethodNode m : cn.methods) {
                if (!m.name.equals("<init>")) continue;
                for (AbstractInsnNode i : m.instructions.toArray()) {
                    if (i instanceof LdcInsnNode && "MpServer".equals(((LdcInsnNode) i).cst)) return name;
                }
            }
        }
        return null;
    }

    // ---- statistics (walking, jumping, mining, fighting) -------------------------------

    private void patchStats() {
        String owner = p.pool.node("dc") != null && Asm.method(p.load("dc"), "a", "(Lvr;I)V") != null ? "dc" : "gs";
        ClassNode cn = p.load(owner);
        MethodNode m = Asm.method(cn, "a", "(Lvr;I)V");
        if (m == null) throw new Patcher.PatchException("EntityPlayer.addStat (a(vr,int)) not found");
        Asm.insertHead(m, Patcher.list(new VarInsnNode(ALOAD, 0), new VarInsnNode(ALOAD, 1), new FieldInsnNode(GETFIELD, "vr", "e", "I"),
            new VarInsnNode(ILOAD, 2), new MethodInsnNode(INVOKESTATIC, H, "stat", "(Ljava/lang/Object;II)V", false)));
        report("activity tracking (" + owner + ")", 1, true);
        p.save(cn);
    }

    // ---- food -----------------------------------------------------------------------

    private int patchFood() {
        List<String> targets = new ArrayList<String>();
        for (String k : new ArrayList<String>(p.pool.files.keySet())) {
            if (!k.endsWith(".class")) continue;
            String name = k.substring(0, k.length() - 6);
            if (name.equals("yw") || name.equals("um") || extendsClass(name, "yw")) targets.add(name);
        }
        int n = 0;
        for (String name : targets) {
            ClassNode cn = p.load(name);
            int here = 0;
            boolean changed = false;
            for (MethodNode m : cn.methods) {
                boolean eatMethod = m.desc.equals("(Liz;Lfd;Lgs;)Liz;");   // onItemRightClick, also for soups that call super
                if (!callsHeal(m) && !eatMethod) continue;
                for (AbstractInsnNode i : m.instructions.toArray()) {
                    if (i instanceof MethodInsnNode && isHeal((MethodInsnNode) i)) {
                        m.instructions.set(i, new MethodInsnNode(INVOKESTATIC, H, "eat", "(Ljava/lang/Object;I)V", false));
                        here++;
                    } else if (i.getOpcode() == GETFIELD && isPlayer(((FieldInsnNode) i).owner)
                            && ((FieldInsnNode) i).name.equals("Y") && ((FieldInsnNode) i).desc.equals("I")) {
                        m.instructions.set(i, new MethodInsnNode(INVOKESTATIC, H, "fullness", "(Ljava/lang/Object;)I", false));
                        changed = true;
                    }
                }
            }
            if (here > 0 || changed) {
                p.save(cn);
                n += here;
            }
        }
        return n;
    }

    private static boolean callsHeal(MethodNode m) {
        for (AbstractInsnNode i : m.instructions.toArray()) if (i instanceof MethodInsnNode && isHeal((MethodInsnNode) i)) return true;
        return false;
    }

    private static boolean isHeal(MethodInsnNode c) {
        return c.getOpcode() == INVOKEVIRTUAL && isPlayer(c.owner) && c.name.equals("c") && c.desc.equals("(I)V");
    }

    private static boolean isPlayer(String owner) {
        return owner.equals("gs") || owner.equals("dc") || owner.equals("ls");
    }

    private boolean extendsClass(String name, String target) {
        String s = superName(name);
        for (int depth = 0; s != null && depth < 20; depth++) {
            if (s.equals(target)) return true;
            s = superName(s);
        }
        return false;
    }

    private String superName(String name) {
        byte[] b = p.pool.classBytes(name);
        if (b == null) return null;
        try {
            return new ClassReader(b).getSuperName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- HUD ------------------------------------------------------------------------

    private void patchHud() {
        ClassNode cn = p.require("uq", "GuiIngame");
        String mcField = null;
        for (FieldNode f : cn.fields) if (f.desc.equals("L" + Patcher.MC + ";") && (f.access & ACC_STATIC) == 0) mcField = f.name;
        String playerDesc = p.pool.fieldDesc(Patcher.MC, "h");
        MethodNode m = Asm.method(cn, "a", "(FZII)V");
        if (mcField == null || playerDesc == null || m == null) throw new Patcher.PatchException("GuiIngame.renderGameOverlay not found");
        final String mf = mcField, pd = playerDesc;
        int n = Asm.insertBeforeReturns(m, new Asm.CodeFactory() {
            public InsnList make() {
                return Patcher.list(new VarInsnNode(ALOAD, 0), new FieldInsnNode(GETFIELD, "uq", mf, "L" + Patcher.MC + ";"),
                    new FieldInsnNode(GETFIELD, Patcher.MC, "h", pd),
                    new MethodInsnNode(INVOKESTATIC, H, "renderHud", "(Ljava/lang/Object;)V", false));
            }
        });
        report("hunger bar on the HUD", n, true);
        p.save(cn);
    }

    // ---- helpers --------------------------------------------------------------------

    private static MethodNode method(String name, String desc) {
        return new MethodNode(ACC_PUBLIC, name, desc, null, null);
    }

    private static void add(MethodNode m, AbstractInsnNode... insns) {
        for (AbstractInsnNode i : insns) m.instructions.add(i);
    }

    private void need(boolean ok, String what) {
        if (!ok) throw new Patcher.PatchException("this pack has no " + what);
    }

    private void report(String what, int count, boolean required) {
        if (count > 0) p.log.info("  " + what + ": " + count);
        else if (required) throw new Patcher.PatchException("could not find " + what + " - this pack changed it too much");
    }
}
