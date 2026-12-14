#version 150

uniform sampler2D DiffuseSampler;    // imagen del juego (mundo + mano)
uniform sampler2D BloomSampler;      // luces desenfocadas, 480x270
uniform sampler2D WorldDepthSampler; // profundidad del mundo, copiada antes de dibujar la mano
uniform sampler2D HandDepthSampler;  // profundidad final: menor a 1 solo donde esta la mano

uniform vec2 OutSize;
uniform float Time;
uniform float Distortion;
uniform float Aberration;
uniform float Grain;
uniform float Vignette;
uniform float Far;
uniform float Fog;
uniform float Bloom;
uniform float Sharpen;
uniform vec2 BlurVelocity;
uniform float Exposure;

in vec2 texCoord;
out vec4 fragColor;

const vec2 BLOOM_SIZE = vec2(480.0, 270.0);

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}

// Lectura suave del bloom (la textura no tiene filtro lineal)
vec3 bloomAt(vec2 uv) {
    vec2 pos = uv * BLOOM_SIZE - 0.5;
    ivec2 i = ivec2(floor(pos));
    vec2 f = fract(pos);
    ivec2 m = ivec2(BLOOM_SIZE) - 1;
    vec3 a = texelFetch(BloomSampler, clamp(i, ivec2(0), m), 0).rgb;
    vec3 b = texelFetch(BloomSampler, clamp(i + ivec2(1, 0), ivec2(0), m), 0).rgb;
    vec3 c = texelFetch(BloomSampler, clamp(i + ivec2(0, 1), ivec2(0), m), 0).rgb;
    vec3 d = texelFetch(BloomSampler, clamp(i + ivec2(1, 1), ivec2(0), m), 0).rgb;
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float blocksAway(float depth) {
    float near = 0.05;
    float z = depth * 2.0 - 1.0;
    return 2.0 * near * Far / (Far + near - z * (Far - near));
}

void main() {
    // Lente gran angular, sin bordes negros
    vec2 p = texCoord * 2.0 - 1.0;
    float r2 = dot(p, p) * 0.5;
    vec2 uv = p * (1.0 + Distortion * r2) / (1.0 + Distortion) * 0.5 + 0.5;

    bool hand = texture(HandDepthSampler, uv).r < 1.0;
    vec3 center = texture(DiffuseSampler, uv).rgb;
    vec3 color = center;
    float frame = floor(Time * 30.0);

    // Desenfoque al girar la camara (no afecta al arma)
    if (!hand && dot(BlurVelocity, BlurVelocity) > 1e-7) {
        float jitter = hash(gl_FragCoord.xy + frame);
        vec3 acc = vec3(0.0);
        for (int i = 0; i < 6; i++) {
            float t = (float(i) + jitter) / 6.0 - 0.5;
            acc += texture(DiffuseSampler, uv + BlurVelocity * t).rgb;
        }
        color = acc / 6.0;
    }

    // Nitidez artificial, tipica de las camaras corporales
    vec2 px = 1.0 / OutSize;
    vec3 around = (texture(DiffuseSampler, uv + vec2(px.x, 0.0)).rgb + texture(DiffuseSampler, uv - vec2(px.x, 0.0)).rgb
                 + texture(DiffuseSampler, uv + vec2(0.0, px.y)).rgb + texture(DiffuseSampler, uv - vec2(0.0, px.y)).rgb) * 0.25;
    color += (center - around) * Sharpen;

    // Aberracion cromatica hacia los bordes
    vec2 shift = p * r2 * Aberration;
    color.r += texture(DiffuseSampler, uv - shift).r - center.r;
    color.b += texture(DiffuseSampler, uv + shift).b - center.b;

    // Aire cargado: lo lejano se oscurece y pierde contraste
    if (!hand) {
        float depth = texture(WorldDepthSampler, uv).r;
        if (depth < 1.0) {
            float f = 1.0 - exp(-blocksAway(depth) * Fog * 0.035);
            color = mix(color, vec3(0.06, 0.06, 0.055), f * 0.55) * (1.0 - 0.35 * f);
        }
    }

    // Exposicion automatica: al cambiar de luz la imagen se quema o se oscurece y se ajusta
    color *= Exposure;

    // Resplandor de las luces
    color += bloomAt(uv) * Bloom * max(Exposure, 0.6);

    // Color de camara: menos saturado, luces comprimidas, sombras frias
    color = max(color, 0.0);
    float l = dot(color, vec3(0.299, 0.587, 0.114));
    color = mix(vec3(l), color, 0.82);
    color = color / (1.0 + color * 0.25) * 1.2;
    color += vec3(-0.01, 0.008, 0.012) * (1.0 - l);

    // Grano, mas fuerte en lo oscuro como un sensor real
    float amount = Grain * (0.6 + 1.4 * (1.0 - clamp(l, 0.0, 1.0)));
    color += (hash(gl_FragCoord.xy * 0.01 + frame * 0.37) - 0.5) * amount;
    color.g += (hash(gl_FragCoord.yx * 0.013 + frame) - 0.5) * amount * 0.3;

    // Vineta
    color *= 1.0 - Vignette * smoothstep(0.2, 1.0, r2);

    fragColor = vec4(color, 1.0);
}
