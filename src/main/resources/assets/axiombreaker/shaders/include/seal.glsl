// Heaven's Decree · Seal cinematic optical & volumetric shaders (modes 40..46).
// High-craft celestial palette: obsidian void, pearl-white ionization, restrained champagne gold,
// and ionized ice-blue accents — built on SceneColor, SceneDepth and 3D VolumeNoise.

// Mode 40: Sakuga high-contrast monochrome/champagne-gold ink impact frame.
// Crisp Sobel depth silhouettes, delicate asymmetrical dry-brush fissures, razor vertical light seam,
// and negative space contrast (zero garish red/orange filter wash).
vec4 sealImpact(vec2 uv, vec2 size, float phase, float power) {
    bool erupt = material.x > 0.5;
    vec2 origin = pane.w > 0.05 ? clamp(0.5 + 0.5 * viewPoint.xy, vec2(0.10), vec2(0.90)) : vec2(0.5, 0.46);
    vec2 p = (uv - origin) * size / size.y;
    float r = length(p);
    float ang = atan(p.y, p.x);

    float z = texture(SceneDepth, uv).r;
    vec2 dx = vec2(erupt ? 1.55 : 1.35, 0.0) / size;
    vec2 dy = vec2(0.0, erupt ? 1.55 : 1.35) / size;
    float zx = texture(SceneDepth, uv + dx).r - texture(SceneDepth, uv - dx).r;
    float zy = texture(SceneDepth, uv + dy).r - texture(SceneDepth, uv - dy).r;
    float contour = smoothstep(0.065, 0.27, length(vec2(zx, zy)) / max(z, 0.0001));

    // Crisp radial optical shear with subtle spectral fringe at the edges.
    float pull = (1.0 - phase) * (erupt ? 0.036 : 0.016) * smoothstep(0.04, 0.58, r);
    vec2 shift = (uv - origin) * pull;
    vec3 scene = erupt
        ? vec3(texture(SceneColor, clamp(uv - shift * 1.14, vec2(0.001), vec2(0.999))).r,
               texture(SceneColor, clamp(uv - shift, vec2(0.001), vec2(0.999))).g,
               texture(SceneColor, clamp(uv - shift * 0.84, vec2(0.001), vec2(0.999))).b)
        : texture(SceneColor, clamp(uv - shift, vec2(0.001), vec2(0.999))).rgb;
    float luma = dot(scene, vec3(0.2126, 0.7152, 0.0722));
    float light = smoothstep(0.20, 0.84, luma);

    // Deep obsidian-slate ink paper preserving dramatic negative space!
    vec3 paper = mix(vec3(0.009, 0.010, 0.019), vec3(0.16, 0.17, 0.21), light);
    float focusBand = 1.0 - smoothstep(0.04, 0.72, r);
    paper += vec3(0.96, 0.97, 1.0) * contour * (0.16 + 0.74 * focusBand);
    paper = mix(paper, scene, 0.10 + 0.28 * phase);

    // Fine non-uniform calligraphy speedlines (antialiased in screen pixels).
    float lane = ang * (erupt ? 96.0 : 68.0);
    float seed = grain(floor(lane) + 11.37);
    float seed2 = grain(floor(lane * 0.35) + 4.19);
    float drift = fract(r * (1.8 + 2.8 * seed) - phase * (erupt ? 1.55 : 1.10) + seed * 17.0);
    float streak = smoothstep(0.76, 0.97, drift) * smoothstep(0.46, 0.90, seed * 0.65 + seed2 * 0.35)
                 * smoothstep(0.04, 0.18, r)
                 * (1.0 - smoothstep(0.05, 0.28, abs(fract(lane) - 0.5)));

    // Razor-sharp optical cross + expanding thin ionization ring (never muddy blobs).
    float px = 1.35 / size.y;
    float vertW = (erupt ? 0.006 : 0.003) + (erupt ? 0.018 : 0.009) * (1.0 - phase) * exp(-max(0.0, p.y) * 2.2);
    float vertBlade = (1.0 - smoothstep(vertW, vertW + px, abs(p.x))) * smoothstep(-0.08, 0.03, p.y);
    float horizW = 0.0018 + (erupt ? 0.0045 : 0.0022) * (1.0 - phase) + 0.004 * exp(-abs(p.x) * 6.0);
    float horizBlade = 1.0 - smoothstep(horizW, horizW + px, abs(p.y));
    float shock = exp(-abs(r - (0.06 + (erupt ? 0.72 : 0.44) * phase)) * 48.0);
    float innerShock = erupt ? exp(-abs(r - (0.02 + 0.40 * phase)) * 72.0) : 0.0;
    float core = exp(-r * ((erupt ? 9.5 : 14.0) + 10.0 * phase));

    vec3 ink = paper * smoothstep(0.012, 0.068, r);
    // Restrained champagne-gold & ionized ice accents over pure obsidian ink.
    ink += vec3(1.0, 0.80, 0.44) * (0.78 * streak + 0.68 * shock + 0.34 * exp(-abs(p.y) * 38.0));
    ink += vec3(0.55, 0.82, 1.0) * (0.62 * innerShock + 0.25 * streak * step(0.72, seed));
    ink += vec3(1.0, 0.985, 0.95) * (1.45 * core + 0.65 * exp(-abs(p.x) * 32.0) * smoothstep(-0.04, 0.08, p.y));
    ink = mix(ink, vec3(1.0, 0.992, 0.97), clamp(max(max(horizBlade, vertBlade), core * 0.90), 0.0, 1.0));
    return vec4(ink, pane.y * clamp(0.86 + 0.14 * power, 0.0, 1.0));
}

// Mode 41: World-space relighting with 5-tap screen-space ray occlusion shadows (like Grasp!)
// plus subtle subterranean glow veins during Act 3 (spin > 0.5) so the surface looks deceptively
// intact while immense power builds beneath it.
vec4 sealLight(vec2 uv, vec2 size, float t, float radius) {
    float depth = graspDepth(uv);
    vec3 world = worldRay * depth;
    vec3 delta = world - emitter;
    float dist = length(delta);
    float horiz = length(delta.xz);
    float sky = smoothstep(500.0, 1500.0, depth);
    bool quake = material.x > 4.0;

    if (quake) {
        // Subtle, menacing fine hairline fractures glowing beneath an outwardly intact landscape!
        float reach = radius * (0.22 + 0.92 * clamp(t, 0.0, 1.0));
        if (sky > 0.95 || horiz > reach * 1.25) discard;
        vec3 scene = texture(SceneColor, uv).rgb;
        vec2 g1 = graspGas(world * 0.22 + vec3(0.0, -t * 1.6, 0.0));
        vec2 g2 = graspGas(world * 0.62 + g1.xyx * 1.8);
        float ridge = abs(g1.x * 0.62 + g2.y * 0.38 - 0.5);
        float hairline = 1.0 - smoothstep(0.004, 0.022, ridge);
        float mask = (1.0 - smoothstep(reach * 0.65, reach * 1.18, horiz))
                   * exp(-abs(delta.y) / max(5.0, radius * 0.26)) * (1.0 - sky);
        float pulse = 0.65 + 0.35 * sin(t * 28.0 - horiz * 0.42);
        float glow = hairline * mask * pulse * (0.25 + 0.85 * t * t);
        // Subtle atmospheric darkening over the doomed 2R zone before it blows from below!
        vec3 col = scene * (1.0 - 0.32 * mask * t);
        col += mix(vec3(1.0, 0.70, 0.30), vec3(1.0, 0.98, 0.92), clamp(glow * 1.1, 0.0, 1.0)) * glow * 1.35;
        return vec4(col, pane.y * clamp(glow * 0.95 + 0.26 * mask * t, 0.0, 1.0));
    }

    float fade = exp(-0.038 * max(0.0, t - 4.5));
    if (fade < 0.004) discard;

    float span = max(18.0, radius * 1.35);
    // Lock ground seismic vibration ring 1:1 onto the terrain-peeling wave front (passed via material.x)!
    float walk = radius * max(0.04, material.x);
    float dWave = horiz - walk;
    float crest = exp(-abs(dWave) * (0.46 / max(1.0, radius * 0.025))) * (1.0 - sky);
    float harmonic = exp(-max(0.0, -dWave) * (0.14 / max(1.0, radius * 0.025))) * step(dWave, 1.5)
                   * pow(0.5 + 0.5 * cos(dWave * 1.45 - t * 1.6), 3.0) * (1.0 - sky);
    float ring = clamp(crest + 0.58 * harmonic, 0.0, 1.25);

    vec2 screen = (uv - 0.5 - 0.5 * viewPoint.xy) * size / size.y;
    float sr = length(screen);
    vec2 sdir = screen / max(0.001, sr);
    float border = min(min(uv.x, 1.0 - uv.x), min(uv.y, 1.0 - uv.y));
    vec2 bend = sdir * size.y / size * 0.032 * ring * smoothstep(0.0, 0.06, border);
    vec3 scene = ring > 0.01 ? graspRefract(uv, bend, depth * 0.88) : texture(SceneColor, uv).rgb;

    vec3 normal = cross(dFdx(world), dFdy(world));
    normal /= max(0.000001, length(normal));
    if (dot(normal, world) > 0.0) normal = -normal;
    vec3 toSource = vec3(0.0, radius * 0.38, 0.0) - delta;
    float diffuse = max(0.0, dot(normal, toSource / max(0.01, length(toSource))));
    float bounce = 0.25 + 1.45 * sqrt(diffuse);

    // 5-tap screen-space occlusion shadows so trees, cliffs and buildings cast razor-sharp nuclear silhouettes!
    if (sky < 0.5 && dist < span * 2.6 && pane.w > 0.1) {
        vec2 source = 0.5 + 0.5 * viewPoint.xy;
        source.y += 0.16 * span * pane.z / max(0.15, pane.w);
        float blocked = 0.0;
        for (int i = 1; i <= 5; ++i) {
            float u = float(i) * 0.125;
            vec2 sampleUV = mix(uv, source, u);
            float plane = 1.0 / mix(1.0 / depth, 1.0 / max(0.15, pane.w), u);
            float hitD = graspDepth(sampleUV);
            blocked += smoothstep(1.35, 6.0, plane - hitD);
        }
        bounce *= 1.0 - 0.62 * smoothstep(0.0, 2.5, blocked);
    }

    float nearGlow = exp(-dist * 1.15 / span) * (1.0 - 0.46 * sky);
    float shade = smoothstep(0.08, 0.96, sr);
    float white = smoothstep(0.74, 0.98, min(scene.r, min(scene.g, scene.b)));
    // High-contrast nuclear silhouette shadow on surrounding hills + pearl-champagne daylight flash!
    vec3 col = scene * (1.0 - vec3(0.68, 0.64, 0.56) * (0.50 + 0.44 * shade) * (1.0 - 0.48 * white) * exp(-0.045 * t));
    vec3 lightColor = mix(vec3(1.0, 0.97, 0.90), vec3(0.96, 0.74, 0.42), smoothstep(2.0, 24.0, t));
    vec3 incident = lightColor * (0.28 + 1.32 * scene) + vec3(0.09, 0.075, 0.045);
    col += incident * (nearGlow * 1.28 * bounce + ring * 0.46);
    col += vec3(1.0, 0.94, 0.80) * (nearGlow * nearGlow * 0.44 + ring * 0.28);

    if (pane.w > 0.05) {
        float rim = exp(-abs(screen.y - 0.01) * 38.0 - abs(screen.x) * 3.2) * exp(-0.095 * t);
        col += vec3(0.95, 0.84, 0.62) * rim * 0.58;
    }
    return vec4(col, pane.y * fade);
}

// Mode 42: World-space multi-crest seismic refraction wave locked to the terrain-peeling front
// (passed via material.x), with concentric harmonic ripples and chromatic dispersion.
vec4 sealWave(vec2 uv, vec2 size, float t, float radius) {
    float front = radius * max(0.06, material.x);
    vec3 ray = normalize(worldRay);
    float z = dot(ray, emitter);
    vec3 closest = z * ray - emitter;
    vec2 q = vec2(dot(closest, dFdx(worldRay)) * size.x, dot(closest, dFdy(worldRay)) * size.y);
    float r = length(closest) / front;
    if (r > 1.30 || z < -front) discard;
    float s = sqrt(max(0.0, 1.0 - r * r));
    float entry = max(0.05, (z - front * s) / length(worldRay));
    float exitZ = (z + front * s) / length(worldRay);
    float depth = graspDepth(uv);
    if (entry >= depth || exitZ < 0.05) discard;

    vec3 p = closest / front - s * ray * (1.0 - smoothstep(0.62, 1.0, r));
    vec2 gas = graspGas(p * 4.8 - t * 0.095);
    vec2 fine = graspGas(p * 15.0 + gas.y * 1.85);
    float shear = 0.16 * p.y * p.x + 0.11 * p.z * p.y;
    float d = r - 1.0 + shear + (gas.x - 0.5) * 0.095 + (fine.y - 0.5) * 0.026;
    float rim = exp(-abs(d) * 13.0);
    float split = exp(-abs(d + 0.070 + 0.075 * (gas.y - 0.5)) * 42.0);
    float ripple2 = exp(-abs(d + 0.145 + 0.055 * (gas.x - 0.5)) * 32.0) * 0.65;
    float edge = exp(-abs(d) * 165.0) * smoothstep(0.28, 0.78, gas.y + 0.36 * (fine.x - 0.5));
    vec2 dir = q / max(0.00001, length(q));
    float lens = (0.026 + 0.030 * gas.y) * (rim - 0.74 * split + 0.42 * ripple2) + 0.082 * r * s;
    vec3 c = graspRefract(uv, dir * size.y / size * lens, entry);

    // Dark pressure trough behind the crest + cool pearlescent/champagne scattering.
    float shadow = (1.0 - smoothstep(-0.40, 0.05, d)) * (1.0 - smoothstep(5.0, 26.0, t));
    c *= 1.0 - vec3(0.86, 0.84, 0.74) * min(0.86, shadow * 0.86 + split * 0.46 + 0.22 * rim);
    c += mix(vec3(0.56, 0.78, 1.0), vec3(1.0, 0.84, 0.54), smoothstep(0.35, 0.75, gas.x)) * (0.34 * rim + 0.24 * split + 0.20 * ripple2);
    c += vec3(0.98, 0.985, 1.0) * edge * (0.36 + 1.35 * fine.x);
    float fade = smoothstep(0.0, 0.30 * radius, depth - entry) * (1.0 - smoothstep(1.08, 1.29, r));
    return vec4(c, pane.y * fade * min(1.0, 0.58 * shadow + 0.52 * rim + 0.40 * split + 0.28 * ripple2 + 0.38 * edge));
}

// Mode 43: World-space raymarched 3D nuclear condensation surge wall (cool dark volcanic base
// with wind-torn silk wisps backlit in crisp champagne-white).
vec4 sealMist(vec2 uv, float t, float radius) {
    float run = 1.0 - exp(-0.056 * t);
    float ring = max(0.08, material.x * 0.94);
    float height = 0.09 + 0.22 * run;
    float depth = graspDepth(uv);
    vec3 origin = -emitter / radius;
    vec3 ray = worldRay / radius;
    float width = 0.11 + 0.30 * run;
    vec2 limits = vec2(0.05, depth);
    if (abs(ray.y) > 0.000001) {
        vec2 y = (vec2(-0.06, 1.65 * height) - origin.y) / ray.y;
        limits = vec2(max(limits.x, min(y.x, y.y)), min(limits.y, max(y.x, y.y)));
    } else if (origin.y < -0.06 || origin.y > height * 1.65) discard;

    float a = max(1.e-10, dot(ray.xz, ray.xz));
    float closest = -dot(origin.xz, ray.xz) / a;
    vec2 mid = origin.xz + closest * ray.xz;
    vec2 radii = ring + vec2(-1.72, 1.52) * width;
    vec2 halfLength = sqrt(max(vec2(0.0), (radii * radii - dot(mid, mid)) / a));
    limits = vec2(max(limits.x, closest - halfLength.y), min(limits.y, closest + halfLength.y));
    if (limits.x >= limits.y) discard;
    vec2 hole = clamp(closest + vec2(-halfLength.x, halfLength.x), limits.xx, limits.yy);
    float skip = hole.y - hole.x;
    float span = limits.y - limits.x - skip;
    if (span <= 0.0) discard;

    float lengthInBlocks = span * length(ray);
    float quality = clamp(1440.0 / float(textureSize(SceneDepth, 0).y), 0.65, 1.0);
    float steps = clamp(lengthInBlocks * 15.0 * quality, 10.0, 36.0);
    float dt = span / steps;
    float heat = exp(-0.085 * max(0.0, t - 3.0));
    vec3 sum = vec3(0.0);
    float trans = 1.0;
    float stepSize = min(0.26, lengthInBlocks / steps);
    float offset = graspDither();

    for (int i = 0; i < 36; ++i) {
        if (float(i) + offset >= steps || trans < 0.025) break;
        float d0 = limits.x + dt * (float(i) + offset);
        vec3 p = origin + ray * (d0 + (d0 >= hole.x ? skip : 0.0));
        float d = length(p.xz);
        float drift = graspGas(vec3(p.xz / ring * 3.8, 0.9)).x - 0.5;
        float wake = (d - ring) / width + 0.54 * drift;
        if (abs(wake) > 1.48) continue;
        float h = p.y / height;
        vec3 coord = p * vec3(3.2, 4.0, 3.2);
        coord.xz *= 1.0 - 0.20 * run;
        coord.y += wake * 0.72 - t * 0.062;
        vec2 n = graspGas(coord);
        vec2 n2 = graspGas(coord.yzx * 2.55 + 2.05 * n.xyx);
        vec2 n3 = graspGas(coord.zxy * 6.2 + n2.y);
        vec2 fog = 0.50 * n + 0.34 * n2 + 0.16 * n3;
        float shape = 1.0 - abs(wake + 0.30 - 0.84 * (fog.x - 0.5)) - h;
        float density = smoothstep(-0.22, 0.28, shape + 1.80 * (fog.y - 0.52)) * smoothstep(-0.04, 0.12, h);
        density *= 1.0 - smoothstep(1.10, 1.56, h);
        float absorb = 1.0 - exp(-stepSize * (2.8 + 6.4 * fog.x) * density);
        float innerGlow = max(0.0, 0.52 - 0.50 * wake);
        float scatter = clamp(0.30 + 0.66 * h + 1.42 * (n.x - n2.x) + 0.56 * (n3.y - 0.5), 0.0, 1.0);
        // Atmospheric slate-ash body with crisp white-gold rim backlighting.
        vec3 dustCol = vec3(0.14, 0.16, 0.20) + vec3(0.46, 0.45, 0.44) * (0.18 + 0.62 * scatter + 0.36 * fog.x);
        dustCol += vec3(1.0, 0.86, 0.58) * heat * (0.16 + 0.86 * innerGlow + 0.42 * scatter);
        sum += dustCol * absorb * trans;
        trans *= 1.0 - absorb;
    }
    return graspVolume(sum, trans);
}

// Mode 44: Gravitational compression vignette and subtle chromatic vacuum drag.
vec4 sealSky(vec2 uv, vec2 size, float progress, float strength) {
    vec2 focus = pane.w > 0.05 ? clamp(0.5 + 0.5 * viewPoint.xy, vec2(0.05), vec2(0.95)) : vec2(0.5, 0.5);
    vec2 v = uv - focus;
    vec2 p = v * size / size.y;
    float r = length(p);
    float edge = smoothstep(0.20, 1.16, r);
    vec2 drag = (v * 0.036 + vec2(0.0, 0.014 * progress)) * edge * strength;
    vec3 col = 0.55 * dispersed(uv, drag) + 0.45 * texture(SceneColor, clamp(uv + drag * 0.42, vec2(0.001), vec2(0.999))).rgb;
    float vignette = edge * (0.46 + 0.36 * progress);
    col *= 1.0 - vec3(0.62, 0.60, 0.54) * vignette;
    col += vec3(0.62, 0.72, 0.92) * edge * progress * 0.16;
    return vec4(col, pane.y * clamp(edge * 0.90, 0.0, 1.0));
}

// Mode 45: Refined anamorphic celestial diffraction flare (pearl white + subtle champagne gold).
vec4 sealFlare(vec2 uv, vec2 size, float age, float radius) {
    float sight = graspSight(radius * 0.65);
    if (sight < 0.001) discard;
    vec2 p = (uv - 0.5 - 0.5 * viewPoint.xy) * size / size.y;
    float r = length(p);
    float span = clamp(0.50 * pane.z * radius / max(0.1, pane.w), 0.075, 0.52);
    float horiz = graspStreak(p, 1.0 / size.y) / (1.0 + abs(p.x) * 1.35);
    float vert = 0.68 * graspStreak(p.yx, 1.0 / size.y) / (1.0 + abs(p.y) * 1.65);
    float glow = exp(-r / (span * 0.88));
    float bloom = exp(-abs(p.y) / (0.068 * span) - abs(p.x) * 2.1);
    float energy = (0.95 * horiz + 0.58 * vert + 0.38 * bloom + 0.84 * glow) * exp(-0.085 * age);
    vec3 tint = mix(vec3(0.96, 0.78, 0.44), vec3(1.0, 0.992, 0.97), smoothstep(0.10, 0.52, energy));
    return vec4(tint, pane.y * sight * min(1.0, energy));
}

// Mode 46: High-craft 3D Volumetric Nuclear Core Eruption — folded luminous plasma veils,
// razor-thin Wilson condensation ring halo, and silk-like rising ionized ribbons rising from
// underground with deep negative space and zero plastic orange mush!
vec4 sealCoreEruption(vec2 uv, float t, float radius) {
    float surge = 1.0 - exp(-0.42 * t);
    float open = smoothstep(4.0, 22.0, t);
    float after = smoothstep(12.0, 46.0, t);
    float fade = 1.0 - smoothstep(32.0, 68.0, t);
    if (fade < 0.004) discard;

    float size = max(12.0, radius * (0.48 + 0.62 * surge));
    vec3 origin = -emitter / size;
    vec3 ray = worldRay / size;
    vec3 boxCenter = vec3(0.0, 0.95, 0.0);
    vec2 hit = graspBounds(origin - boxCenter, ray, vec3(1.92, 1.65, 1.92), graspDepth(uv));
    if (hit.x >= hit.y) discard;

    float span = (hit.y - hit.x) * length(ray);
    vec2 pixels = vec2(textureSize(SceneDepth, 0));
    float quality = clamp(1920.0 * inversesqrt(pixels.x * pixels.y), 0.62, 1.0);
    float steps = clamp(24.0 * quality * span, 12.0, 64.0);
    float dt = (hit.y - hit.x) / steps;
    float ds = span / steps;
    float offset = 0.28 + 0.44 * graspDither();
    vec3 p = origin + ray * (hit.x + dt * offset);

    float lightAge = exp(-0.068 * max(0.0, t - 5.0));
    float immersed = (1.0 - smoothstep(0.55, 1.65, length(emitter) / max(8.0, radius))) * smoothstep(2.0, 9.0, t);
    float tr = 1.0;
    vec3 sum = vec3(0.0);

    for (int i = 0; i < 64; ++i, p += ray * dt) {
        if (float(i) + offset >= steps || tr < 0.012) break;
        float r = length(p.xz);
        float d = length(p - vec3(0.0, 0.25 * surge, 0.0));
        if (d > 1.95 || p.y < -0.35) continue;

        vec3 flow = p * vec3(2.55, 1.25, 2.55);
        flow.y -= 0.11 * t;
        flow.xz += p.zx * vec2(-0.52, 0.52) * (p.y + 0.25 * open);
        vec2 cloud = graspGas(flow);
        vec2 silk = graspGas(flow * 2.75 + cloud.yxy * 1.65 + 0.28 * p.zxy);
        vec2 fine = graspGas(flow * 6.45 + silk.yyx * 1.38 + cloud.xxy * 0.72);
        vec2 gas = 0.54 * cloud + 0.31 * silk + 0.15 * fine;

        float ripple = 0.24 * (gas.y - 0.5) + 0.10 * (silk.x - 0.5);
        float light = smoothstep(0.32, 0.78, 0.36 * cloud.x + 0.39 * silk.x + 0.25 * fine.y);
        float breakUp = smoothstep(0.18, 0.84, gas.y + 0.36 * (silk.y - 0.5));
        float wisps = light * light * max(0.0, 2.0 * fine.y - 0.55);

        // 1) Compact blinding subterranean core heart that opens quickly into hollow filaments.
        float coreDist = length(p * vec3(1.0, 0.85, 1.0));
        float heart = (exp(-6.2 * coreDist * coreDist) * 1.65 + (1.0 - smoothstep(0.32, 0.86, coreDist + ripple)) * 0.55)
                    * (1.0 - open) * (1.0 - 0.85 * immersed);

        // 2) Delicate horizontal nuclear Wilson condensation collar expanding cleanly around mid-altitude!
        float collarH = p.y - (0.38 + 0.58 * surge) - 0.14 * (gas.x - 0.5);
        float collarR = abs(r - (0.72 + 0.76 * open) + 0.22 * ripple);
        float wilson = exp(-abs(collarH) * 15.0) * exp(-collarR * 9.5) * (0.38 + 1.18 * breakUp) * (1.0 - 0.55 * after);

        // 3) Rising folded luminous plasma veils curling back like aurora ribbons above the ground!
        float pole = length(p.xz + vec2(0.14, -0.10) * p.y);
        float foldCurve = pole - (0.48 + 0.38 * p.y * p.y * 0.35 + 0.42 * open) + 0.30 * ripple;
        float ribbon = exp(-abs(foldCurve) * 18.0) * smoothstep(-0.08, 0.42, p.y) * (1.0 - smoothstep(1.45, 2.25, p.y));
        float aurora = ribbon * (0.18 + 1.48 * light + 1.65 * wisps);

        // 4) Expanding translucent dome shell with fine luminous filaments & dark inner void!
        float shell = exp(-abs(d + ripple - (0.72 + 0.52 * open)) * 16.0) * (0.22 + 1.08 * breakUp) * (0.40 + light);

        float gap = smoothstep(open * 0.88 - 0.46, open * 0.88 + 0.08, d) * (1.0 - smoothstep(1.68, 1.94, d));
        float veil = (wilson * 1.15 + aurora * 1.05 + shell * 0.82) * gap;
        float nearFade = smoothstep(0.08, 0.72, length(p - origin));
        float optical = ds * (8.8 * heart + 2.55 * veil * (1.0 - 0.72 * after)) * nearFade * (1.0 - 0.54 * immersed);
        float alpha = 1.0 - exp(-optical);

        // High-craft celestial nuclear palette: deep indigo-ash shadow -> ionized ice -> champagne gold -> pure white!
        float energy = 0.18 * light + 0.55 * wilson + 0.68 * aurora + 0.44 * shell;
        float white = clamp(heart * 1.75 + lightAge * energy * 0.82, 0.0, 1.0);
        vec3 tint = mix(vec3(0.085, 0.095, 0.18), vec3(0.42, 0.76, 1.0), smoothstep(0.24, 0.82, gas.x) * 0.72);
        tint = mix(tint, vec3(1.0, 0.80, 0.45), smoothstep(0.42, 0.82, gas.y) * 0.92);
        vec3 c = mix(tint, vec3(1.0, 0.994, 0.982), white);
        c *= 0.72 + 0.36 * lightAge + 0.54 * white;
        sum += tr * alpha * c;
        tr *= 1.0 - alpha;
    }
    return graspVolume(sum, tr) * vec4(1.0, 1.0, 1.0, fade);
}

vec4 sealShader(vec2 uv, vec2 size) {
    if (pane.x == 40.0) return sealImpact(uv, size, axis.x, axis.y);
    if (pane.x == 41.0) return sealLight(uv, size, axis.x, axis.y);
    if (pane.x == 42.0) return sealWave(uv, size, axis.x, axis.y);
    if (pane.x == 43.0) return sealMist(uv, axis.x, axis.y);
    if (pane.x == 44.0) return sealSky(uv, size, axis.x, axis.y);
    if (pane.x == 45.0) return sealFlare(uv, size, axis.x, axis.y);
    if (pane.x == 46.0) return sealCoreEruption(uv, axis.x, axis.y);
    return vec4(0.0);
}
