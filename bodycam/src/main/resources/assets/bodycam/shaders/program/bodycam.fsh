#version 150

uniform sampler2D DiffuseSampler;    // imagen del juego (mundo + mano)
uniform sampler2D BloomSampler;      // luces desenfocadas, 480x270
uniform sampler2D WorldDepthSampler; // profundidad del mundo, copiada antes de dibujar la mano
uniform sampler2D HandDepthSampler;  // profundidad final: menor a 1 solo donde esta la mano
uniform sampler2D AoSampler;         // oclusion ambiental, 640x360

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
uniform float Ao;         // fuerza de la oclusion ambiental
uniform float Lines;      // lineas de interferencia VHS
uniform float Underwater; // 1 con la camara bajo el agua

in vec2 texCoord;
out vec4 fragColor;

const vec2 BLOOM_SIZE = vec2(480.0, 270.0);
const vec2 AO_SIZE = vec2(640.0, 360.0);

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}

// Lectura suave del bloom (la textura no tiene filtro lineal)
float aoAt(vec2 uv) {
    vec2 pos = uv * AO_SIZE - 0.5;
    ivec2 i = ivec2(floor(pos));
    vec2 f = fract(pos);
    ivec2 m = ivec2(AO_SIZE) - 1;
    float a = texelFetch(AoSampler, clamp(i, ivec2(0), m), 0).r;
    float b = texelFetch(AoSampler, clamp(i + ivec2(1, 0), ivec2(0), m), 0).r;
    float c = texelFetch(AoSampler, clamp(i + ivec2(0, 1), ivec2(0), m), 0).r;
    float d = texelFetch(AoSampler, clamp(i + ivec2(1, 1), ivec2(0), m), 0).r;
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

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
    float frame0 = floor(Time * 30.0);

    // Bajo el agua la imagen ondula
    if (Underwater > 0.0) {
        uv.x += sin(uv.y * 18.0 + Time * 2.2) * 0.0025 * Underwater;
        uv.y += cos(uv.x * 14.0 + Time * 1.7) * 0.0020 * Underwater;
    }

    // Banda de "tracking" VHS que sube por la pantalla y corre la imagen de costado
    float band = 0.0;
    if (Lines > 0.0) {
        float bandY = fract(-Time * 0.045);
        float dy = abs(texCoord.y - bandY);
        band = (1.0 - smoothstep(0.0, 0.035, dy)) * Lines;
        float jitter = hash(vec2(floor(texCoord.y * 140.0), frame0)) - 0.5;
        uv.x += band * jitter * 0.012;
        // Saltos sueltos de una linea, muy de vez en cuando
        float row = floor(texCoord.y * 90.0);
        float pop = step(0.9965, hash(vec2(row, floor(Time * 12.0))));
        uv.x += pop * (hash(vec2(row, frame0)) - 0.5) * 0.02 * Lines;
    }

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
        // Rincones y uniones mas oscuros
        if (Ao > 0.0) {
            color *= mix(1.0, aoAt(uv), clamp(Ao, 0.0, 2.0) * 0.85);
        }
    }

    // Agua: luz ondulante (causticas) y tono turquesa
    if (Underwater > 0.0) {
        vec2 q = uv * vec2(OutSize.x / OutSize.y, 1.0) * 7.0;
        float c1 = sin(q.x * 1.3 + Time * 1.1 + sin(q.y * 1.7 + Time * 0.8) * 1.5);
        float c2 = sin(q.y * 1.1 - Time * 0.9 + sin(q.x * 1.9 - Time * 0.6) * 1.5);
        float caustic = pow(clamp(0.5 + 0.5 * c1 * c2, 0.0, 1.0), 6.0);
        color = color * vec3(0.82, 1.0, 1.04) + vec3(0.55, 0.85, 0.9) * caustic * 0.10 * Underwater;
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

    // Lineas de barrido VHS
    if (Lines > 0.0) {
        float scan = 0.5 + 0.5 * sin(gl_FragCoord.y * 3.14159 * 0.5);
        color *= 1.0 - 0.035 * Lines * scan;
        color += band * (hash(gl_FragCoord.xy + frame) - 0.3) * 0.09;
        color = mix(color, vec3(dot(color, vec3(0.333))), band * 0.4);
    }

    // Vineta
    color *= 1.0 - Vignette * smoothstep(0.2, 1.0, r2);

    fragColor = vec4(color, 1.0);
}
