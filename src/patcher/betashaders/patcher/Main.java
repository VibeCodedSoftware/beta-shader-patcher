package betashaders.patcher;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Beta Shader Patcher.
 *
 * GUI:  java -jar BetaShaderPatcher.jar
 * CLI:  java -jar BetaShaderPatcher.jar --instance "path/to/instance" --install [--shaders pack.zip]
 *       java -jar BetaShaderPatcher.jar --instance "path/to/instance" --zip out.zip
 *       java -jar BetaShaderPatcher.jar --vanilla minecraft.jar --jarmod pack.jar [--jarmod more.jar] --zip out.zip
 * Modules: --no-shaders, --no-hunger
 */
public final class Main {
    public static final String VERSION = "1.1.1";

    private Main() { }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            gui();
            return;
        }
        File instance = null, vanilla = null, zip = null, shaderPack = null;
        List<File> jarmods = new ArrayList<File>();
        boolean install = false, shaders = true, hunger = true;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--instance")) instance = new File(args[++i]);
            else if (a.equals("--vanilla")) vanilla = new File(args[++i]);
            else if (a.equals("--jarmod")) jarmods.add(new File(args[++i]));
            else if (a.equals("--zip")) zip = new File(args[++i]);
            else if (a.equals("--shaders")) shaderPack = new File(args[++i]);
            else if (a.equals("--install")) install = true;
            else if (a.equals("--no-shaders")) shaders = false;
            else if (a.equals("--no-hunger")) hunger = false;
            else if (a.equals("--help") || a.equals("-h")) { usage(); return; }
            else { System.err.println("unknown option " + a); usage(); System.exit(2); }
        }
        Patcher.Log log = consoleLog();
        try {
            if (instance != null) {
                run(new MultiMCInstance(instance), vanilla, shaders, hunger, install, zip, shaderPack, log);
            } else if (vanilla != null && zip != null) {
                ClassPool pool = new ClassPool();
                pool.addJar(vanilla);
                for (File j : jarmods) pool.addJar(j);
                Map<String, byte[]> mod = new Patcher(pool, log).run(shaders, hunger);
                MultiMCInstance.writeZip(zip, mod);
                log.info("Wrote " + zip.getAbsolutePath());
            } else {
                usage();
                System.exit(2);
            }
        } catch (Patcher.PatchException e) {
            log.warn("FAILED: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void usage() {
        System.out.println("Beta Shader Patcher " + VERSION + "\n"
            + "  (no arguments)                 open the window\n"
            + "  --instance <dir>               MultiMC/Prism instance folder\n"
            + "  --install                      install into that instance (like Add to Minecraft.jar, kept last)\n"
            + "  --zip <file>                   write the jar mod zip instead, to add with Add to Minecraft.jar\n"
            + "  --shaders <zip|dir>            copy a GLSL shader pack (e.g. SEUS) into the instance\n"
            + "  --vanilla <jar> --jarmod <jar> patch without MultiMC (jar mods in load order)\n"
            + "  --no-shaders / --no-hunger     leave a module out");
    }

    static Patcher.Log consoleLog() {
        return new Patcher.Log() {
            public void info(String s) { System.out.println(s); }
            public void warn(String s) { System.out.println("WARNING: " + s); }
        };
    }

    /**
     * The patcher works on packs that keep the game's original (obfuscated) class names, like
     * Back2Beta. Packs that rebuild the game with other names would be "patched" without effect.
     */
    static void checkSupported(MultiMCInstance inst, ClassPool pool) {
        if (inst != null && (inst.hasComponent("net.fabricmc.fabric-loader") || inst.hasComponent("babric"))) {
            throw new Patcher.PatchException("this is a Fabric/Babric instance - jar mods are not used there. "
                + "Use Fabric mods instead (the GLSL Shaders mod exists for Babric).");
        }
        String desc = pool.fieldDescOfType(Patcher.MC, "Lpx;");
        if (desc == null) {
            String why = pool.hasClass("net/minecraft/src/EntityRenderer")
                ? "it is a deobfuscated (MCP-named) rebuild of the game, e.g. Beta Recrafted"
                : "it replaces the game's renderer with its own code, e.g. Better Than Adventure";
            throw new Patcher.PatchException("this pack is not supported: " + why
                + ". Only packs that keep the original b1.7.3 class names (like Back2Beta) work.");
        }
    }

    static void run(MultiMCInstance inst, File vanilla, boolean shaders, boolean hunger, boolean install,
                    File zip, File shaderPack, Patcher.Log log) throws IOException {
        log.info("Instance: " + inst.name() + "  (" + inst.dir + ")");
        String v = inst.minecraftVersion();
        if (!"b1.7.3".equals(v)) throw new Patcher.PatchException("only Minecraft b1.7.3 instances are supported (this one is " + v + ")");
        if (vanilla == null) vanilla = inst.vanillaJar();
        if (vanilla == null) {
            throw new Patcher.PatchException("vanilla minecraft-b1.7.3-client.jar not found under the launcher's libraries folder. "
                + "Launch the instance once, or pass --vanilla <jar>");
        }
        ClassPool pool = new ClassPool();
        pool.addJar(vanilla);
        List<File> mods = inst.jarMods();
        for (File f : mods) {
            log.info("Jar mod: " + f.getName());
            pool.addJar(f);
        }
        if (mods.isEmpty()) log.info("No jar mods: patching plain b1.7.3");
        checkSupported(inst, pool);
        for (String s : inst.skipped) {
            log.warn("Ignoring jar mod " + s + (install ? " - it will be turned off" : " - remove it from the instance"));
        }
        if (inst.hasComponent("net.fabricmc.fabric-loader")) {
            log.warn("This is a Fabric instance. That works, but do not also keep the Fabric GLSL mod in mods/.");
        }
        if (hunger && pool.hasClass("FoodStats")) {
            log.warn("This pack already has a hunger system (FoodStats) - hunger module skipped.");
            hunger = false;
        }

        Map<String, byte[]> mod = new Patcher(pool, log).run(shaders, hunger);

        if (zip != null) {
            MultiMCInstance.writeZip(zip, mod);
            log.info("Wrote " + zip.getAbsolutePath());
            log.info("In MultiMC: Edit Instance > Version > Add to Minecraft.jar > pick that zip. Keep it at the bottom of the list.");
        }
        if (install) {
            inst.install(mod);
            log.info("Installed into " + inst.dir + " (jar mod '" + MultiMCInstance.NAME + "', last in the list)");
        }
        if (shaders && (install || shaderPack != null)) {
            File game = inst.gameDir();
            if (shaderPack != null) importShaderPack(shaderPack, game, log);
            installWaterAddon(game, log);
            disableFabricGlsl(game, install, log);
        }
        log.info("Done.");
    }

    // ---- shader pack handling -------------------------------------------------

    private static final String[] PACK_MARKERS = {"gbuffers_terrain.vsh", "final.fsh", "composite.fsh"};

    /** Copies the GLSL "shaders" folder out of a zip (e.g. a whole exported instance) or folder. */
    static void importShaderPack(File src, File gameDir, Patcher.Log log) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<String, byte[]>();
        if (src.isDirectory()) {
            File d = src;
            if (!isPackDir(d)) d = new File(src, "shaders");
            if (!isPackDir(d)) d = new File(src, ".minecraft/shaders");
            if (!isPackDir(d)) throw new Patcher.PatchException("no GLSL shader pack (final.fsh etc.) found in " + src);
            File[] list = d.listFiles();
            if (list != null) for (File f : list) if (f.isFile()) files.put(f.getName(), readFile(f));
        } else {
            Map<String, byte[]> all = new LinkedHashMap<String, byte[]>();
            InputStream in = new FileInputStream(src);
            try {
                ZipInputStream z = new ZipInputStream(in);
                ZipEntry e;
                while ((e = z.getNextEntry()) != null) if (!e.isDirectory()) all.put(e.getName().replace('\\', '/'), ClassPool.readAll(z));
            } finally {
                in.close();
            }
            String best = null;
            for (String name : all.keySet()) {
                for (String m : PACK_MARKERS) {
                    if (name.equals(m) || name.endsWith("/" + m)) {
                        String prefix = name.substring(0, name.length() - m.length());
                        boolean preferred = prefix.endsWith(".minecraft/shaders/") || prefix.equals("shaders/");
                        if (best == null || (preferred && !best.endsWith("shaders/"))) best = prefix;
                    }
                }
            }
            if (best == null) throw new Patcher.PatchException("no GLSL shader pack (final.fsh etc.) found in " + src);
            for (Map.Entry<String, byte[]> e : all.entrySet()) {
                String n = e.getKey();
                if (n.startsWith(best) && n.indexOf('/', best.length()) < 0) files.put(n.substring(best.length()), e.getValue());
            }
            log.info("Shader pack found in " + src.getName() + " at '" + best + "'");
        }
        enableEffects(files, log);
        File target = new File(gameDir, "shaders");
        if (target.exists()) {
            File backup = new File(gameDir, "shaders.backup-" + new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date()));
            if (!target.renameTo(backup)) throw new IOException("could not back up " + target);
            log.info("Old shaders folder kept as " + backup.getName());
        }
        for (Map.Entry<String, byte[]> e : files.entrySet()) MultiMCInstance.write(new File(target, e.getKey()), e.getValue());
        log.info("Copied " + files.size() + " shader files to " + target);
    }

    /** Turns on god rays and bloom and darkens shadows in SEUS-style packs (only exact option lines are touched). */
    static void enableEffects(Map<String, byte[]> files, Patcher.Log log) throws IOException {
        String[][] edits = {
            {"final.fsh", "//#define GODRAYS\n", "#define GODRAYS\n"},
            {"final.fsh", "//#define BLOOM\n", "#define BLOOM\n"},
            {"final.fsh", "//#define BLOOM_AMOUNT ", "#define BLOOM_AMOUNT "},
            {"final.fsh", "//#define BLOOM_RANGE ", "#define BLOOM_RANGE "},
            {"composite.fsh", "#define SHADOW_DARKNESS 1.10 ", "#define SHADOW_DARKNESS 1.50 "},
            // the GLSL mod sets worldTime as an int; a float declaration is a GL error every frame once god rays use it
            {"final.fsh", "uniform float worldTime;", "uniform int worldTime;"},
        };
        int n = 0;
        for (String[] e : edits) {
            byte[] b = files.get(e[0]);
            if (b == null) continue;
            String s = new String(b, "ISO-8859-1");
            String t = s.replace(e[1], e[2]).replace(e[1].replace("\n", "\r\n"), e[2].replace("\n", "\r\n"));
            if (!t.equals(s)) { files.put(e[0], t.getBytes("ISO-8859-1")); n++; }
        }
        if (n > 0) log.info("Turned on god rays, bloom and darker shadows in the shader pack (" + n + " options)");
    }

    private static boolean isPackDir(File d) {
        if (!d.isDirectory()) return false;
        for (String m : PACK_MARKERS) if (new File(d, m).isFile()) return true;
        return false;
    }

    /** Replaces the pack's gbuffers_water with the reflection-aware one (original kept as .orig). */
    static void installWaterAddon(File gameDir, Patcher.Log log) throws IOException {
        File shaders = new File(gameDir, "shaders");
        if (!shaders.isDirectory()) {
            log.info("No GLSL shader pack in this instance - water reflections still work on their own.");
            return;
        }
        Map<String, byte[]> payload = Patcher.payload();
        for (String n : new String[] {"gbuffers_water.vsh", "gbuffers_water.fsh"}) {
            File f = new File(shaders, n);
            File orig = new File(shaders, n + ".orig");
            if (f.isFile() && !orig.exists() && !MultiMCInstance.read(f).contains("Beta Shader Patcher")) {
                if (!f.renameTo(orig)) throw new IOException("could not back up " + f);
            }
            MultiMCInstance.write(f, payload.get("addon/" + n));
        }
        log.info("Water reflections wired into the shader pack (gbuffers_water)");
    }

    static void disableFabricGlsl(File gameDir, boolean doIt, Patcher.Log log) {
        File[] mods = new File(gameDir, "mods").listFiles();
        if (mods == null) return;
        for (File f : mods) {
            String n = f.getName().toLowerCase();
            if (n.endsWith(".jar") && (n.startsWith("glsl") )) {
                if (doIt && f.renameTo(new File(f.getPath() + ".disabled"))) {
                    log.warn("Disabled " + f.getName() + " in mods/ (now built in). Renamed to .disabled");
                } else {
                    log.warn("Remove " + f.getName() + " from mods/ - it is built in now and would apply twice");
                }
            }
        }
    }

    private static byte[] readFile(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            return ClassPool.readAll(in);
        } finally {
            in.close();
        }
    }

    // ---- GUI ------------------------------------------------------------------

    static List<File> findInstances() {
        List<File> roots = new ArrayList<File>();
        try {
            File jar = new File(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            for (File d = jar.getParentFile(); d != null; d = d.getParentFile()) {
                roots.add(new File(d, "instances"));
                roots.add(new File(d, "MultiMC/instances"));
            }
        } catch (Exception ignored) { }
        String appdata = System.getenv("APPDATA");
        if (appdata != null) {
            roots.add(new File(appdata, "PrismLauncher/instances"));
            roots.add(new File(appdata, "MultiMC/instances"));
        }
        String home = System.getProperty("user.home");
        roots.add(new File(home, ".local/share/PrismLauncher/instances"));
        roots.add(new File(home, "Library/Application Support/PrismLauncher/instances"));
        List<File> found = new ArrayList<File>();
        for (File r : roots) {
            File[] kids = r.listFiles();
            if (kids == null) continue;
            for (File k : kids) {
                if (new File(k, "mmc-pack.json").isFile() && !found.contains(k.getAbsoluteFile())) found.add(k.getAbsoluteFile());
            }
        }
        return found;
    }

    private static void gui() {
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) { }
        SwingUtilities.invokeLater(new Runnable() {
            public void run() { new Window().show(); }
        });
    }

    static final class Window {
        final JFrame frame = new JFrame("Beta Shader Patcher " + VERSION);
        final JComboBox<String> instance = new JComboBox<String>();
        final JTextField shaderPack = new JTextField();
        final JCheckBox shaders = new JCheckBox("Water reflections + GLSL shader support", true);
        final JCheckBox hunger = new JCheckBox("Hunger bar (food fills a hunger bar instead of healing)", true);
        final JTextArea log = new JTextArea(14, 70);
        final JButton install = new JButton("Install into instance");
        final JButton zip = new JButton("Save zip for \"Add to Minecraft.jar\"...");

        void show() {
            instance.setEditable(true);
            for (File f : findInstances()) instance.addItem(f.getPath());
            log.setEditable(false);
            log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

            JPanel form = new JPanel(new GridBagLayout());
            form.setBorder(BorderFactory.createEmptyBorder(10, 10, 6, 10));
            GridBagConstraints c = new GridBagConstraints();
            c.insets = new Insets(3, 3, 3, 3);
            c.fill = GridBagConstraints.HORIZONTAL;
            row(form, c, 0, "Instance folder:", instance, browse(true));
            row(form, c, 1, "Shader pack (optional):", shaderPack, browse(false));
            c.gridx = 1; c.gridy = 2; c.gridwidth = 2; form.add(shaders, c);
            c.gridy = 3; form.add(hunger, c);
            JPanel buttons = new JPanel();
            buttons.add(install);
            buttons.add(zip);
            c.gridy = 4; form.add(buttons, c);
            JLabel hint = new JLabel("<html>The shader pack can be a folder or any zip that contains a <i>shaders</i> folder "
                + "(for example your exported Fabric GLSL instance). In game: F7 water, F8 shaders, F9 quality.</html>");
            hint.setPreferredSize(new Dimension(560, 40));
            c.gridx = 0; c.gridy = 5; c.gridwidth = 3; form.add(hint, c);

            install.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) { work(true, null); }
            });
            zip.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    JFileChooser fc = new JFileChooser();
                    fc.setSelectedFile(new File("BetaShaders-jarmod.zip"));
                    if (fc.showSaveDialog(frame) == JFileChooser.APPROVE_OPTION) work(false, fc.getSelectedFile());
                }
            });

            frame.getContentPane().add(form, BorderLayout.NORTH);
            frame.getContentPane().add(new JScrollPane(log), BorderLayout.CENTER);
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            append("Pick your instance, then Install. Close the game first.\n");
        }

        private void row(JPanel p, GridBagConstraints c, int y, String label, java.awt.Component field, JButton b) {
            c.gridx = 0; c.gridy = y; c.gridwidth = 1; c.weightx = 0; p.add(new JLabel(label), c);
            c.gridx = 1; c.weightx = 1; p.add(field, c);
            c.gridx = 2; c.weightx = 0; p.add(b, c);
        }

        private JButton browse(final boolean forInstance) {
            JButton b = new JButton("Browse...");
            b.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    JFileChooser fc = new JFileChooser();
                    fc.setFileSelectionMode(forInstance ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_AND_DIRECTORIES);
                    if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                        if (forInstance) instance.setSelectedItem(fc.getSelectedFile().getPath());
                        else shaderPack.setText(fc.getSelectedFile().getPath());
                    }
                }
            });
            return b;
        }

        void append(final String s) {
            SwingUtilities.invokeLater(new Runnable() {
                public void run() {
                    log.append(s);
                    log.setCaretPosition(log.getDocument().getLength());
                }
            });
        }

        void work(final boolean doInstall, final File zipFile) {
            final Object sel = instance.getSelectedItem();
            final String pack = shaderPack.getText().trim();
            final boolean s = shaders.isSelected(), h = hunger.isSelected();
            install.setEnabled(false);
            zip.setEnabled(false);
            new Thread(new Runnable() {
                public void run() {
                    Patcher.Log l = new Patcher.Log() {
                        public void info(String m) { append(m + "\n"); }
                        public void warn(String m) { append("WARNING: " + m + "\n"); }
                    };
                    try {
                        if (sel == null || sel.toString().trim().isEmpty()) throw new Patcher.PatchException("choose an instance folder first");
                        if (!s && !h) throw new Patcher.PatchException("tick at least one module");
                        Main.run(new MultiMCInstance(new File(sel.toString().trim())), null, s, h, doInstall, zipFile,
                            pack.isEmpty() ? null : new File(pack), l);
                    } catch (Patcher.PatchException e) {
                        l.warn("FAILED: " + e.getMessage());
                    } catch (Throwable t) {
                        l.warn("FAILED: " + t);
                        t.printStackTrace();
                    } finally {
                        SwingUtilities.invokeLater(new Runnable() {
                            public void run() {
                                install.setEnabled(true);
                                zip.setEnabled(true);
                            }
                        });
                    }
                }
            }, "patcher").start();
        }
    }
}
