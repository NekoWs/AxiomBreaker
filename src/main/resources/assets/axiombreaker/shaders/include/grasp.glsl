// Grasp uses the same pre-HUD color and reversed depth as the glass facets.
// Projected effects and world surfaces share the same emitter coordinates.
vec3 dispersed(vec2 uv, vec2 offset) {
    vec3 c = through(uv, offset);
    return vec3(through(uv, offset * 0.74).r, c.g, through(uv, offset * 1.22).b);
}

#include <axiombreaker:grasp_magic.glsl>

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

// A shell in world space. Its leading surface intersects the ground at
// the actual circular footprint even when viewed almost edge-on.
vec4 graspShell(vec2 uv, vec2 size, float phase, float radius) {
    vec3 ray = normalize(worldRay);
    float z = dot(ray,emitter);
    vec3 closest = z*ray - emitter;
    float r = length(closest) / max(radius,.01);
    if (r>1.075 || z < -radius) discard;
    float depth = graspAirDepth(uv) * length(worldRay);
    float nearZ = z - radius * sqrt(max(.0,1.0-r*r));
    if (depth<nearZ) discard;
    float contact = smoothstep(.0,.12*radius,depth-nearZ);
    vec2 q = (uv - .5 - viewPoint.xy*.5)*size/size.y;
    vec2 n = q / max(.001,length(q));
    float s = sqrt(max(.0,1.0-r*r));
    float pull = smoothstep(.61,1.0,phase);
    vec3 face = (closest - ray*(s*radius))/radius;
    vec2 gas = graspGas(face*3.2 - phase*1.5);
    vec2 streak = graspGas(face.zxy*9.1 + .84*gas.xyx + phase*2.9);
    float shift = .012*(streak.y-.5) + .024*(gas.x-.5);
    float edge = abs(r-1.+shift);
    float rim = exp(-14.*edge);
    float caustic = exp(-117.*edge);
    float bend = (.078+.074*pull)*r*s + rim*(.014+.032*gas.x);
    vec3 c = dispersed(uv, n * size.y / size * (bend+.58*shift));
    float inner = 1.-smoothstep(.81,1.0,r);
    float shroud = smoothstep(.01,.34,phase)*(.72+.18*pull);
    float shade = inner * smoothstep(.06,.32,phase);
    c *= 1.-min(.98,.27*rim+.66*shade+.25*pull)*vec3(1.0,.89,.68);
    c += vec3(.053,.115,.192)*shade*smoothstep(.43,.78,gas.y+.45*(streak.x-.5));
    float lace = exp(-47.*abs(r-.87+shift*4.5)) * smoothstep(.29,.72,gas.y);
    float halo = (.37*rim+.54*lace+.22*streak.y*rim)*(.51+gas.y);
    c += vec3(.35,.66,1.)*halo;
    c += vec3(.93,.982,1.)*((.36+.66*streak.y)*caustic+.25*rim*pull);
    float glint = exp(-abs(q.y)*91.-abs(q.x)*6.);
    float hot = exp(-r*(10.-3.*pull)) + .41*exp(-r*3.5);
    c += vec3(.62,.81,1.)*(hot+.28*glint)*shroud;
    c += vec3(.92,.96,1.)*shroud*(1.22*exp(-r*26.)+.51*glint*pull);
    float inside = 1.-smoothstep(.99,1.074,r);
    return vec4(c,pane.y*contact*inside*min(1.,.56+.44*rim+.14*pull+.29*shroud));
}

vec4 graspMach(vec2 q, vec2 uv, vec2 size, float phase, float power) {
    float r = length(q);
    float d = r - .78;
    if (abs(d) > .21) discard;
    float front = exp(-34.0 * abs(d));
    float back = exp(-51.0 * abs(d + .087));
    float mist = graspGas(vec3(q*4.,phase*2.3)).x;
    float pressure = (.016 + .024 * power) * (front - .65 * back) * (.82+.35*mist);
    vec3 col = dispersed(uv, q / r * pressure * size.y / size);
    col += vec3(.68, .87, 1.0) * (.78 * front + .26 * back) * (.32+1.11*mist) * (1.0 - .65 * phase);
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

// Relight the visible terrain in world space. A fast pressure front moves
// over the surface, followed by a broader pool of amber reflected light.
vec4 graspLight(vec2 uv, vec2 size, bool blast, bool star) {
    float depth = graspAirDepth(uv);
    vec3 world = worldRay * depth;
    vec3 delta = world - emitter;
    vec2 screen = (uv-.5-.5*viewPoint.xy)*size/size.y;
    float r = length(screen);
    float t = max(.0, axis.x);
    float energy = axis.y;
    float coverage = 1.0 - smoothstep(1.12,2.12,length(viewPoint.xy));
    float span = blast ? 14.+38.*energy : 17.+34.*energy;
    float dist = length(delta);
    float nearGlow = exp(-dist*1.27/span);
    float sky = smoothstep(500.,1500.,depth);
    float power = blast ? exp(-.047 * max(.0,t-3.5)) : .33+.67*energy;
    float walk = (1.0-exp(-.092*t)) * 3.27 * span;
    float ring = blast ? exp(-abs(dist-walk) * .23) * (1.-sky) : .0;
    vec2 dir = screen/max(.001,r);
    float border = min(min(uv.x,1.-uv.x),min(uv.y,1.-uv.y));
    vec2 bend = dir*size.y/size*.029*ring*smoothstep(.0,.065,border);
    vec3 scene = texture(SceneColor,uv+bend).rgb;
    float shade = smoothstep(.08,.95,r);
    // Resolve incident light on world-facing facets. A nearby tree or
    // ridge briefly silhouettes against the blast instead of turning flat gold.
    vec3 normal = cross(dFdx(world),dFdy(world));
    normal /= max(.000001,length(normal));
    if (dot(normal,world)>0.) normal = -normal;
    vec3 toSource = vec3(.0,blast ? .41*span : .0,.0)-delta;
    float diffuse = max(.0,dot(normal,toSource/max(.01,length(toSource))));
    float bounce = blast ? .29 + 1.40*sqrt(diffuse) : 1.;
    if (blast && sky < .5 && dist < span*2.7) {
        vec2 source = .5 + .5*viewPoint.xy;
        source.y += .19*span*pane.z/max(.15,pane.w);
        float blocked = .0;
        for (int i=1; i<=5; ++i) {
            float u = float(i)*.125;
            vec2 sampleUV = mix(uv,source,u);
            float plane = 1./mix(1./depth,1./max(.15,pane.w),u);
            float hit = graspDepth(sampleUV);
            blocked += smoothstep(1.35,6.,plane-hit);
        }
        bounce *= 1.-.56*smoothstep(.0,2.6,blocked);
    }
    float white = smoothstep(.74,.98,min(scene.r,min(scene.g,scene.b)));
    vec3 col = scene * (1.-vec3(.72,.61,.46)*(.56+.45*shade)*(1.-.52*white));
    vec3 color = blast ? mix(vec3(1.0,.94,.77),vec3(1.,.43,.14),smoothstep(1.,13.,t)) : vec3(.77,.90,1.);
    float projected = clamp(.5*pane.z*span/max(.15,pane.w),.038,1.12);
    float bloom = exp(-r/max(.045,projected*.75))*(blast ? .27+.73*smoothstep(.47*pane.w,.94*pane.w,depth) : 1.);
    vec3 incident = color*(.25+1.3*scene) + vec3(.16,.105,.037);
    col += incident * (nearGlow * (blast ? 1.23*bounce : .76) + ring * .32);
    col += color * (bloom * (blast ? .58 : .20) + nearGlow*nearGlow*.35);
    if (blast) {
        // Horizontal scattering from the luminous envelope, not a laser.
        float rim = exp(-abs(screen.y-.015)*36.0-abs(screen.x)*3.8);
        col += vec3(1.0,.725,.41)*rim * .70 * exp(-.101*t);
    }
    if (star) {
        // A high core behind thin vanilla clouds needs a halo wider than
        // its depth-tested disc. Opaque foreground terrain still occludes it.
        float sizeOnScreen = max(.001,.5*pane.z*t/max(pane.w,.05));
        float ratio = r/sizeOnScreen;
        float visibility = max(smoothstep(.72*pane.w,pane.w,depth),
            smoothstep(.51,.79,min(scene.r,min(scene.g,scene.b))));
        float veil = exp(-ratio*.52);
        float glow = exp(-abs(screen.y)/(.002+sizeOnScreen*.067)-2.8*abs(screen.x));
        col += visibility * (vec3(.67,.852,1.)*(.45*veil+.18*glow)
                + vec3(.99,.994,1.)*1.7*exp(-ratio*ratio*.56));
    }
    return vec4(col,pane.y * coverage * power);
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
    vec2 v = (uv-.5)*2.0;
    float edge = smoothstep(.28,1.27,length(v));
    float facing = .5+.5*dot(v / max(.001,length(v)),viewPoint.xy);
    float pressure = edge * (.44+.56*facing);
    vec2 d = v*.022 * pressure * (.49+.51*axis.y);
    vec3 col = .63*dispersed(uv,d)+.37*texture(SceneColor,uv+d*.38).rgb;
    col *= 1.-vec3(.60,.49,.35)*edge;
    col += vec3(.31,.53,.84)*pressure*.29;
    return vec4(col,pane.y*edge);
}

// These quads cover only faces opened by a committed excavation batch.
// Continuing excavation removes stale walls from the depth buffer.
vec4 graspAfterheat(vec2 uv) {
    float z = texture(SceneDepth, uv).r;
    if (z < .000001 || abs(z * 1.00010 - gl_FragCoord.z) > z * .00035) discard;
    float age = axis.x;
    float fade = smoothstep(3.0, 15.0, age) * (1.0 - smoothstep(76.0, 186.0, age));
    // Heat lingers in fissures. The broad faces cool to charcoal well
    // before the hottest cracks, keeping the actual block silhouettes.
    vec2 ash = graspGas(vec3(material/16.0, 17.0));
    vec2 stone = graspGas(vec3(material/4.0 + ash*1.67, 7.0));
    vec2 fine = graspGas(vec3(material + stone*1.27, 3.5));
    float rock = .51*ash.x + .33*stone.x + .16*fine.x;
    float seam = abs(stone.y*.72 + .28*fine.y - .51);
    float aa = clamp(fwidth(seam),.002,.057);
    float cracks = 1.0 - smoothstep(.004,.022+aa,seam);
    float cooling = smoothstep(15.,170.,age);
    float field = smoothstep(.25+.37*cooling,.68+.28*cooling,rock);
    float heat = field*(.74+.22*fine.y)+cracks*(.27+1.1*field);
    vec3 scene = texture(SceneColor, uv).rgb;
    vec3 charred = scene*(.27 + .37*stone.y) + vec3(.033,.024,.021)*ash.y;
    vec3 emission = vec3(1.54,.286,.029)*heat*heat;
    emission += vec3(.48,.062,.01)*field + vec3(.95,.47,.14)*cracks*field*field;
    vec3 hot = 1.-(1.-charred)*exp(-emission);
    return vec4(hot,pane.y*fade*.93);
}

vec4 grasp(vec2 uv, vec2 size) {
    if (pane.x == 33.0) return graspGlint(material, axis.x, axis.y);
    if (pane.x == 32.0) return graspFlyby(uv, size, axis.x, axis.y);
    if (pane.x == 27.0) return graspLaunch(uv, size, axis.x, axis.y);
    if (pane.x == 28.0) return graspRail(material, uv, size, axis.x, axis.y);
    if (pane.x == 29.0) return graspLight(uv,size,false,true);
    if (pane.x == 30.0) return graspImpact(uv, size, axis.x, axis.y, true);
    if (pane.x == 31.0) return graspDust(uv, axis.x, axis.y);
    if (pane.x == 25.0) return graspShell(uv, size, axis.x, axis.y);
    if (pane.x == 26.0) return graspMach(material, uv, size, axis.x, axis.y);
    if (pane.x == 22.0) return graspSever(uv, size);
    if (pane.x == 23.0) return graspConvergence(uv, size);
    if (pane.x == 24.0) return graspAfterheat(uv);
    if (pane.x == 16.0) return graspNova(uv, axis.x, axis.y);
    if (pane.x == 21.0) return graspShear(material, uv, size);
    if (pane.x >= 19.0) return graspLight(uv, size, pane.x == 19.0, false);
    if (pane.x == 13.0) return graspEdge(material, uv, size, axis.x, axis.y);
    if (pane.x == 14.0) return graspCore(material, uv, size, axis.x, axis.y);
    if (pane.x == 15.0) return graspWave(material, uv, size, axis.x, axis.y);
    if (pane.x == 17.0) return graspImpact(uv, size, axis.x, axis.y, false);
    return graspJet(material, uv, axis.x, axis.y);
}
