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

## Install (step by step)

You need Java 8 or newer to run the installer (MultiMC already uses one).

**Step 1. Set up your pack in MultiMC first.** For example, make a b1.7.3 instance and add
Back2Beta with *Edit Instance → Version → Add to Minecraft.jar*. Launch it once so MultiMC
downloads the game, then close the game.

**Step 2. Download the installer.** Get `BetaShaderPatcher-<version>.zip` from the
[Releases](../../releases) page and unzip it anywhere. For the shader pack, also have the
`multimc-fabric-b1.7.3.zip` shader instance (or any zip or folder with a `shaders` folder inside).

> **Don't add `BetaShaderPatcher.jar` to MultiMC with "Add to Minecraft.jar".** It is the
> installer, not the mod. If you already did, just run the installer: it turns that entry off.

**Step 3. Double-click `BetaShaderPatcher.jar`.** (If nothing opens, run
`java -jar BetaShaderPatcher.jar` in a terminal in that folder.)

- *Instance folder*: pick your instance from the list, or use **Browse...** and pick the
  instance folder (the one that contains `mmc-pack.json`).
- *Shader pack*: **Browse...** to the shader zip or folder. Leave it empty for water only.
- Tick the modules you want.

![The installer with an instance and a shader pack picked](docs/step3-installer.png)

**Step 4. Click "Install into instance".** Wait for `Done.` at the bottom of the log.
It adds the jar mod at the bottom of the instance's list and copies the shader pack into
`.minecraft/shaders`. `WARNING` lines about a skipped feature are fine: that part is left
out for that pack and the rest still works.

![The log after a successful install](docs/step4-installed.png)

**Step 5. Restart MultiMC** (so it reloads the instance), then launch the instance.

**Step 6. Check the shaders in game.** Load a world. Press **F8** to turn the shader pack
(shadows, god rays, bloom) on or off and **F7** for water reflections. All settings are under
**Options → Shader Settings...**.

**After you update or change the pack, run the installer again** (steps 3–5): the jar mod is
built from your pack's own files.

Instead of *Install into instance* you can use **Save zip for "Add to Minecraft.jar"** and add
that zip yourself in MultiMC. It must stay **below** the pack in the list.

### If it doesn't work

| Problem | Fix |
|---------|-----|
| The log says `FAILED: this pack is not supported` | The pack rebuilds the game with different internal names (e.g. Beta Recrafted, Better Than Adventure). The patcher only works with packs that keep the original b1.7.3 code, like Back2Beta. |
| The log says it's a Fabric/Babric instance | Jar mods aren't used there. Use the Fabric GLSL mod instead. |
| The game crashes right away | *Beta Shader Patcher* must be the **last** jar mod and the installer jar itself must not be in the list. Run the installer again. |
| Water works but no shadows | Press F8. If the log has no `Copied ... shader files` line, pick the shader zip in step 3 and install again. |

### Tested packs

| Pack | Result |
|------|--------|
| Back2Beta 1.7.9 | Works |
| Mango Pack Beta 1.7.3 (Volume 3) | Works |
| InfHell 2 | Works (a few extras skipped) |
| Beta Unleashed v1.1 | Works (a few extras skipped) |
| Beta Recrafted, Better Than Adventure | Not supported (game rebuilt from source) |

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
