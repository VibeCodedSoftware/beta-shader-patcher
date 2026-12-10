#version 120
// Beta Shader Patcher - water surface (used when GLSL shader packs are off).

uniform mat4 ws_viewInv;      // inverse camera matrix: eye space -> camera-entity-relative world space

varying vec4 v_color;
varying vec2 v_uv;
varying vec3 v_world;
varying float v_fog;

void main() {
    vec4 eye = gl_ModelViewMatrix * gl_Vertex;
    v_world = (ws_viewInv * eye).xyz;
    v_color = gl_Color;
    v_uv = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    v_fog = abs(eye.z);
    gl_Position = ftransform();
}
