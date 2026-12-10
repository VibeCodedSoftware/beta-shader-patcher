#version 120
// Beta Shader Patcher - gbuffers_water for GLSL shader packs (SEUS-style gbuffers layout).
// Same outputs as the pack's original (colour + depth), plus planar reflections.

uniform sampler2D texture;
uniform sampler2D lightmap;
uniform int fogMode;

uniform sampler2D ws_reflection;  // unit 6, bound by Beta Shader Patcher
uniform vec2 ws_screen;
uniform float ws_time;
uniform float ws_planeY;
uniform vec3 ws_camWorld;
uniform vec3 ws_camRel;
uniform float ws_reflectivity;
uniform float ws_waves;
uniform int ws_enabled;

varying vec4 color;
varying vec4 texcoord;
varying vec4 lmcoord;
varying vec3 v_world;

const int GL_LINEAR = 9729;
const int GL_EXP = 2048;

vec2 waveGradient(vec2 p, float t) {
    vec2 g = vec2(0.0);
    vec2 d;
    d = vec2( 0.80,  0.60); g += d * 0.40 * cos(dot(d, p) * 1.1 + t * 1.6);
    d = vec2(-0.45,  0.89); g += d * 0.30 * cos(dot(d, p) * 1.9 + t * 2.1);
    d = vec2( 0.97, -0.24); g += d * 0.20 * cos(dot(d, p) * 3.7 + t * 2.9);
    d = vec2(-0.70, -0.71); g += d * 0.12 * cos(dot(d, p) * 6.3 + t * 3.8);
    d = vec2( 0.20,  0.98); g += d * 0.08 * cos(dot(d, p) * 11.0 + t * 5.3);
    return g;
}

void main() {
    vec4 c = texture2D(texture, texcoord.st) * texture2D(lightmap, lmcoord.st) * color;

    vec3 faceN = normalize(cross(dFdx(v_world), dFdy(v_world)));
    float top = step(0.9, abs(faceN.y)) * (1.0 - smoothstep(0.08, 0.35, abs(v_world.y - ws_planeY)));
    if (ws_enabled == 1 && top > 0.0) {
        vec3 toCam = ws_camRel - v_world;
        float dist = length(toCam);
        vec3 V = toCam / max(dist, 0.0001);
        vec2 g = waveGradient(v_world.xz + ws_camWorld.xz, ws_time) * ws_waves;
        vec3 N = normalize(vec3(-g.x * 0.22, 1.0, -g.y * 0.22));
        vec2 uv = gl_FragCoord.xy / ws_screen + g * (0.028 / (1.0 + dist * 0.035));
        vec3 refl = texture2D(ws_reflection, clamp(uv, vec2(0.002), vec2(0.998))).rgb;
        float fresnel = 0.02 + 0.98 * pow(1.0 - clamp(dot(N, V), 0.0, 1.0), 5.0);
        float k = clamp(mix(0.35, 1.0, fresnel) * ws_reflectivity, 0.0, 0.95) * top;
        float light = clamp(max(color.r, max(color.g, color.b)) * 1.15, 0.0, 1.0);
        c.rgb = mix(c.rgb, refl * mix(light, 1.0, 0.35), k);
        c.a = mix(c.a, 1.0, k * 0.85);
    }
    if (ws_waves > 0.0) {
        // moving light/dark ripples on flat water
        vec2 g2 = waveGradient(v_world.xz + ws_camWorld.xz, ws_time) * ws_waves;
        vec3 N2 = normalize(vec3(-g2.x * 0.22, 1.0, -g2.y * 0.22));
        c.rgb *= 1.0 + dot(N2.xz, vec2(0.62, 0.78)) * 0.9 * ws_waves * step(0.9, abs(faceN.y));
    }

    gl_FragData[0] = c;
    gl_FragData[1] = vec4(vec3(gl_FragCoord.z), 1.0);

    if (fogMode == GL_EXP) {
        gl_FragData[0].rgb = mix(gl_FragData[0].rgb, gl_Fog.color.rgb, 1.0 - clamp(exp(-gl_Fog.density * gl_FogFragCoord), 0.0, 1.0));
    } else if (fogMode == GL_LINEAR) {
        gl_FragData[0].rgb = mix(gl_FragData[0].rgb, gl_Fog.color.rgb, clamp((gl_FogFragCoord - gl_Fog.start) * gl_Fog.scale, 0.0, 1.0));
    }
}
