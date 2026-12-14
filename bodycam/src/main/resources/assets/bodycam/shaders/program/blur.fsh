#version 150

uniform sampler2D DiffuseSampler;
uniform vec2 OutSize;
uniform vec2 Direction;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec2 d = Direction / OutSize * 1.6;
    float w[5] = float[](0.227, 0.194, 0.121, 0.054, 0.016);
    vec3 c = texture(DiffuseSampler, texCoord).rgb * w[0];
    for (int i = 1; i < 5; i++) {
        c += texture(DiffuseSampler, texCoord + d * float(i)).rgb * w[i];
        c += texture(DiffuseSampler, texCoord - d * float(i)).rgb * w[i];
    }
    fragColor = vec4(c, 1.0);
}
