package betashaders.patcher;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * The game exactly as MultiMC will build it: vanilla jar, then every enabled
 * jar mod in order (later files win), META-INF removed.
 */
final class ClassPool {
    final Map<String, byte[]> files = new LinkedHashMap<String, byte[]>();
    /** Extra classes (our runtime) that are only used for hierarchy lookups. */
    final Map<String, byte[]> extra = new HashMap<String, byte[]>();
    private final Map<String, ClassNode> nodes = new HashMap<String, ClassNode>();

    void addJar(File jar) throws IOException {
        InputStream in = new FileInputStream(jar);
        try {
            addZip(in);
        } finally {
            in.close();
        }
    }

    void addZip(InputStream raw) throws IOException {
        ZipInputStream z = new ZipInputStream(raw);
        ZipEntry e;
        while ((e = z.getNextEntry()) != null) {
            if (e.isDirectory() || e.getName().startsWith("META-INF/")) continue;
            files.put(e.getName(), readAll(z));
            nodes.remove(e.getName());
        }
    }

    byte[] classBytes(String internalName) {
        byte[] b = files.get(internalName + ".class");
        return b != null ? b : extra.get(internalName + ".class");
    }

    boolean hasClass(String internalName) {
        return classBytes(internalName) != null;
    }

    /** Name of a non-static field of the given type in the class, or null. */
    String fieldDescOfType(String owner, String desc) {
        ClassNode cn = node(owner);
        if (cn == null) return null;
        for (org.objectweb.asm.tree.FieldNode f : cn.fields) if (f.desc.equals(desc)) return f.name;
        return null;
    }

    void clearCache() {
        nodes.clear();
    }

    /** Read-only parsed view (cached). */
    ClassNode node(String internalName) {
        String key = internalName + ".class";
        ClassNode cn = nodes.get(key);
        if (cn == null) {
            byte[] b = classBytes(internalName);
            if (b == null) return null;
            cn = new ClassNode();
            new ClassReader(b).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            nodes.put(key, cn);
        }
        return cn;
    }

    String superName(String internalName) {
        ClassNode cn = node(internalName);
        if (cn != null) return cn.superName;
        Class<?> c = jdkClass(internalName);
        if (c == null || c.getSuperclass() == null) return internalName.equals("java/lang/Object") ? null : "java/lang/Object";
        return c.getSuperclass().getName().replace('.', '/');
    }

    boolean isInterface(String internalName) {
        ClassNode cn = node(internalName);
        if (cn != null) return (cn.access & Opcodes.ACC_INTERFACE) != 0;
        Class<?> c = jdkClass(internalName);
        return c != null && c.isInterface();
    }

    /** Field lookup through the superclass chain. */
    boolean hasField(String owner, String name, String desc) {
        for (String c = owner; c != null; c = superName(c)) {
            ClassNode cn = node(c);
            if (cn == null) return jdkClass(c) != null && !c.equals(owner);
            for (FieldNode f : cn.fields) if (f.name.equals(name) && f.desc.equals(desc)) return true;
        }
        return false;
    }

    /** Method lookup through the superclass chain (interfaces are not searched). */
    boolean hasMethod(String owner, String name, String desc) {
        for (String c = owner; c != null; c = superName(c)) {
            ClassNode cn = node(c);
            if (cn == null) return jdkClass(c) != null && !c.equals(owner);
            for (MethodNode m : cn.methods) if (m.name.equals(name) && m.desc.equals(desc)) return true;
        }
        return false;
    }

    String fieldDesc(String owner, String name) {
        for (String c = owner; c != null; c = superName(c)) {
            ClassNode cn = node(c);
            if (cn == null) return null;
            for (FieldNode f : cn.fields) if (f.name.equals(name)) return f.desc;
        }
        return null;
    }

    private static Class<?> jdkClass(String internalName) {
        if (!(internalName.startsWith("java/") || internalName.startsWith("javax/"))) return null;
        try {
            return Class.forName(internalName.replace('/', '.'), false, ClassLoader.getSystemClassLoader());
        } catch (Throwable t) {
            return null;
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
