#version 120
// Beta Shader Patcher - water surface (used when GLSL shader packs are off).
// Planar reflection + refraction of the scene behind the water, both distorted by
// animated waves, Fresnel blending, wave shading and vanilla fog.

uniform sampler2D ws_texture;     // terrain.png (unit 0)
uniform sampler2D ws_reflection;  // mirrored scene (unit 1)
uniform sampler2D ws_scene;       // copy of the frame behind the water (unit 2)
uniform vec2 ws_screen;           // window size in pixels
uniform float ws_time;            // seconds
uniform float ws_planeY;          // mirrored water plane, relative to the camera entity
uniform vec3 ws_camWorld;         // camera entity world position (x, z wrapped to 4096)
uniform vec3 ws_camRel;           // eye position, camera-entity-relative
uniform float ws_reflectivity;
uniform float ws_waves;
uniform int ws_fogMode;
uniform int ws_fogOn;
uniform int ws_enabled;           // reflection texture valid
uniform int ws_refraction;        // scene copy valid

varying vec4 v_color;
varying vec2 v_uv;
varying vec3 v_world;
varying float v_fog;

// Sum of directional sine waves; returns the slope (d height / dx, dz).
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

vec4 fogged(vec3 col, float alpha) {
    if (ws_fogOn == 1) {
        float f;
        if (ws_fogMode == 2048) f = exp(-gl_Fog.density * v_fog);                 // GL_EXP
        else if (ws_fogMode == 2049) f = exp(-pow(gl_Fog.density * v_fog, 2.0));  // GL_EXP2
        else f = (gl_Fog.end - v_fog) * gl_Fog.scale;                             // GL_LINEAR
        col = mix(gl_Fog.color.rgb, col, clamp(f, 0.0, 1.0));
    }
    return vec4(col, alpha);
}

void main() {
    vec4 base = texture2D(ws_texture, v_uv) * v_color;

    vec3 toCam = ws_camRel - v_world;
    float dist = length(toCam);
    vec3 V = toCam / max(dist, 0.0001);

    vec3 faceN = normalize(cross(dFdx(v_world), dFdy(v_world)));
    float flatness = step(0.9, abs(faceN.y));
    float top = flatness * (1.0 - smoothstep(0.08, 0.35, abs(v_world.y - ws_planeY)));

    // Waves: full strength on flatness water, weaker on falling water.
    vec2 g = waveGradient(v_world.xz + ws_camWorld.xz, ws_time) * ws_waves * mix(0.3, 1.0, flatness);
    vec3 N = normalize(vec3(-g.x * 0.22, 1.0, -g.y * 0.22));
    float fade = 1.0 / (1.0 + dist * 0.035);           // calmer in the distance (less shimmer)
    vec2 screen = gl_FragCoord.xy / ws_screen;
    vec2 offset = g * 0.028 * fade;

    vec3 col = base.rgb;
    float alpha = base.a;

    // Refraction: the scene behind the water, wobbling, tinted and darkened.
    if (ws_refraction == 1) {
        vec3 behind = texture2D(ws_scene, clamp(screen + offset * 0.8, vec2(0.002), vec2(0.998))).rgb;
        vec3 tint = base.rgb / max(max(base.r, max(base.g, base.b)), 0.05);
        vec3 under = behind * mix(vec3(1.0), tint, 0.55) * 0.72;
        col = mix(under, base.rgb, clamp(base.a * 0.75, 0.0, 1.0));
        alpha = 1.0;
    }

    // Reflection.
    float cosT = clamp(dot(N, V), 0.0, 1.0);
    float fresnel = 0.02 + 0.98 * pow(1.0 - cosT, 5.0);
    if (ws_enabled == 1 && top > 0.0) {
        vec3 refl = texture2D(ws_reflection, clamp(screen + offset, vec2(0.002), vec2(0.998))).rgb;
        float k = clamp(mix(0.35, 1.0, fresnel) * ws_reflectivity, 0.0, 0.95) * top;
        float light = clamp(max(v_color.r, max(v_color.g, v_color.b)) * 1.15, 0.0, 1.0);
        col = mix(col, refl * mix(light, 1.0, 0.35), k);
        alpha = mix(alpha, 1.0, k * 0.85);
    }

    // Moving light and dark ripples plus a soft sky glint.
    float light = max(v_color.r, max(v_color.g, v_color.b));
    float ripple = dot(N.xz, vec2(0.62, 0.78));
    col *= 1.0 + ripple * 0.9 * ws_waves;
    vec3 R = reflect(-V, N);
    col += pow(clamp(dot(R, normalize(vec3(0.35, 0.9, 0.25))), 0.0, 1.0), 48.0) * 0.35 * light * flatness;

    gl_FragColor = fogged(col, alpha);
}
