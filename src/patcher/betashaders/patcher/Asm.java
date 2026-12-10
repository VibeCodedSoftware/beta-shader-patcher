package betashaders.patcher;

import java.util.ArrayList;
import java.util.List;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Small bytecode helpers, a "mini mixin" for the patcher. */
final class Asm implements Opcodes {
    static final String HOOKS = "betashaders/Hooks";

    interface CallMatcher {
        boolean matches(MethodInsnNode call);
    }

    /** What int the pre/post hooks receive. */
    static abstract class Arg {
        abstract void emit(InsnList il, int[] slots);

        static final Arg NONE = new Arg() {
            void emit(InsnList il, int[] slots) { il.add(new InsnNode(ICONST_0)); }
        };

        /** An int argument of the wrapped call (index among the call's own arguments). */
        static Arg param(final int index) {
            return new Arg() {
                void emit(InsnList il, int[] slots) { il.add(new VarInsnNode(ILOAD, slots[index])); }
            };
        }

        /** An int field read from an object argument of the wrapped call. */
        static Arg fieldOf(final int index, final String owner, final String name) {
            return new Arg() {
                void emit(InsnList il, int[] slots) {
                    il.add(new VarInsnNode(ALOAD, slots[index]));
                    il.add(new FieldInsnNode(GETFIELD, owner, name, "I"));
                }
            };
        }
    }

    static ClassNode read(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, ClassReader.SKIP_FRAMES);
        return cn;
    }

    /** Writes a class, recomputing stack frames with the pack's own class hierarchy. */
    static byte[] write(ClassNode cn, final ClassPool pool) {
        if (cn.version >= V1_7) {
            ClassWriter w = new PoolWriter(ClassWriter.COMPUTE_FRAMES, pool);
            cn.accept(w);
            return w.toByteArray();
        }
        try {
            ClassWriter w = new PoolWriter(ClassWriter.COMPUTE_FRAMES, pool);
            cn.accept(w);
            return w.toByteArray();
        } catch (RuntimeException e) {
            // Very old bytecode (jsr/ret): Java 5 class files need no frames at all.
            cn.version = V1_5;
            ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            cn.accept(w);
            return w.toByteArray();
        }
    }

    static final class PoolWriter extends ClassWriter {
        private final ClassPool pool;

        PoolWriter(int flags, ClassPool pool) {
            super(flags);
            this.pool = pool;
        }

        @Override
        protected String getCommonSuperClass(String a, String b) {
            if (a.equals(b)) return a;
            if (pool.isInterface(a) || pool.isInterface(b)) return "java/lang/Object";
            List<String> chain = new ArrayList<String>();
            for (String c = a; c != null; c = pool.superName(c)) chain.add(c);
            for (String c = b; c != null; c = pool.superName(c)) if (chain.contains(c)) return c;
            return "java/lang/Object";
        }
    }

    static MethodNode method(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m;
        return null;
    }

    static boolean hasField(ClassNode cn, String name, String desc) {
        for (org.objectweb.asm.tree.FieldNode f : cn.fields) if (f.name.equals(name) && f.desc.equals(desc)) return true;
        return false;
    }

    static void pushInt(InsnList il, int v) {
        if (v >= -1 && v <= 5) il.add(new InsnNode(ICONST_0 + v));
        else if (v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE) il.add(new IntInsnNode(BIPUSH, v));
        else if (v >= Short.MIN_VALUE && v <= Short.MAX_VALUE) il.add(new IntInsnNode(SIPUSH, v));
        else il.add(new LdcInsnNode(v));
    }

    static void pushFloat(InsnList il, float v) {
        if (v == 0f) il.add(new InsnNode(FCONST_0));
        else if (v == 1f) il.add(new InsnNode(FCONST_1));
        else if (v == 2f) il.add(new InsnNode(FCONST_2));
        else il.add(new LdcInsnNode(v));
    }

    static void insertHead(MethodNode m, InsnList code) {
        m.instructions.insert(code);
    }

    /** Inserts a copy of the code produced by the factory before every return instruction. */
    static int insertBeforeReturns(MethodNode m, CodeFactory f) {
        int n = 0;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            int op = insn.getOpcode();
            if (op >= IRETURN && op <= RETURN) {
                m.instructions.insertBefore(insn, f.make());
                n++;
            }
        }
        return n;
    }

    interface CodeFactory {
        InsnList make();
    }

    /** Redirects a static-compatible call (same stack shape) to a new owner/name. */
    static int redirect(MethodNode m, String owner, String name, String desc, String newOwner, String newName) {
        int n = 0;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode c = (MethodInsnNode) insn;
                if (c.owner.equals(owner) && c.name.equals(name) && c.desc.equals(desc)) {
                    c.owner = newOwner;
                    c.name = newName;
                    c.setOpcode(INVOKESTATIC);
                    c.itf = false;
                    n++;
                }
            }
        }
        return n;
    }

    /**
     * Wraps every call matching {@code matcher} inside {@code m} with
     * {@code Hooks.pre(hook, arg)} / {@code Hooks.post(hook, arg)}. When pre returns false the
     * call is skipped and {@code defaultValue} is returned instead.
     */
    static int wrapCalls(ClassNode cn, MethodNode m, CallMatcher matcher, int hook, Arg arg, int defaultValue) {
        int n = 0;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (call.name.startsWith("bs$") || !matcher.matches(call)) continue;
            MethodNode w = wrapper(cn, call, hook, arg, defaultValue);
            m.instructions.set(call, new MethodInsnNode(INVOKESTATIC, cn.name, w.name, w.desc, false));
            n++;
        }
        return n;
    }

    static CallMatcher call(final String owner, final String name, final String desc) {
        return new CallMatcher() {
            public boolean matches(MethodInsnNode c) {
                return c.owner.equals(owner) && c.name.equals(name) && c.desc.equals(desc);
            }
        };
    }

    private static MethodNode wrapper(ClassNode cn, MethodInsnNode call, int hook, Arg arg, int defaultValue) {
        boolean isStatic = call.getOpcode() == INVOKESTATIC;
        Type[] args = Type.getArgumentTypes(call.desc);
        Type ret = Type.getReturnType(call.desc);
        List<Type> params = new ArrayList<Type>();
        if (!isStatic) params.add(Type.getObjectType(call.owner));
        for (Type t : args) params.add(t);
        String desc = Type.getMethodDescriptor(ret, params.toArray(new Type[0]));
        String name = "bs$wrap" + hook + "_" + Integer.toHexString((call.owner + call.name + call.desc).hashCode() & 0xffffff);

        MethodNode existing = method(cn, name, desc);
        if (existing != null) return existing;

        MethodNode w = new MethodNode(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, name, desc, null, null);
        InsnList il = w.instructions;
        int[] slots = new int[args.length];
        int slot = isStatic ? 0 : 1;
        for (int i = 0; i < args.length; i++) {
            slots[i] = slot;
            slot += args[i].getSize();
        }
        int resultSlot = slot;

        pushInt(il, hook);
        arg.emit(il, slots);
        il.add(new MethodInsnNode(INVOKESTATIC, HOOKS, "pre", "(II)Z", false));
        LabelNode doCall = new LabelNode();
        il.add(new JumpInsnNode(IFNE, doCall));
        switch (ret.getSort()) {
            case Type.VOID: il.add(new InsnNode(RETURN)); break;
            case Type.FLOAT: il.add(new InsnNode(FCONST_0)); il.add(new InsnNode(FRETURN)); break;
            case Type.LONG: il.add(new InsnNode(LCONST_0)); il.add(new InsnNode(LRETURN)); break;
            case Type.DOUBLE: il.add(new InsnNode(DCONST_0)); il.add(new InsnNode(DRETURN)); break;
            case Type.OBJECT: case Type.ARRAY: il.add(new InsnNode(ACONST_NULL)); il.add(new InsnNode(ARETURN)); break;
            default: pushInt(il, defaultValue); il.add(new InsnNode(IRETURN)); break;
        }
        il.add(doCall);
        if (!isStatic) il.add(new VarInsnNode(ALOAD, 0));
        for (int i = 0; i < args.length; i++) il.add(new VarInsnNode(args[i].getOpcode(ILOAD), slots[i]));
        il.add(new MethodInsnNode(call.getOpcode(), call.owner, call.name, call.desc, call.itf));
        if (ret.getSort() != Type.VOID) il.add(new VarInsnNode(ret.getOpcode(ISTORE), resultSlot));
        pushInt(il, hook);
        arg.emit(il, slots);
        il.add(new MethodInsnNode(INVOKESTATIC, HOOKS, "post", "(II)V", false));
        if (ret.getSort() != Type.VOID) {
            il.add(new VarInsnNode(ret.getOpcode(ILOAD), resultSlot));
            il.add(new InsnNode(ret.getOpcode(IRETURN)));
        } else {
            il.add(new InsnNode(RETURN));
        }
        cn.methods.add(w);
        return w;
    }
}
