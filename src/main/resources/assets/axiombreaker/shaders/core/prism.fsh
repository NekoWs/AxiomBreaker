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

// A brief ink silhouette. Keep the sky and the uncut scenery dark, and
// reserve white for the edge, the point of contact and depth discontinuities.
vec3 impact(vec2 uv, vec2 size) {
    vec2 dir = axis * size;
    dir /= max(0.001, length(dir));
    vec2 n = vec2(-dir.y, dir.x);
    vec2 p = (uv - (0.5 + viewPoint.xy * 0.5)) * size / size.y;
    vec2 q = vec2(dot(p, dir), dot(p, n));
    float h = abs(q.y);
    float phase = pane.z;
    float z = texture(SceneDepth, uv).r;
    float front = 1.0 - smoothstep(viewPoint.z * 1.32, viewPoint.z * 1.46, z);
    float band = 1.0 - smoothstep(0.02, 0.43, h);
    vec2 dx = vec2(1.35, 0.0) / size;
    vec2 dy = vec2(0.0, 1.35) / size;
    float zx = texture(SceneDepth, uv + dx).r - texture(SceneDepth, uv - dx).r;
    float zy = texture(SceneDepth, uv + dy).r - texture(SceneDepth, uv - dy).r;
    float contour = smoothstep(0.085, 0.32, length(vec2(zx, zy)) / max(z, 0.0001));
    vec3 scene = texture(SceneColor, uv).rgb;
    float luma = dot(scene, vec3(0.2126, 0.7152, 0.0722));
    float light = smoothstep(0.21, 0.83, luma);
    vec3 paper = mix(vec3(0.01, 0.009, 0.023), vec3(0.21, 0.23, 0.28), light);
    paper += contour * (0.12 + 0.58 * band);
    paper = mix(paper, scene, 0.14 + 0.24 * phase);

    // Dry-brush strokes travel with the hand. Their bases stay attached to
    // the line and their widths are antialiased in actual screen pixels.
    float lane = q.y * 340.0;
    float seed = grain(floor(lane));
    float drift = fract(q.x * (0.48 + 1.5 * seed) - phase * 0.64 + seed * 23.0);
    float feather = max(0.025, 170.0 / size.y);
    float streak = smoothstep(0.75, 0.98, drift) * smoothstep(0.41, 0.87, seed)
                 * (1.0 - smoothstep(0.06, 0.06 + feather, abs(fract(lane) - 0.5)));
    float rim = 0.0014 + 0.002 * (1.0 - phase) + 0.002 * exp(-abs(q.x) * 13.0);
    float blade = 1.0 - smoothstep(rim, rim + 1.25 / size.y, h);
    float spur = 0.005 * pow(max(0.0, 1.0 - h * 7.0), 3.0);
    float flare = (1.0 - smoothstep(spur, spur + 1.2 / size.y, abs(q.x))) * (1.0 - smoothstep(0.015, 0.14, h));
    float ember = exp(-h * 54.0) * (0.26 + 0.36 * phase);
    vec3 ink = paper * smoothstep(0.006, 0.052, h);
    ink += vec3(1.0, 0.49, 0.14) * (ember + 0.72 * band * streak);
    ink = mix(ink, vec3(1.0, 0.975, 0.90), max(blade, flare));
    return mix(scene, ink, front);
}

void main() {
    vec2 size = vec2(textureSize(SceneColor, 0));
    vec2 uv = gl_FragCoord.xy / size;
    if (pane.x == 12.0) {
        fragColor = vec4(impact(uv, size), pane.y);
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
            float edge = smoothstep(0.0, 0.14, min(border.x, border.y));
            // Let the lens die away before it can converge to a point at
            // grazing angles. The closed particle seam continues past it.
            float extent = 1.0 - smoothstep(0.22, 1.0, abs(material.y));
            float amount = pane.y * (1.0 - smoothstep(0.22, 1.0, material.x)) * edge * extent;
            vec2 tangent = vec2(-n.y, n.x) * axis.x;
            // The first pulse separates the banks as rigid silhouettes. A
            // narrow compression front follows it out across both surfaces.
            float flash = step(0.0, pane.z) * (1.0 - smoothstep(0.3, 3.2, pane.z));
            float travel = material.x - 0.082 * pane.z;
            float wave = step(0.0, pane.z) * exp(-195.0 * travel * travel);
            vec2 delta = ((0.013 + 0.023 * wave) * n + 0.088 * tangent) * (amount * size.y) / size;
            vec3 sampleColor = through(uv, delta);
            float fringe = 1.0 - smoothstep(0.0, 0.28, material.x);
            vec3 spectrum = vec3(through(uv, delta * 1.046).r, sampleColor.g, through(uv, delta * .954).b);
            vec3 color = mix(sampleColor, spectrum, fringe);
            if (flash > .01) {
                vec3 streak = (through(uv, delta * .58) + through(uv, delta * .79)) * .5;
                color = mix(color, streak, 0.53 * flash * falloff);
            }
            color += vec3(1.0, .47, .15) * pow(fringe, 9.0) * (.038 + .072 * flash);
            color *= 1.0 - wave * amount * 0.16;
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
