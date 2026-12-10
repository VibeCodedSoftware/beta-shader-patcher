package betashaders;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/**
 * Hunger bar for beta 1.7.3 (singleplayer).
 *
 * Food no longer heals directly: it fills the hunger bar. A full bar slowly regenerates
 * health, an empty bar slowly starves you. Moving, jumping, mining and fighting use it up,
 * with saturation as a hidden buffer, as in later Minecraft versions.
 * All game access goes through {@link HungerPlayer}, implemented by the patched player class.
 */
public final class Hunger {
    public static final int MAX_FOOD = 20;

    /** Per-player state, stored in a field the patcher adds to the player class. */
    public static final class Food {
        int level = MAX_FOOD;
        float saturation = 5f;
        float exhaustion;
        int timer;
    }

    private static int ticks;

    private Hunger() { }

    static Food food(HungerPlayer p) {
        Object o = p.bs$food();
        if (o instanceof Food) return (Food) o;
        Food f = new Food();
        p.bs$setFood(f);
        return f;
    }

    private static HungerPlayer active(Object player) {
        if (!(player instanceof HungerPlayer)) return null;
        Config.load();
        if (!Config.hunger) return null;
        HungerPlayer p = (HungerPlayer) player;
        return p.bs$hungerActive() ? p : null;
    }

    // ---- hooks ------------------------------------------------------------------

    /** Player onUpdate. */
    public static void tick(Object player) {
        HungerPlayer p = active(player);
        if (p == null) return;
        ticks++;
        Food f = food(p);
        int health = p.bs$health();
        if (health <= 0) return;
        int difficulty = p.bs$difficulty();

        if (difficulty == 0 && f.level < MAX_FOOD && ticks % 20 == 0) f.level++;   // peaceful refills

        while (f.exhaustion > 4f) {
            f.exhaustion -= 4f;
            if (f.saturation > 0f) f.saturation = Math.max(f.saturation - 1f, 0f);
            else if (difficulty > 0) f.level = Math.max(f.level - 1, 0);
        }

        if (f.level >= 18 && health < 20) {
            if (++f.timer >= 80) {
                p.bs$heal(1);
                f.exhaustion += 3f;
                f.timer = 0;
            }
        } else if (f.level <= 0) {
            if (++f.timer >= 80) {
                if (health > 10 || difficulty >= 3 || (health > 1 && difficulty == 2)) p.bs$starve(1);
                f.timer = 0;
            }
        } else {
            f.timer = 0;
        }
    }

    /** Called instead of player.heal(amount) by food items and cake. */
    public static void eat(Object player, int amount) {
        HungerPlayer p = active(player);
        if (p == null) {
            if (player instanceof HungerPlayer) ((HungerPlayer) player).bs$heal(amount);
            return;
        }
        Food f = food(p);
        if (amount >= MAX_FOOD) {                 // golden apple: still a full heal
            p.bs$heal(amount);
            f.level = MAX_FOOD;
            f.saturation = MAX_FOOD;
            return;
        }
        f.level = Math.min(f.level + amount, MAX_FOOD);
        f.saturation = Math.min(f.saturation + amount * 1.2f, f.level);
    }

    /**
     * Replaces "player.health" in food code, so packs that only let you eat when hurt
     * ("health &lt; 20") now let you eat when hungry instead.
     */
    public static int fullness(Object player) {
        HungerPlayer p = active(player);
        if (p != null) return food(p).level;
        return player instanceof HungerPlayer ? ((HungerPlayer) player).bs$health() : 0;
    }

    /** Player statistics (the game counts walking, jumping, mining... as stats). */
    public static void stat(Object player, int id, int amount) {
        HungerPlayer p = active(player);
        if (p == null || amount <= 0) return;
        float e;
        switch (id) {
            case 2000: e = 0.0001f * amount; break;          // walked (cm)
            case 2003: e = 0.0001f * amount; break;          // climbed (cm)
            case 2001:
            case 2005: e = 0.00015f * amount; break;         // swum / dived (cm)
            case 2010: e = 0.2f; break;                      // jumped
            case 2020: e = 0.1f; break;                      // dealt damage
            case 2021: e = 0.1f; break;                      // took damage
            default:
                if (id >= 0x1000000 && id < 0x1010000) e = 0.025f;   // mined a block
                else return;
        }
        food(p).exhaustion = Math.min(food(p).exhaustion + e, 40f);
    }

    public static void save(Object player, Object nbt) {
        if (!(player instanceof HungerPlayer) || nbt == null) return;
        HungerPlayer p = (HungerPlayer) player;
        Food f = food(p);
        p.bs$nbtPut(nbt, "bsFoodLevel", f.level);
        p.bs$nbtPut(nbt, "bsFoodSaturation", f.saturation);
        p.bs$nbtPut(nbt, "bsFoodExhaustion", f.exhaustion);
    }

    public static void load(Object player, Object nbt) {
        if (!(player instanceof HungerPlayer) || nbt == null) return;
        HungerPlayer p = (HungerPlayer) player;
        if (!p.bs$nbtHas(nbt, "bsFoodLevel")) return;           // older save: start full
        Food f = food(p);
        f.level = Math.max(0, Math.min(MAX_FOOD, Math.round(p.bs$nbtGet(nbt, "bsFoodLevel"))));
        f.saturation = Math.max(0f, p.bs$nbtGet(nbt, "bsFoodSaturation"));
        f.exhaustion = Math.max(0f, p.bs$nbtGet(nbt, "bsFoodExhaustion"));
    }

    // ---- HUD ----------------------------------------------------------------------

    private static int texture;
    private static final FloatBuffer proj = BufferUtils.createFloatBuffer(16);

    /** End of the in-game HUD: draws the bar on the right, above the hotbar (above armor if worn). */
    public static void renderHud(Object player) {
        HungerPlayer p = active(player);
        if (p == null || p.bs$health() <= 0) return;
        proj.clear();
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, proj);
        float sx = proj.get(0), sy = proj.get(5);
        if (sx <= 0f || sy >= 0f) return;                     // not the 2D GUI projection
        int w = Math.round(2f / sx), h = Math.round(-2f / sy);
        if (w <= 0 || h <= 0) return;

        Food f = food(p);
        int y = h - 32 - (p.bs$armor() > 0 ? 10 : 0);
        int right = w / 2 + 91;

        int oldTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean tex2d = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture());
        GL11.glColor4f(1f, 1f, 1f, 1f);

        long now = System.currentTimeMillis() / 50;
        boolean shake = f.saturation <= 0f && f.level <= 6;
        GL11.glBegin(GL11.GL_QUADS);
        for (int i = 0; i < 10; i++) {
            int x = right - i * 8 - 9;
            int yy = y;
            if (shake) yy += (int) (((now * 31 + i * 17) * 1103515245L >>> 16) % 3) - 1;
            quad(x, yy, 0);                                   // empty background
            if (i * 2 + 1 < f.level) quad(x, yy, 1);          // full
            else if (i * 2 + 1 == f.level) quad(x, yy, 2);    // half
        }
        GL11.glEnd();

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, oldTex);
        if (!blend) GL11.glDisable(GL11.GL_BLEND);
        if (!tex2d) GL11.glDisable(GL11.GL_TEXTURE_2D);
        Debug.afterHud();
    }

    private static void quad(int x, int y, int icon) {
        float u0 = icon * 9 / 32f, u1 = (icon * 9 + 9) / 32f, v0 = 0f, v1 = 9 / 16f;
        GL11.glTexCoord2f(u0, v0); GL11.glVertex3f(x, y, 0f);
        GL11.glTexCoord2f(u0, v1); GL11.glVertex3f(x, y + 9, 0f);
        GL11.glTexCoord2f(u1, v1); GL11.glVertex3f(x + 9, y + 9, 0f);
        GL11.glTexCoord2f(u1, v0); GL11.glVertex3f(x + 9, y, 0f);
    }

    // Original 9x9 drumstick icon: # outline, M meat, L highlight, W bone.
    private static final String[] ICON = {
        ".....###.",
        "....#MLL#",
        "...#MMML#",
        "...#MMMM#",
        "..#MMMM#.",
        ".#WMMM#..",
        "#WW###...",
        "#WW#.....",
        ".##......",
    };

    private static int texture() {
        if (texture != 0) return texture;
        ByteBuffer px = BufferUtils.createByteBuffer(32 * 16 * 4);
        for (int icon = 0; icon < 3; icon++) {
            for (int y = 0; y < 9; y++) {
                for (int x = 0; x < 9; x++) {
                    char c = ICON[y].charAt(x);
                    int argb = 0;
                    if (icon == 0) {                                  // empty: dark silhouette
                        if (c == '#') argb = 0xFF1E1208;
                        else if (c != '.') argb = 0xB0302A24;
                    } else {
                        if (icon == 2 && x < 4 && c != '#') c = c == '.' ? '.' : 'E';   // half: left side eaten
                        switch (c) {
                            case '#': argb = 0xFF3B1A0B; break;
                            case 'M': argb = 0xFFB5652B; break;
                            case 'L': argb = 0xFFE39C5A; break;
                            case 'W': argb = 0xFFE8E2D0; break;
                            default: argb = 0;
                        }
                        if (icon == 2 && x < 4 && ICON[y].charAt(x) == '#') argb = 0;   // let the empty outline show
                    }
                    int i = ((y * 32) + icon * 9 + x) * 4;
                    px.put(i, (byte) (argb >> 16)).put(i + 1, (byte) (argb >> 8)).put(i + 2, (byte) argb).put(i + 3, (byte) (argb >>> 24));
                }
            }
        }
        texture = GL11.glGenTextures();
        int old = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, 32, 16, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, old);
        return texture;
    }

    /** For tests: current food level of a player, or -1. */
    public static int level(Object player) {
        return player instanceof HungerPlayer ? food((HungerPlayer) player).level : -1;
    }

    public static void setLevel(Object player, int level) {
        if (player instanceof HungerPlayer) {
            Food f = food((HungerPlayer) player);
            f.level = level;
            f.saturation = 0f;
        }
    }
}
