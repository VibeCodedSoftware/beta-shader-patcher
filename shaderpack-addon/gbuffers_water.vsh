#version 120
// Beta Shader Patcher - gbuffers_water for GLSL shader packs (SEUS-style gbuffers layout).
// Installed over the pack's own gbuffers_water.vsh (the original is kept as .orig).

uniform mat4 ws_viewInv;

varying vec4 color;
varying vec4 texcoord;
varying vec4 lmcoord;
varying vec3 v_world;

void main() {
    gl_Position = ftransform();
    vec4 eye = gl_ModelViewMatrix * gl_Vertex;
    v_world = (ws_viewInv * eye).xyz;
    color = gl_Color;
    texcoord = gl_TextureMatrix[0] * gl_MultiTexCoord0;
    lmcoord = gl_TextureMatrix[1] * gl_MultiTexCoord1;
    gl_FogFragCoord = gl_Position.z;
}
