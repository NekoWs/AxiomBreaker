#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(location = 0) out vec3 viewPoint;
layout(location = 1) flat out vec2 axis;
layout(location = 2) flat out vec4 pane;
layout(location = 3) out vec2 material;

void main() {
    viewPoint = (ModelViewMat * vec4(Position, 1.0)).xyz;
    axis = vec2(cos(UV0.x), sin(UV0.x));
    vec3 packedNode = round(Color.rgb * 255.0);
    pane = vec4(packedNode.r, Color.a, UV0.y, floor(packedNode.b / 4.0) / 63.0);
    material = vec2(packedNode.g, mod(packedNode.b, 4.0) - 1.0);
    gl_Position = ProjMat * vec4(viewPoint, 1.0);
}
