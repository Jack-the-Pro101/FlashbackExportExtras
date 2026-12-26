#version 330
//? if renderpearl {
/*#extension GL_ARB_separate_shader_objects : require
#define FEE_VERTEX gl_VertexIndex
*///?} else {
#define FEE_VERTEX gl_VertexID
//?}

//? if renderpearl {
/*layout(location = 0)
*///?}
out vec2 texCoord;

void main() {
    vec2 p = vec2((FEE_VERTEX << 1) & 2, FEE_VERTEX & 2);
    texCoord = p;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
