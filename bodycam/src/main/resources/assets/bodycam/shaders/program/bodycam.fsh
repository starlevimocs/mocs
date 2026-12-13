#version 150

uniform sampler2D DiffuseSampler;
uniform float Time;
uniform float Distortion;
uniform float Aberration;
uniform float Grain;
uniform float Vignette;

in vec2 texCoord;
out vec4 fragColor;

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
    // Lente gran angular, sin bordes negros
    vec2 p = texCoord * 2.0 - 1.0;
    float r2 = dot(p, p) * 0.5;
    vec2 uv = p * (1.0 + Distortion * r2) / (1.0 + Distortion) * 0.5 + 0.5;

    // Aberracion cromatica hacia los bordes
    vec2 shift = p * r2 * Aberration;
    vec3 color = vec3(
        texture(DiffuseSampler, uv - shift).r,
        texture(DiffuseSampler, uv).g,
        texture(DiffuseSampler, uv + shift).b);

    // Grano y vineta
    float frame = floor(Time * 30.0);
    color += (hash(gl_FragCoord.xy * 0.01 + frame * 0.37) - 0.5) * Grain;
    color *= 1.0 - Vignette * smoothstep(0.2, 1.0, r2);

    fragColor = vec4(color, 1.0);
}
