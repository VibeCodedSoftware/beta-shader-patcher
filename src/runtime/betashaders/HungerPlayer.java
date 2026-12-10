package betashaders;

/**
 * Implemented by the patched EntityPlayer (the patcher generates these methods, so this
 * runtime never needs the game's obfuscated names).
 */
public interface HungerPlayer {
    Object bs$food();
    void bs$setFood(Object food);

    /** True for the singleplayer player (hunger is off in multiplayer: the server decides health there). */
    boolean bs$hungerActive();

    int bs$health();
    void bs$heal(int amount);
    /** Starvation damage (goes through the normal damage path, so it shows the hurt effect). */
    void bs$starve(int amount);
    /** 0 peaceful, 1 easy, 2 normal, 3 hard. */
    int bs$difficulty();
    int bs$armor();

    void bs$nbtPut(Object nbt, String key, float value);
    float bs$nbtGet(Object nbt, String key);
    boolean bs$nbtHas(Object nbt, String key);
}
