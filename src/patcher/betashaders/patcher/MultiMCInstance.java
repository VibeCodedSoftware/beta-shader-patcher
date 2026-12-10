package betashaders.patcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** A MultiMC / Prism instance folder: reading its jar mods and installing ours the same way "Add to Minecraft.jar" does. */
final class MultiMCInstance {
    /** Fixed id so re-running the patcher replaces the previous install instead of stacking. */
    static final String ID = "be7a5ade-0b17-4c73-9a17-0000b1730001";
    static final String UID = "org.multimc.jarmod." + ID;
    static final String NAME = "Beta Shader Patcher";

    final File dir;
    final File packFile;
    Map<String, Object> pack;

    MultiMCInstance(File dir) throws IOException {
        this.dir = dir;
        this.packFile = new File(dir, "mmc-pack.json");
        if (!packFile.isFile()) throw new IOException(dir + " is not a MultiMC instance (no mmc-pack.json)");
        reload();
    }

    @SuppressWarnings("unchecked")
    void reload() throws IOException {
        pack = (Map<String, Object>) MiniJson.parse(read(packFile));
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> components() {
        Object c = pack.get("components");
        return c instanceof List ? (List<Map<String, Object>>) c : new ArrayList<Map<String, Object>>();
    }

    String name() {
        File cfg = new File(dir, "instance.cfg");
        try {
            for (String line : read(cfg).split("\r?\n")) if (line.startsWith("name=")) return line.substring(5).trim();
        } catch (IOException ignored) { }
        return dir.getName();
    }

    String minecraftVersion() {
        for (Map<String, Object> c : components()) if ("net.minecraft".equals(c.get("uid"))) return String.valueOf(c.get("version"));
        return null;
    }

    boolean hasComponent(String uid) {
        for (Map<String, Object> c : components()) {
            if (uid.equals(c.get("uid")) && !Boolean.TRUE.equals(c.get("disabled"))) return true;
        }
        return false;
    }

    File gameDir() {
        File a = new File(dir, ".minecraft");
        File b = new File(dir, "minecraft");
        return !a.isDirectory() && b.isDirectory() ? b : a;
    }

    /** Enabled jar mods in load order, excluding ours. */
    @SuppressWarnings("unchecked")
    List<File> jarMods() throws IOException {
        List<File> result = new ArrayList<File>();
        for (Map<String, Object> c : components()) {
            String uid = String.valueOf(c.get("uid"));
            if (!uid.startsWith("org.multimc.jarmod.") || uid.equals(UID) || Boolean.TRUE.equals(c.get("disabled"))) continue;
            File patch = new File(dir, "patches/" + uid + ".json");
            if (!patch.isFile()) throw new IOException("missing " + patch);
            Map<String, Object> p = (Map<String, Object>) MiniJson.parse(read(patch));
            Object mods = p.get("jarMods");
            if (!(mods instanceof List)) continue;
            for (Object o : (List<Object>) mods) {
                Map<String, Object> jm = (Map<String, Object>) o;
                Object fn = jm.get("MMC-filename");
                if (fn == null) continue;
                File f = new File(dir, "jarmods/" + fn);
                if (!f.isFile()) throw new IOException("jar mod file missing: " + f);
                result.add(f);
            }
        }
        return result;
    }

    /** Finds libraries/com/mojang/minecraft/<v>/minecraft-<v>-client.jar above the instance folder. */
    File vanillaJar() {
        String v = minecraftVersion();
        if (v == null) return null;
        String rel = "libraries/com/mojang/minecraft/" + v + "/minecraft-" + v + "-client.jar";
        for (File d = dir.getAbsoluteFile(); d != null; d = d.getParentFile()) {
            File f = new File(d, rel);
            if (f.isFile()) return f;
        }
        return null;
    }

    /** Writes the jar mod, its patch file and the component entry (always last, so it wins over the pack). */
    void install(Map<String, byte[]> jarMod) throws IOException {
        File jarDir = new File(dir, "jarmods");
        File patchDir = new File(dir, "patches");
        jarDir.mkdirs();
        patchDir.mkdirs();
        writeZip(new File(jarDir, ID + ".jar"), jarMod);

        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("MMC-displayname", NAME);
        entry.put("MMC-filename", ID + ".jar");
        entry.put("MMC-hint", "local");
        entry.put("name", "org.multimc.jarmods:" + ID + ":1");
        List<Object> mods = new ArrayList<Object>();
        mods.add(entry);
        Map<String, Object> patch = new LinkedHashMap<String, Object>();
        patch.put("formatVersion", 1L);
        patch.put("jarMods", mods);
        patch.put("name", NAME + " (jar mod)");
        patch.put("uid", UID);
        write(new File(patchDir, UID + ".json"), MiniJson.write(patch));

        File backup = new File(dir, "mmc-pack.json.before-betashaders");
        if (!backup.exists()) write(backup, read(packFile));
        List<Map<String, Object>> comps = components();
        for (int k = comps.size() - 1; k >= 0; k--) if (UID.equals(comps.get(k).get("uid"))) comps.remove(k);
        Map<String, Object> comp = new LinkedHashMap<String, Object>();
        comp.put("cachedName", NAME + " (jar mod)");
        comp.put("uid", UID);
        comps.add(comp);
        pack.put("components", comps);
        write(packFile, MiniJson.write(pack));
    }

    static void writeZip(File f, Map<String, byte[]> entries) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp));
        try {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue());
                z.closeEntry();
            }
        } finally {
            z.close();
        }
        if (f.exists() && !f.delete()) throw new IOException("cannot replace " + f + " (is the game running?)");
        if (!tmp.renameTo(f)) throw new IOException("cannot write " + f);
    }

    static String read(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            return new String(ClassPool.readAll(in), "UTF-8");
        } finally {
            in.close();
        }
    }

    static void write(File f, String s) throws IOException {
        write(f, s.getBytes("UTF-8"));
    }

    static void write(File f, byte[] b) throws IOException {
        f.getParentFile().mkdirs();
        OutputStream out = new FileOutputStream(f);
        try {
            out.write(b);
        } finally {
            out.close();
        }
    }
}
