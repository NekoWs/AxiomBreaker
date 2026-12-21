#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D SceneColor;
uniform sampler2D SceneDepth;
layout(location = 0) in vec3 viewPoint;
layout(location = 1) flat in vec2 axis;
layout(location = 2) flat in vec4 pane;
layout(location = 3) in vec2 material;
layout(location = 0) out vec4 fragColor;

// Do not bend a foreground wall or the player's body into a pane behind it.
// The world attachment uses reversed depth.
vec3 through(vec2 uv, vec2 offset) {
    vec2 hit = uv + offset;
    float front = texture(SceneDepth, hit).r;
    return texture(SceneColor, front > gl_FragCoord.z + 0.00001 ? uv : hit).rgb;
}

float grain(float x) {
    return fract(sin(x * 37.719 + 13.01) * 43758.5453);
}

// A held, two-value ink drawing of the live scene. Long contour strokes
// come from depth so they survive night lighting and fine block textures.
float impact(vec2 uv, vec2 size) {
    vec2 dir = axis * size;
    dir /= max(0.001, length(dir));
    vec2 n = vec2(-dir.y, dir.x);
    vec2 p = (uv - (0.5 + viewPoint.xy * 0.5)) * size / size.y;
    vec2 q = vec2(dot(p, dir), dot(p, n));
    float h = abs(q.y);
    float r = length(q);
    float phase = pane.z;
    float z = texture(SceneDepth, uv).r;
    float front = 1.0 - smoothstep(viewPoint.z * 1.32, viewPoint.z * 1.46, z);
    vec2 stepUV = 1.0 / size;
    vec2 slit = dir * (sign(q.y) * 0.037 * front * (1.0 - smoothstep(0.0, 0.3, h)));
    vec2 hit = uv + slit * size.y / size;
    float luma = dot(texture(SceneColor, hit).rgb, vec3(0.2126, 0.7152, 0.0722));
    vec2 dx = vec2(1.65, 0.0) * stepUV;
    vec2 dy = vec2(0.0, 1.65) * stepUV;
    float z0 = texture(SceneDepth, hit).r;
    float zx = texture(SceneDepth, hit + dx).r - texture(SceneDepth, hit - dx).r;
    float zy = texture(SceneDepth, hit + dy).r - texture(SceneDepth, hit - dy).r;
    float contour = smoothstep(0.07, 0.23, length(vec2(zx, zy)) / max(z0, 0.0001));
    float ink = smoothstep(0.50, 0.56, luma - r * 0.095);
    ink = mix(ink, 1.0 - ink, contour);

    // Tapered speed lines converge on the end of the actual gesture. Keep
    // their seed fixed through the beat so the silhouettes don't shimmer.
    float theta = atan(q.y, q.x) * (196.0 / 6.2831853);
    float lane = floor(theta);
    float seed = grain(lane);
    float reach = 0.15 + 0.52 * seed + phase * 0.13;
    float width = (0.027 + 0.17 * grain(lane + 89.0)) * smoothstep(reach, reach + 0.38, r);
    float aa = 16.0 / max(1.0, r * size.y);
    float offset = abs(fract(theta) - 0.3 - 0.4 * grain(lane + 43.0));
    float stroke = (1.0 - smoothstep(width - aa, width + aa, offset)) * min(1.0, width / aa);
    ink = mix(ink, 1.0 - ink, stroke);

    float edge = (0.004 + 0.008 * exp(-abs(q.x) * 6.0)) * (1.1 - phase * 0.55);
    float spur = 0.008 * pow(max(0.0, 1.0 - h * 8.0), 3.0);
    float flare = (1.0 - smoothstep(spur, spur + 0.0016, abs(q.x))) * (1.0 - smoothstep(0.02, 0.14, h));
    float blade = 1.0 - smoothstep(edge, edge + 0.0016, h);
    float shadow = 1.0 - smoothstep(edge * 2.4, edge * 4.5, h);
    return mix(ink, max(flare, max(blade, ink * (1.0 - shadow))), front);
}

void main() {
    vec2 size = vec2(textureSize(SceneColor, 0));
    vec2 uv = gl_FragCoord.xy / size;
    if (pane.x == 12.0) {
        float ink = impact(uv, size);
        fragColor = vec4(vec3(mix(0.009, 0.98, ink)), pane.y);
        return;
    }
    if (pane.x > 8.5) {
        // material.x runs from the moving ridge to the clear edge.
        vec2 gradient = vec2(dFdx(material.x), dFdy(material.x));
        vec2 n = gradient / max(0.00001, length(gradient));
        float falloff = 1.0 - smoothstep(0.0, 1.0, material.x);
        if (pane.x > 10.5) {
            // Two opposing shears. Fade the sample footprint before it can
            // smear the edge of the framebuffer or a nearer wall.
            vec2 border = min(uv, 1.0 - uv);
            float edge = smoothstep(0.0, 0.075, min(border.x, border.y));
            float extent = 1.0 - smoothstep(0.72, 1.0, abs(material.y));
            float amount = pane.y * falloff * edge * extent;
            vec2 tangent = vec2(-n.y, n.x) * axis.x;
            vec2 delta = (0.010 * n + 0.054 * tangent) * (amount * size.y) / size;
            vec3 sampleColor = through(uv, delta);
            float fringe = 1.0 - smoothstep(0.0, 0.28, material.x);
            vec3 spectrum = vec3(through(uv, delta * 1.09).r, sampleColor.g, through(uv, delta * .91).b);
            vec3 color = mix(sampleColor, spectrum, fringe);
            if (pane.z > .01) {
                vec3 streak = (through(uv, delta * .58) + through(uv, delta * .79)) * .5;
                float value = dot(mix(color, streak, .4), vec3(.2126, .7152, .0722));
                color = mix(color, vec3(smoothstep(.18, .68, value)), pane.z * falloff);
            }
            color += vec3(1.0, .58, .18) * pow(fringe, 5.0) * (.11 + .42 * pane.z);
            fragColor = vec4(color, edge * extent * min(1.0, 8.0 * amount));
            return;
        }
        vec2 shift = (n + vec2(-n.y, n.x) * 0.56) * (0.024 * size.y * pane.y * falloff) / size;
        if (pane.x > 9.5) {
            vec3 wave = vec3(through(uv, shift * 1.20).r, through(uv, shift).g, through(uv, shift * 0.74).b);
            float rim = 1.0 - smoothstep(0.0, 0.12, material.x);
            fragColor = vec4(wave + vec3(0.18, 0.46, 0.75) * rim, pane.y * falloff);
            return;
        }
        vec3 split = through(uv, shift);
        float core = 1.0 - smoothstep(0.0, 0.18, material.x);
        fragColor = vec4(split + core * vec3(0.47, 0.72, 1.0), pane.y * falloff);
        return;
    }
    vec3 eye = normalize(-viewPoint);
    vec3 normal = normalize(cross(dFdx(viewPoint), dFdy(viewPoint)));
    if (dot(normal, eye) < 0.0) normal = -normal;
    float rim = pow(1.0 - clamp(dot(eye, normal), 0.0, 1.0), 3.0);
    float power = pane.y;
    float family = mod(pane.x, 3.0);
    vec3 tint = family < 0.5 ? vec3(1.0, 0.73, 0.34) :
                family < 1.5 ? vec3(0.32, 0.88, 1.0) : vec3(0.71, 0.52, 1.0);

    // Each crystal rotates the transmitted ray about its own optical axis.
    vec3 ray = refract(-eye, normal, 1.0 / (1.43 + 0.018 * pane.x));
    mat2 spin = mat2(axis.x, axis.y, -axis.y, axis.x);
    vec2 bend = spin * (ray.xy + eye.xy) + 0.18 * axis;
    vec2 border = min(uv, 1.0 - uv);
    float limit = smoothstep(0.0, 0.09, min(border.x, border.y));
    vec2 offset = bend * power * limit * (size.y / size) * clamp(4.5 / length(viewPoint), 0.035, 0.15);
    // Deliberately separate the fine, bright particles into spectral flecks.
    // The separation collapses with each shard's optical power as it falls.
    vec3 world = vec3(through(uv, offset * 1.12).r, through(uv, offset).g, through(uv, offset * 0.88).b);
    vec3 back = through(uv, -offset * 0.76);
    vec3 reflected = reflect(-eye, normal);
    float sweep = dot(reflected, normalize(vec3(axis, 0.45)));
    float fire = pow(max(sweep, 0.0), 14.0);
    float vein = pow(max(1.0 - abs(sweep + 0.28) * 8.0, 0.0), 3.0);
    vec3 body = mix(world, back, 0.12 + 0.32 * rim) * mix(vec3(1.0), tint, 0.27);
    body += vec3(0.035, 0.052, 0.14) + tint * (0.09 + 0.44 * rim + 0.58 * fire + 0.23 * vein);
    // The same jagged central seam and alternating diagonals as PrismMotion.faces.
    // Derivative widths soften the engraved edges at long range.
    float row = material.x;
    float side = abs(material.y);
    float outline = min(1.0, min(row, 9.0 - row)) - side;
    float width = clamp(fwidth(outline), 0.012, 0.21);
    float bevel = 1.0 - smoothstep(0.0, 1.35 * width, outline);
    float rib = 1.0 - smoothstep(0.0, clamp(fwidth(material.y), 0.012, 0.15), side);
    float rowBase = floor(row);
    float along = mod(rowBase, 2.0) < 1.0 ? 1.0 - fract(row) : fract(row);
    float seam = side - along;
    float fork = 1.0 - smoothstep(0.0, clamp(fwidth(seam), 0.015, 0.18), abs(seam));
    float age = pane.z - rowBase * 0.94;
    float crack = rib * smoothstep(-0.18, 0.18, pane.z - row * 0.94);
    if (rowBase > 0.5 && rowBase < 7.5) {
        crack = max(crack, fork * smoothstep(-0.16, 0.16, age - side - (material.y < 0.0 ? 0.86 : 1.18)));
    }
    float band = pow(max(dot(axis, vec2(cos(row * 0.89), sin(row * 0.89))), 0.0), 6.0);
    body += tint * (0.11 + 0.27 * band) * (1.0 - side) + 0.09 * rib;
    body = mix(body, mix(tint, vec3(1.0), 0.45 + 0.52 * band), bevel * 0.87);
    body += (0.48 * tint + 0.44) * crack * (1.0 - smoothstep(0.6, 4.6, age));
    // The contact follows the cut across the facets. A skewed reflection
    // keeps the bevel legible while the centre is transmitting the scene.
    float front = abs(row + 0.65 * material.y - mix(-3.0, 12.0, pane.w));
    float glint = 1.0 - smoothstep(0.0, 2.3, front);
    body += glint * (0.26 + 0.27 * band + 0.24 * bevel) * mix(tint, vec3(1.0), 0.32);
    fragColor = vec4(body, power * 0.86 * smoothstep(0.32, 1.55, length(viewPoint)));
}
