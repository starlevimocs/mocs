#version 150

// Se queda solo con las partes muy brillantes (luces), a baja resolucion
uniform sampler2D DiffuseSampler;
uniform vec2 OutSize;
uniform float Threshold;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec2 texel = 1.0 / OutSize;
    vec3 sum = vec3(0.0);
    for (int x = -1; x <= 1; x++) {
        for (int y = -1; y <= 1; y++) {
            sum += texture(DiffuseSampler, texCoord + vec2(x, y) * texel * 0.33).rgb;
        }
    }
    vec3 c = sum / 9.0;
    float peak = max(c.r, max(c.g, c.b));
    float k = clamp((peak - Threshold) / (1.0 - Threshold), 0.0, 1.0);
    fragColor = vec4(c * k * k, 1.0);
}
