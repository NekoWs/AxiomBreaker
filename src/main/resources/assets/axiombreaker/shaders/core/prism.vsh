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
layout(location = 4) flat out vec2 depthAB;
layout(location = 5) out vec3 worldRay;
layout(location = 6) flat out vec3 emitter;

void main() {
    viewPoint = (ModelViewMat * vec4(Position, 1.0)).xyz;
    // Finite, reversed perspective. Normalize both the [-1,1] and [0,1]
    // clip conventions to the window depth stored in SceneDepth.
    float scale = ProjMat[2][2] > .5 ? .5 : 1.0;
    depthAB = vec2(scale * ProjMat[3][2], scale * ProjMat[2][2] - (1.0 - scale));
    worldRay = vec3(0.0);
    emitter = vec3(0.0);
    axis = vec2(cos(UV0.x), sin(UV0.x));
    vec3 packedNode = round(Color.rgb * 255.0);
    pane = vec4(packedNode.r, Color.a, UV0.y, floor(packedNode.b / 4.0) / 63.0);
    material = vec2(packedNode.g, mod(packedNode.b, 4.0) - 1.0);
    gl_Position = ProjMat * vec4(viewPoint, 1.0);
    if (packedNode.r == 24.0) {
        // Real wall coordinates and local cooling age in ticks. Bias towards
        // the camera only enough to avoid coplanar depth-test flicker.
        material = UV0;
        axis = vec2(packedNode.b, 0.0);
        gl_Position.z *= 1.00010;
        return;
    }
    if (packedNode.r >= 13.0) {
        axis = UV0;
        material.x = 2.0 * material.x - 1.0;
        if (packedNode.r == 16.0 || packedNode.r == 17.0 || packedNode.r == 19.0 ||
            packedNode.r == 20.0 || packedNode.r == 22.0 || packedNode.r == 23.0 ||
            packedNode.r == 25.0 || packedNode.r == 27.0 || (packedNode.r >= 29.0 && packedNode.r <= 32.0) ||
            (packedNode.r >= 34.0 && packedNode.r <= 37.0) || packedNode.r == 39.0 ||
            (packedNode.r >= 40.0 && packedNode.r <= 46.0)) {
            mat3 toWorld = transpose(mat3(ModelViewMat));
            emitter = toWorld * viewPoint;
            material.x = (packedNode.g * 64.0 + floor(packedNode.b * .25)) * (6.28318530718 / 16384.);
            viewPoint = gl_Position.xyz / max(0.0001, gl_Position.w);
            pane.w = gl_Position.w;
            pane.z = abs(ProjMat[1][1]);
            if (packedNode.r == 32.0) {
                // Scatter the passing light onto the appropriate edge of
                // the lens before the emitter itself enters the frustum.
                float bound = max(abs(gl_Position.x), abs(gl_Position.y));
                viewPoint.xy = gl_Position.xy / max(max(.01,gl_Position.w), .88*bound);
            } else if (packedNode.r == 23.0) {
                // Keep a directional glint on the periphery when aiming
                // away from the core. Never pull the reticle toward it.
                viewPoint.xy = gl_Position.xy / max(0.1, max(abs(gl_Position.x),abs(gl_Position.y)));
            } else if (packedNode.r != 16.0 && packedNode.r != 31.0 && packedNode.r != 35.0 && packedNode.r != 36.0 &&
                       !(packedNode.r >= 40.0 && packedNode.r <= 44.0) && packedNode.r != 46.0) {
                pane.y *= step(0.05, gl_Position.w);
            }
            float node = mod(packedNode.b,4.0);
            vec2 corner = vec2(node == 1.0 ? 3.0 : -1.0, node == 2.0 ? 3.0 : -1.0);
            worldRay = toWorld * vec3((corner + ProjMat[2].xy) /
                vec2(ProjMat[0][0], ProjMat[1][1]), -1.0);
            gl_Position = vec4(corner, 1.0, 1.0);
        }
        return;
    }
    if (packedNode.r == 12.0) {
        // Project the line at the release point. Its tangent remains valid
        // even when the other endpoint is behind the camera.
        vec3 along = vec3(axis.x * cos(UV0.y), sin(UV0.y), axis.y * cos(UV0.y));
        vec4 d = ProjMat * (ModelViewMat * vec4(along, 0.0));
        vec4 p = gl_Position;
        axis = d.xy * p.w - p.xy * d.w;
        viewPoint = p.xyz / max(0.0001, p.w);
        pane.y *= step(0.05, p.w);
        pane.z = Color.g;
        // A single full-screen triangle, drawn at the near plane with no
        // depth writes. No extra scene copy, hand or UI inputs are required.
        vec2 corner = vec2(packedNode.b == 1.0 ? 3.0 : -1.0, packedNode.b == 2.0 ? 3.0 : -1.0);
        gl_Position = vec4(corner, 1.0, 1.0);
    }
}
