import betashaders.SettingsMenu;

/**
 * In-game settings screen (Options > Shader Settings...). Lives in the game's own (default)
 * package so it can extend GuiScreen; all logic is in betashaders.SettingsMenu.
 * The patcher only installs it after checking every game member it uses exists in the pack.
 */
public class BetaShaderSettings extends da {
    private static final int DONE = 200;
    private final da parent;
    private int[] items = new int[0];

    public BetaShaderSettings(da parent) {
        this.parent = parent;
    }

    // ---- hooks called from the Options screen --------------------------------------

    /** End of Options.initGui: adds our button where the last row was and moves that row down. */
    public static void addButton(da options) {
        java.util.List list = options.e;
        if (list == null) return;
        // bottom row (Done) and the row above it
        int bottom = -1, above = -1;
        for (Object o : list) if (o instanceof ke && ((ke) o).d > bottom) bottom = ((ke) o).d;
        for (Object o : list) if (o instanceof ke && ((ke) o).d < bottom && ((ke) o).d > above) above = ((ke) o).d;
        if (bottom < 0) bottom = options.d / 6 + 168;
        if (above < 0) above = bottom - 24;
        // our button right under the row above; Done moves down only as far as needed
        int y = above + 24;
        int shift = Math.max(0, y + 24 - bottom);
        if (shift > 0) for (Object o : list) if (o instanceof ke && ((ke) o).d >= bottom) ((ke) o).d += shift;
        list.add(new ke(SettingsMenu.OPTIONS_BUTTON_ID, options.c / 2 - 100, y, 200, 20, SettingsMenu.BUTTON));
    }

    /** Start of Options.actionPerformed: true when it was our button. */
    public static boolean click(da options, ke button) {
        if (button == null || button.f != SettingsMenu.OPTIONS_BUTTON_ID) return false;
        SettingsMenu.display(options.b, new BetaShaderSettings(options));
        return true;
    }

    // ---- screen ------------------------------------------------------------------------

    public void b() {
        e.clear();
        items = SettingsMenu.items();
        for (int i = 0; i < items.length; i++) {
            int x = c / 2 - 155 + (i % 2) * 160;
            int y = d / 6 + 24 * (i / 2) - 12;
            e.add(new ke(items[i], x, y, 150, 20, SettingsMenu.label(items[i])));
        }
        e.add(new ke(DONE, c / 2 - 100, d / 6 + 168, 200, 20, "Done"));
    }

    protected void a(ke button) {
        if (button == null || !button.g) return;
        if (button.f == DONE) {
            SettingsMenu.display(b, parent);
            return;
        }
        SettingsMenu.click(button.f);
        for (Object o : e) {
            ke k = (ke) o;
            if (k.f != DONE) k.e = SettingsMenu.label(k.f);
        }
    }

    public void a(int mouseX, int mouseY, float partialTicks) {
        i();
        a(g, SettingsMenu.TITLE, c / 2, 15, 0xFFFFFF);
        super.a(mouseX, mouseY, partialTicks);
        for (Object o : e) {
            ke k = (ke) o;
            if (k.f != DONE && mouseX >= k.c && mouseX < k.c + 150 && mouseY >= k.d && mouseY < k.d + 20) {
                a(g, SettingsMenu.tip(k.f), c / 2, d / 6 + 168 - 14, 0xA0A0A0);
            }
        }
    }
}
