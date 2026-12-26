#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 pixel = floor(texCoord * vec2(8.0, 4.0));
    gl_FragDepth = (pixel.y * 8.0 + pixel.x + 1.0) / 32.0;
    fragColor = vec4(1.0, 1.0, 1.0, 0.5);
}
