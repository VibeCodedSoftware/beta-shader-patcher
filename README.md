# Beta Shader Patcher

Water reflections, GLSL shader packs (like SEUS) and a hunger bar for **Minecraft Beta 1.7.3**,
made to work **on top of other jar-mod packs** such as Back2Beta, installed the same way:
MultiMC → *Edit Instance* → *Version* → **Add to Minecraft.jar**.

Most beta jar mods replace whole game classes, so two of them that touch the same class
break each other. This one doesn't ship any game classes. A small patcher reads **your**
pack's classes and adds hooks into them, so whatever the pack changed keeps working.

## Features

**Water**
- Real-time planar reflections of terrain, trees, mobs and sky.
- Animated waves that distort the reflection and the water surface.
- Refraction: you see the riverbed through the water, wobbling with the waves.
- Fresnel: water looks clearer from above and more mirror-like at shallow angles.
- Costs nothing when no water is near. The reflection is rendered at reduced resolution
  and skips particles, weather and chunk rebuilds.

**GLSL shader packs**
- Runs packs made for the GLSL Shaders mod (e.g. SEUS for b1.7.3): sun shadows,
  ambient occlusion, colour grading, god rays, bloom.
- The installer can copy a shader pack in for you. It turns on god rays and bloom,
  darkens shadows, and fixes a uniform bug in old SEUS versions.
- Water reflections are also wired into the shader pack's water.

**Hunger bar** (singleplayer)
- Food fills a hunger bar instead of healing you directly.
- With a nearly full bar (9 drumsticks or more) you slowly heal. With an empty bar you
  starve, down to 5 hearts on Easy, half a heart on Normal, or to death on Hard.
- Walking, swimming, jumping, mining and fighting make you hungry. A hidden
  saturation value keeps you full for a while after eating.
- Packs that only let you eat when hurt now let you eat when hungry instead.
- Saved with your world. Multiplayer is unaffected.

## Install

You need Java 8 or newer to run the installer (MultiMC already uses one).

1. Download `BetaShaderPatcher.jar` from the [Releases](../../releases) page.
2. Set up your pack in MultiMC first (e.g. Back2Beta via *Add to Minecraft.jar*).
3. Double-click `BetaShaderPatcher.jar` (or run `java -jar BetaShaderPatcher.jar`).
4. Pick the instance and the modules you want. For shaders, also pick a shader pack:
   a folder or a zip with a `shaders` folder inside, such as an exported instance.
5. Choose one of:
   - **Install into instance**: does everything. It adds the jar mod last in the list
     and copies the shader pack.
   - **Save zip for "Add to Minecraft.jar"**: writes a zip you add yourself in MultiMC
     (Edit Instance → Version → Add to Minecraft.jar). It must stay **below** the pack
     in the list.

The jar mod is built from your pack's classes. **Re-run the patcher after you update or
change the pack.**

Command line:

```
java -jar BetaShaderPatcher.jar --instance "path/to/instance" --install [--shaders pack.zip]
java -jar BetaShaderPatcher.jar --instance "path/to/instance" --zip out.zip
java -jar BetaShaderPatcher.jar --vanilla minecraft.jar --jarmod pack.zip --zip out.zip
  --no-shaders / --no-hunger   leave a module out
```

## In game

**Options → Shader Settings...** opens a settings page with these settings:

- water reflections and shader pack on/off
- quality preset
- reflection detail and update rate
- what is reflected (mobs, clouds, particles)
- reflectivity and waves
- hunger bar on/off

Changes apply immediately and are saved.

Hotkeys:

| Key | Action |
|-----|--------|
| F7  | Water reflections on/off |
| F8  | Shader pack on/off |
| F9  | Quality: fast / balanced / fancy |

Everything is saved to `.minecraft/betashaders.properties`, which you can also edit by hand,
for example to change the hotkeys or the water search radius.

### Performance tips

- **fast** halves reflection updates and drops mobs and clouds from reflections.
- GLSL shader packs are the expensive part. Water alone costs well under a millisecond
  per frame on a modern GPU.
- Give the instance 1–2 GB of memory. Java 8 works best for beta Minecraft.

## Building

Needs a JDK (8+) and bash (on Windows: Git Bash).

```
./build.sh        # -> dist/BetaShaderPatcher.jar
```

## How it works

- `src/patcher` is the installer. It reads vanilla b1.7.3 plus every jar mod in load
  order, then uses ASM to add calls into `betashaders.*` at a few stable points: world
  rendering, camera setup, terrain passes, the tessellator, player tick and save,
  food items, and the HUD. It refuses a pack that changed something it needs, instead
  of guessing.
- `src/runtime` is the code that goes inside minecraft.jar: water, the GLSL bridge,
  hunger and config.
- `shaderpack-addon` is the water shader for GLSL shader packs (`gbuffers_water`).

## Credits and licences

- Own code: MIT, see [LICENSE](LICENSE).
- GLSL Shaders mod by mine_diver: CC0. Its classes are included in the jar mod.
- ASM (OW2): BSD-3-Clause. It is built into the patcher.
- LWJGL 2: BSD-3-Clause. Used only for compiling.
- See [THIRD_PARTY.md](THIRD_PARTY.md).

No Mojang code is included in this repository or the release. The patcher works on
the game files already on your computer. Shader packs (such as SEUS) are not included,
because the installer copies them from your own download.
