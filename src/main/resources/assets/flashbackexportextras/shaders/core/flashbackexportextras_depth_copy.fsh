#version 330
//? if renderpearl {
/*#extension GL_ARB_separate_shader_objects : require
*/
//?}

uniform sampler2D InDepth;
//? if renderpearl {
/*layout(location = 0)
*///?}
in vec2 texCoord;
layout(location = 0) out float fragDepth;

void main() {
    fragDepth = texture(InDepth, texCoord).r;
}
