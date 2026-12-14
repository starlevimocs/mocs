#version 150

// Oclusion ambiental liviana: oscurece rincones, esquinas y uniones entre paredes y piso.
// Corre a 640x360 con 10 muestras y solo usa la profundidad; despues se desenfoca.

uniform sampler2D DepthSampler; // profundidad del mundo (sin la mano)
uniform vec2 OutSize;
uniform float Far;
uniform float TanHalfFov;

in vec2 texCoord;
out vec4 fragColor;

const int SAMPLES = 10;
const float RADIUS = 0.9;   // en bloques

float linearDepth(vec2 uv) {
    float d = texture(DepthSampler, uv).r;
    float near = 0.05;
    float z = d * 2.0 - 1.0;
    return 2.0 * near * Far / (Far + near - z * (Far - near));
}

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
    float raw = texture(DepthSampler, texCoord).r;
    if (raw >= 1.0) {
        fragColor = vec4(1.0);
        return;
    }
    float z = linearDepth(texCoord);
    vec2 px = 1.0 / OutSize;

    // Pendiente de la superficie en pantalla: se toma el lado mas parecido para no cruzar bordes
    float zr = linearDepth(texCoord + vec2(px.x, 0.0)), zl = linearDepth(texCoord - vec2(px.x, 0.0));
    float zu = linearDepth(texCoord + vec2(0.0, px.y)), zd = linearDepth(texCoord - vec2(0.0, px.y));
    float gx = abs(zr - z) < abs(z - zl) ? (zr - z) : (z - zl);
    float gy = abs(zu - z) < abs(z - zd) ? (zu - z) : (z - zd);
    vec2 grad = vec2(gx / px.x, gy / px.y);

    // Radio en pantalla: RADIUS bloques a esta distancia
    float aspect = OutSize.x / OutSize.y;
    float radiusY = RADIUS / (z * TanHalfFov * 2.0);
    radiusY = min(radiusY, 0.12);
    vec2 radius = vec2(radiusY / aspect, radiusY);

    float angle = hash(gl_FragCoord.xy) * 6.2831853;
    float occlusion = 0.0;
    for (int i = 0; i < SAMPLES; i++) {
        float t = (float(i) + 0.5) / float(SAMPLES);
        float a = angle + float(i) * 2.399963;   // espiral dorada
        vec2 off = vec2(cos(a), sin(a)) * radius * sqrt(t);
        vec2 suv = texCoord + off;
        if (suv.x < 0.0 || suv.y < 0.0 || suv.x > 1.0 || suv.y > 1.0) continue;
        float expected = z + dot(grad, off);
        float diff = expected - linearDepth(suv);       // > 0: la muestra tapa
        float rel = diff / max(z, 1.0);
        occlusion += smoothstep(0.02, 0.18, diff) * (1.0 - smoothstep(RADIUS * 1.2, RADIUS * 2.2, diff)) * step(0.0005, rel);
    }
    float ao = 1.0 - occlusion / float(SAMPLES);
    // Se desvanece de lejos, donde la niebla ya oscurece
    ao = mix(ao, 1.0, smoothstep(40.0, 90.0, z));
    fragColor = vec4(vec3(ao), 1.0);
}
