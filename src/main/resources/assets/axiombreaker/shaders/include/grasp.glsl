// Grasp uses the same pre-HUD color and reversed depth as the glass facets.
// All fields except the very short exposure are depth-tested world surfaces.
float graspHash(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

float graspNoise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec3 x = vec3(1.0, 0.0, 0.0);
    vec3 y = x.zxy;
    vec3 z = x.yzx;
    return mix(mix(mix(graspHash(i), graspHash(i+x), f.x),
                   mix(graspHash(i+y), graspHash(i+x+y), f.x), f.y),
               mix(mix(graspHash(i+z), graspHash(i+x+z), f.x),
                   mix(graspHash(i+y+z), graspHash(i+x+y+z), f.x), f.y), f.z);
}

float graspTurbulence(vec3 p) {
    mat3 twist = mat3(0.00, 0.80, 0.60, -0.80, 0.36, -0.48, -0.60, -0.48, 0.64);
    float v = 0.53 * graspNoise(p);
    p = twist * p * 2.17 + 1.21;
    v += 0.27 * graspNoise(p);
    p = twist * p * 2.04 - 9.15;
    v += 0.14 * graspNoise(p);
    return v + 0.06 * graspNoise(twist * p * 2.11);
}

vec3 dispersed(vec2 uv, vec2 offset) {
    vec3 c = through(uv, offset);
    return vec3(through(uv, offset * 0.74).r, c.g, through(uv, offset * 1.22).b);
}

// The world terminates at four mathematical planes. Neighboring narrow
// strips see *different* world coordinates, with no rubber-band deformation.
vec4 graspEdge(vec2 q, vec2 uv, vec2 size, float time, float speed) {
    vec2 v = abs(q);
    float d = max(v.x, v.y) - 0.86;
    float px = max(fwidth(d), 0.0006);
    float belt = 1.0 - smoothstep(0.002, 0.139, abs(d));
    if (belt < 0.003) discard;
    vec2 n = vec2(dFdx(d), dFdy(d));
    n /= max(length(n), 0.000001);
    float longitudinal = v.x > v.y ? q.y : q.x;
    float band = floor(d * 53.0);
    float cut = grain(band + 2.0);
    float slide = (0.006 + 0.023 * speed) * (0.26 + cut * 0.93) * sign(d + 0.0001);
    vec2 offset = (n + vec2(-n.y, n.x) * (cut - 0.44) * 2.0) * slide * belt * size.y / size;
    vec3 world = dispersed(uv, offset);
    float stroke = 1.0 - smoothstep(0.0015, 0.002 + px, abs(d));
    float inner = exp(-36.0 * abs(d));
    float grid = 1.0 - smoothstep(0.0, 0.05, abs(fract(d * 43.0 + 0.5) - 0.5));
    float pulse = pow(0.5 + 0.5 * cos(longitudinal * 9.0 + time * 0.37 + 5.0 * cut), 6.0);
    float dark = (0.2 + 0.43 * cut) * belt;
    vec3 tint = world * (1.0 - dark) + vec3(0.015, 0.105, 0.33) * belt;
    tint += vec3(0.025, 0.57, 1.0) * (0.64 * inner + grid * belt * (0.11 + pulse * 0.65));
    tint += vec3(0.58, 0.92, 1.0) * stroke + vec3(0.23, 0.41, 0.72) * pulse * inner;
    return vec4(tint, pane.y * min(1.0, 1.85 * belt));
}

// Keep the photosphere neutral. Only light from the world behind the
// lens splits into colours, with the strongest deflection just off the limb.
vec4 graspCore(vec2 q, vec2 uv, vec2 size, float time, float charge) {
    float r = length(q);
    if (r > 1.0) discard;
    if (r <= .289) return vec4(vec3(1.0), pane.y);
    vec2 n = q / r;
    float a = atan(n.y, n.x);
    float d = max(0.0, r - .30);
    float halo = exp(-7.8 * d);
    float bend = exp(-4.9 * d) * (.64 + .36 * charge);
    float ripple = sin(a * 5.0 + time * .22 + sin(a * 9.0 - time * .11));
    vec2 ray = n + vec2(-n.y, n.x) * (.07 + .062 * ripple);
    vec2 offset = -ray * size.y / size * bend * (.046 + .016 * sin(d * 21.0));
    vec3 col = dispersed(uv, offset);
    float caustic = exp(-95.0 * abs(d - .087 - .008 * ripple));
    float fringe = exp(-55.0 * abs(d - .18 + .017 * ripple));
    col *= 1.0 - .52 * exp(-27.0 * abs(d - .13));
    col += vec3(1.00, .995, .987) * (halo * 1.18 + .49 * caustic);
    col += vec3(.68, .87, 1.0) * (.29 * fringe + halo * .28);
    float limb = smoothstep(.296, .318, r);
    return vec4(mix(vec3(1.0), col, limb), pane.y * (1.0 - smoothstep(.48, .97, r)));
}

// A refractive, closed shell with a grazing reflection. Leave its interior
// transparent enough for the converging stars and the actual impact site.
vec4 graspShell(vec2 q, vec2 uv, vec2 size, float phase, float power) {
    vec2 p = q / .85;
    float r = length(p);
    if (r > 1.09) discard;
    vec2 n = p / max(.001, r);
    float z = sqrt(max(.0, 1.0 - r*r));
    float edge = abs(1.0 - r);
    float rim = exp(-edge * 19.0);
    float line = exp(-edge * 155.0);
    float pull = smoothstep(.63, 1.0, phase);
    float wave = sin(z * 26.0 + phase * 19.0 + p.x * 2.5);
    float reflection = pow(max(0.0, dot(vec3(p,z), vec3(-.49,.68,.54))), 24.0);
    vec2 bend = n * size.y / size * (r*z * (.048 + .08*pull) + .024 * rim);
    vec3 col = dispersed(uv, bend * (1.0 + .15 * wave));
    col *= .84 - .35 * pull;
    col += vec3(.39, .74, 1.0) * (.13 + .72 * rim + .069 * wave + .52 * reflection);
    col += vec3(1.0) * (line + .34 * pull * rim);
    float alpha = .26 + .12 * power + .57 * rim + .15 * pull;
    return vec4(col, pane.y * min(1.0, alpha) * (1.0 - smoothstep(1.0, 1.09, r)));
}

vec4 graspMach(vec2 q, vec2 uv, vec2 size, float phase, float power) {
    float r = length(q);
    float d = r - .78;
    if (abs(d) > .21) discard;
    float front = exp(-34.0 * abs(d));
    float back = exp(-51.0 * abs(d + .087));
    float pressure = (.016 + .024 * power) * (front - .65 * back);
    vec3 col = dispersed(uv, q / r * pressure * size.y / size);
    col += vec3(.68, .87, 1.0) * (.91 * front + .34 * back) * (1.0 - .65 * phase);
    return vec4(col, pane.y * (1.0 - smoothstep(.03, .21, abs(d))));
}

vec4 graspWave(vec2 q, vec2 uv, vec2 size, float age, float force) {
    float r = length(q);
    float front = r - 0.80;
    if (abs(front) > 0.195) discard;
    vec2 n = q / max(0.001, r);
    float ring = exp(-abs(front) * 27.0);
    float second = exp(-abs(front + 0.083) * 100.0);
    float thin = exp(-abs(front) * 170.0);
    float push = (0.042 + 0.029 * force) * (ring - 0.42 * second) * pane.y;
    vec3 col = dispersed(uv, n * push * size.y / size);
    col *= 1.0 - 0.47 * exp(-abs(front + 0.029) * 71.0);
    col += vec3(1.0, 0.62, 0.19) * (0.57 * ring + 0.38 * second) + vec3(0.9, 0.96, 1.0) * thin;
    return vec4(col, pane.y * (1.0 - smoothstep(0.01, 0.194, abs(front))));
}

// A rolling, turbulent photosphere. Sample a curved surface so the boiling
// front turns over its own rim as the center rises and cools.
vec4 graspFire(vec2 q, float age, float seed, bool cloud) {
    float r = length(q);
    if (r > 1.0) discard;
    float depth = sqrt(max(0.0, 1.0 - dot(q, q)));
    vec3 p = vec3(q, depth) * (cloud ? 2.35 : 3.8);
    p.y -= age * (cloud ? 2.4 : 1.68);
    p.z += age * 0.81 + seed * 7.13;
    float broad = graspNoise(p * 0.98);
    float boil = graspTurbulence(p + (broad - 0.5) * 1.68);
    float flame = 1.0 - r + (boil - 0.57) * 0.83 + 0.27 * (broad - 0.49);
    float density = smoothstep(0.06, 0.39, flame) * (1.0 - smoothstep(0.78, 1.0, r));
    float heat = 1.13 * flame + 0.32 * boil + 0.21 * broad - 0.65 * age;
    if (cloud) heat = 0.34 * flame + 0.75 * boil - 0.39 * age;
    float roll = 0.75 * depth + 0.24 * q.y + 0.38 * broad;
    vec3 cool = mix(vec3(0.026, 0.029, 0.065), vec3(0.34, 0.40, 0.51), roll * boil);
    vec3 fire = mix(cool, vec3(0.87, 0.22, 0.034), smoothstep(0.15, 0.52, heat));
    fire = mix(fire, vec3(1.0, 0.79, 0.32), smoothstep(0.41, 0.67, heat));
    fire = mix(fire, vec3(1.0, 1.0, 0.94), smoothstep(0.58, 0.91, heat));
    if (!cloud) {
        float plasma = (1.0 - smoothstep(0.14, 0.92, age)) * smoothstep(0.06, 0.49, heat);
        vec3 blue = mix(vec3(0.12, 0.54, 1.0), vec3(0.93, 1.0, 1.0), smoothstep(0.28, 0.7, heat));
        fire = mix(fire, blue, plasma);
        fire += vec3(0.13, 0.37, 0.56) * (1.0 - smoothstep(0.0, 0.55, age)) * boil;
    }
    return vec4(fire, pane.y * density);
}

vec4 graspExposure(vec2 uv, vec2 size, float phase, float energy) {
    vec2 d = (uv - (0.5 + 0.5 * viewPoint.xy)) * size / size.y;
    float r = length(d);
    float a = atan(d.y, d.x);
    vec3 scene = texture(SceneColor, uv).rgb;
    float luma = dot(scene, vec3(0.2126, 0.7152, 0.0722));
    float z = texture(SceneDepth, uv).r;
    float contour = smoothstep(0.018, 0.18, (abs(dFdx(z)) + abs(dFdy(z))) / max(0.00001, z));
    float stroke = grain(floor(a * 129.0));
    float speed = smoothstep(0.66, 0.98, stroke) * smoothstep(0.12, 0.75, r + stroke * 0.21 - phase * 0.18);
    float spike = 0.006 / max(0.002, abs(d.x)) + 0.0025 / max(0.001, abs(d.y));
    float ring = exp(-145.0 * abs(r - 0.26 * phase * (1.0 + energy * 0.27)));
    vec3 ink = vec3(0.009, 0.018, 0.043) + vec3(0.047, 0.11, 0.23) * luma * luma;
    ink += vec3(0.45, 0.72, 1.0) * (0.85 * contour + speed * 0.67 + ring * 0.82);
    ink += vec3(0.93, 1.0, 1.0) * ((0.13 + 0.43 * spike) * exp(-r * 2.3) + exp(-r * 16.0));
    ink = mix(ink, vec3(1.0, 0.99, 0.87), 1.0 - smoothstep(0.05, 0.072, r - 0.029 * stroke));
    return vec4(ink, pane.y);
}

// Reconstruct the distance from the emitter to the visible terrain using
// reversed depth. Lighting falls off in blocks, independent of FOV or resolution.
vec4 graspLight(vec2 uv, vec2 size, bool blast) {
    vec3 scene = texture(SceneColor, uv).rgb;
    float z = texture(SceneDepth, uv).r;
    float depth = pane.w * max(0.000001, viewPoint.z) / max(0.000001, z);
    vec2 ndc = uv * 2.0 - 1.0;
    vec2 aspect = vec2(size.x / size.y, 1.0);
    vec2 delta = (ndc * depth - viewPoint.xy * pane.w) * aspect / max(pane.z, 0.01);
    float dist = length(vec3(delta, depth - pane.w));
    vec2 screen = (ndc - viewPoint.xy) * aspect * 0.5;
    float r = length(screen);
    float t = max(0.0, axis.x);
    float energy = axis.y;
    float coverage = 1.0 - smoothstep(0.85, 1.85, length(viewPoint.xy));
    float span = blast ? 16.0 + 112.0 * pow(clamp((energy - .24) / .76, .0, 1.0), 1.0 / .68) : 16.0 + 36.0 * energy;
    float falloff = exp(-dist * 1.65 / span);
    float wave = blast ? exp(-abs(dist - span * (1.0 - exp(-0.14 * t)) * 1.85) * 0.31) : 0.0;
    float strength = blast ? 1.0 - smoothstep(1.0, 24.0, t) : 0.34 + 0.66 * energy;
    float shadow = blast ? 0.73 : 0.50;
    float high = smoothstep(0.78, 0.99, min(scene.b, max(scene.r, scene.g)));
    float sky = 1.0 - smoothstep(0.000001, 0.00030, z);
    float shade = shadow * (1.0 - high * (1.0 - sky)) * (0.65 + 0.35 * smoothstep(0.0, 0.65, r));
    vec3 tinted = scene * (1.0 - shade * vec3(1.12, 0.93, 0.62));
    vec3 color = blast ? mix(vec3(1.0, .94, .64), vec3(1.0, .29, .06), smoothstep(7.0, 26.0, t)) : vec3(.84, .94, 1.0);
    float bloom = exp(-r * (blast ? 5.8 : 11.5)) * 0.19;
    tinted += color * (falloff * (0.24 + 0.82 * scene) * (blast ? 1.55 : 0.76) + wave * 0.63 + bloom);
    tinted += vec3(0.96, 0.98, 1.0) * falloff * falloff * (blast ? 1.28 : 0.34);
    return vec4(tinted, pane.y * coverage * strength);
}

// Flat pieces of the scene slide in opposite directions along the cut.
// The offset is locked to travelled distance, even when the hand reverses.
vec4 graspShear(vec2 q, vec2 uv, vec2 size) {
    float seed = axis.y;
    float travel = axis.x;
    float edge = abs(q.x + q.y * (seed - 0.5) * 0.27);
    if (edge > 0.93) discard;
    vec2 g = vec2(dFdx(q.y), dFdy(q.y));
    vec2 normal = g / max(length(g), 0.00001);
    vec2 tangent = vec2(-normal.y, normal.x);
    float k = 0.5 + 0.5 * sin(1.43 * travel + 21.2 * seed);
    float band = step(0.36, q.y);
    float tilt = sign(seed - 0.5) * (0.016 + 0.024 * k) * (1.0 - 1.48 * band);
    vec2 shift = (tangent * tilt + normal * (seed - 0.5) * 0.048) * size.y / size;
    vec3 sky = dispersed(uv, shift);
    float mask = 1.0 - smoothstep(0.82, 0.932, edge);
    float line = 1.0 - smoothstep(0.01, max(0.026, fwidth(q.y) * 1.45), abs(q.y + 0.86));
    float streak = pow(1.0 - min(1.0, abs(q.x - k * 1.8 + 0.9)), 4.0);
    vec3 col = mix(sky * vec3(0.62, 0.85, 1.0), vec3(0.02, 0.09, 0.26), 0.17 + 0.3 * band);
    col += vec3(0.11, 0.47, 1.0) * (0.12 + 0.19 * k + 0.22 * streak);
    col += vec3(0.74, 0.96, 1.0) * line * (0.56 + streak);
    return vec4(col, pane.y * mask);
}

vec4 graspSun(vec2 q, float age, float power) {
    float r = length(q);
    if (r > 1.0) discard;
    float depth = sqrt(max(0.0, 1.0 - r*r));
    float turbulence = graspTurbulence(vec3(q*8.0, depth*6.0-age*2.2));
    float boundary = .79 + .035 * (turbulence-.5);
    float surface = 1.0-smoothstep(boundary-.045,boundary+.015,r);
    float glare = exp(-5.6*abs(r-boundary));
    float plasma = exp(-78.0*abs(r-boundary));
    vec3 corona = vec3(1.0,.39,.025) * glare;
    corona += vec3(1.0,.93,.52)*plasma;
    vec3 sun = mix(vec3(1.0,.70,.21), vec3(1.0,.995,.94), (1.0-smoothstep(.1,.51,r)));
    sun += .14 * depth;
    return vec4(mix(corona,sun,surface),pane.y * (1.0-smoothstep(.83,1.0,r)));
}

// A single shear at the projected bottom plane. Clamp its reflection to
// the lower edge if a rapid upward pull has already put the ground offscreen.
vec4 graspSever(vec2 uv, vec2 size) {
    float h = clamp(.5 + .5 * viewPoint.y, .084, .91);
    float y = uv.y - h;
    float age = axis.x;
    float impulse = exp(-age * 9.8);
    float line = abs(y);
    float band = exp(-line * 15.0);
    float shard = grain(floor(y * 109.0));
    float offset = sign(y) * band * (.008 + .056 * shard) * impulse;
    vec3 world = dispersed(uv, vec2(offset, sign(y) * .011 * band * impulse));
    float echo = exp(-270.0 * abs(line - .28 * age));
    float streak = exp(-line * 470.0) + .44 * exp(-line * 86.0);
    world *= 1.0 - .56 * band;
    world += vec3(.05, .37, .96) * (band * .88 + .7 * echo);
    world += vec3(.82, 1.0, 1.0) * streak * (1.4 + 1.9 * impulse) * axis.y;
    return vec4(world, pane.y * min(1.0, band * 2.9 + echo));
}

// Incoming light bends inward with the charge. Preserve a quiet, optically
// stable region at the crosshair no matter where the source is in the world.
vec4 graspConvergence(vec2 uv, vec2 size) {
    vec2 v = (uv - .5) * 2.0;
    float edge = max(abs(v.x), abs(v.y));
    if (edge < .46) discard;
    float k = smoothstep(.46, 1.04, edge);
    vec2 d = v * size / size.y;
    float a = atan(d.y, d.x);
    float seed = grain(floor(a * 93.0));
    float slide = fract(length(d) * .87 + axis.x * (.033 + .043 * seed) + seed);
    float rays = pow(slide, 8.0) * smoothstep(.64, .97, seed);
    float facing = .5 + .5 * dot(normalize(d), viewPoint.xy);
    float pressure = k * (.32 + .68 * facing);
    vec3 col = dispersed(uv, v * (.003 + .018 * rays) * pressure);
    col *= 1.0 - (.37 + .39 * axis.y) * k;
    col += vec3(.05,.32,.96) * pressure * (.31 + .85 * rays);
    col += vec3(.69,.93,1.0) * pow(rays, 3.0) * k;
    return vec4(col, pane.y * k);
}

// These quads cover only faces opened by a committed excavation batch.
// Continuing excavation removes stale walls from the depth buffer.
vec4 graspAfterheat(vec2 uv) {
    float z = texture(SceneDepth, uv).r;
    if (z < .000001 || abs(z * 1.00010 - gl_FragCoord.z) > z * .00035) discard;
    float age = axis.x;
    float fade = smoothstep(3.0, 15.0, age) * (1.0 - smoothstep(76.0, 186.0, age));
    float rock = graspNoise(vec3(material * .32, 7.4));
    float band = graspNoise(vec3(material * 1.17 + rock * 2.4, 4.7));
    float seams = 1.0 - smoothstep(.012, .064, abs(band - .52));
    float glow = (.34 + .58 * rock + .42 * seams) * (.9 + .1 * sin(age * .17 + rock * 16.0));
    vec3 scene = texture(SceneColor, uv).rgb;
    vec3 hot = scene * .58 + vec3(1.0,.15,.012) * glow;
    hot += vec3(1.0,.65,.17) * seams * rock * .75;
    return vec4(hot, pane.y * fade * .88);
}

vec4 grasp(vec2 uv, vec2 size) {
    if (pane.x == 25.0) return graspShell(material, uv, size, axis.x, axis.y);
    if (pane.x == 26.0) return graspMach(material, uv, size, axis.x, axis.y);
    if (pane.x == 22.0) return graspSever(uv, size);
    if (pane.x == 23.0) return graspConvergence(uv, size);
    if (pane.x == 24.0) return graspAfterheat(uv);
    if (pane.x == 16.0) return graspSun(material, axis.x, axis.y);
    if (pane.x == 21.0) return graspShear(material, uv, size);
    if (pane.x >= 19.0) return graspLight(uv, size, pane.x == 19.0);
    if (pane.x == 13.0) return graspEdge(material, uv, size, axis.x, axis.y);
    if (pane.x == 14.0) return graspCore(material, uv, size, axis.x, axis.y);
    if (pane.x == 15.0) return graspWave(material, uv, size, axis.x, axis.y);
    if (pane.x == 17.0) return graspExposure(uv, size, axis.x, axis.y);
    return graspFire(material, axis.x, axis.y, pane.x == 18.0);
}
