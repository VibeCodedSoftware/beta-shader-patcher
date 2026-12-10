# Third-party components

| Component | Where | Licence |
|-----------|-------|---------|
| GLSL Shaders mod 1.0.1 by mine_diver (`third_party/GLSL-1.0.1.jar`) | its `net.mine_diver.glsl` classes are put into the generated jar mod | CC0 1.0, see `third_party/GLSL-LICENSE.txt` |
| ASM 9.10.1 by OW2 (`third_party/asm/`) | built into `BetaShaderPatcher.jar` | BSD-3-Clause, see `third_party/asm/LICENSE-ASM.txt` |
| LWJGL 2.9.4 (`third_party/lwjgl*.jar`) | compile time only (the game provides it at run time) | BSD-3-Clause, see `third_party/LICENSE-LWJGL.txt` |

Not included:

- **Minecraft**: no Mojang classes are in this repository or in the release. The patcher reads
  the game and pack files already on the user's computer and writes the result only there.
- **Shader packs** (e.g. SEUS): the installer copies them from a file the user downloaded.
  `shaderpack-addon/gbuffers_water.*` is original code written for this project.
