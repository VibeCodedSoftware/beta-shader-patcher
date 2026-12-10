#!/usr/bin/env bash
# Builds dist/BetaShaderPatcher.jar. Needs a JDK 8 or newer (javac + jar on PATH).
set -euo pipefail
cd "$(dirname "$0")"
SEP=":"; case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=";";; esac
B=build
rm -rf "$B"; mkdir -p "$B/stubs" "$B/runtime" "$B/payload" "$B/patcher" dist
TP=third_party

echo "[1/4] stubs"
javac --release 8 -nowarn -d "$B/stubs" $(find src/stubs -name '*.java')

echo "[2/4] runtime (goes inside minecraft.jar)"
javac --release 8 -Xlint:-options -d "$B/runtime" -cp "$B/stubs${SEP}$TP/GLSL-1.0.1.jar${SEP}$TP/lwjgl-2.9.4.jar" $(find src/runtime -name '*.java')
cp -r "$B/runtime/betashaders" "$B/payload/"
# settings screen: game (default) package, compiled against GUI stubs; only the screen itself is shipped
mkdir -p "$B/menu"
javac --release 8 -Xlint:-options -d "$B/menu" -cp "$B/stubs${SEP}$B/runtime" $(find src/menu-stubs src/menu -name '*.java')
cp "$B/menu/BetaShaderSettings.class" "$B/payload/"
cp -r src/runtime-res/* "$B/payload/"
mkdir -p "$B/payload/addon"
cp shaderpack-addon/* "$B/payload/addon/"
( cd "$B/payload" && jar xf "../../$TP/GLSL-1.0.1.jar" net && rm -f net/mine_diver/glsl/Shaders2.class \
  && find net/mine_diver/glsl/mixin -name '*.class' ! -name 'MixinTessellator.class' -delete )
cp "$TP/GLSL-LICENSE.txt" "$B/payload/betashaders/GLSL-LICENSE.txt"
( cd "$B/payload" && jar cfM ../payload.zip . )

echo "[3/4] patcher"
javac --release 8 -Xlint:-options -d "$B/patcher" -cp "$TP/asm/asm-9.10.1.jar${SEP}$TP/asm/asm-tree-9.10.1.jar" $(find src/patcher -name '*.java')
cp "$B/payload.zip" "$B/patcher/"
( cd "$B/patcher" && for j in ../../$TP/asm/*.jar; do jar xf "$j" org; done )
cp "$TP/asm/LICENSE-ASM.txt" "$B/patcher/LICENSE-ASM.txt"

echo "[4/4] dist/BetaShaderPatcher.jar"
printf 'Main-Class: betashaders.patcher.Main\n' > "$B/manifest.txt"
jar cfm dist/BetaShaderPatcher.jar "$B/manifest.txt" -C "$B/patcher" .
echo "OK: dist/BetaShaderPatcher.jar"
