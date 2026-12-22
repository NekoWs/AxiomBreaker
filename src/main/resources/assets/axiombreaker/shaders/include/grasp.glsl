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
    // Keep the lens displacement, but limit the spectral separation of
    // nearby shards to a fine fringe even at the strongest part of the bend.
    vec2 split = offset * min(.12, max(1.35,size.y*.0018)/max(1.,length(offset*size)));
    vec3 col = through(uv, offset);
    vec3 spectrum = vec3(through(uv,offset-split).r, col.g, through(uv,offset+split).b);
    col = mix(col,spectrum,.74);
    float caustic = exp(-95.0 * abs(d - .087 - .008 * ripple));
    float fringe = exp(-55.0 * abs(d - .18 + .017 * ripple));
    col *= 1.0 - .52 * exp(-27.0 * abs(d - .13));
    col += vec3(1.00, .995, .987) * (halo * 1.18 + .49 * caustic);
    col += vec3(.68, .87, 1.0) * (.29 * fringe + halo * .28);
    float limb = smoothstep(.296, .318, r);
    return vec4(mix(vec3(1.0), col, limb), pane.y * (1.0 - smoothstep(.48, .97, r)));
}

// Collapse a spherical region of the actual scene. Advect the refractive
// ridges tangentially, so the sky and terrain visibly roll into the point.
vec4 graspShell(vec2 uv, vec2 size, float phase, float radius) {
    // The whole exposure follows the implosion. In the last two ticks
    // hold the tiny surviving light against the dimmed world.
    float pull = smoothstep(.38,.90,phase);
    vec2 v = uv - .5 - viewPoint.xy*.5;
    vec2 q = v*size/size.y;
    float screen = length(q);
    float sight = graspSight(1.7);
    float closing = smoothstep(.52,.93,phase);
    float periphery = smoothstep(.06,.77,screen);
    float drag = sin(closing*3.14159)*sight;
    vec2 shiftUV = v * (.13*drag*periphery);
    vec3 pulled = texture(SceneColor,uv+shiftUV).rgb;
    if (drag > .01) {
        pulled = pulled*.28 + texture(SceneColor,uv+.67*shiftUV).rgb*.25 +
                 texture(SceneColor,uv+.36*shiftUV).rgb*.24 + texture(SceneColor,uv).rgb*.23;
    }
    vec3 quiet = pulled * vec3(.164,.234,.39) + vec3(.006,.014,.047);
    quiet += vec3(.39,.64,1.)*exp(-screen*23.)*(.47+.73*closing);
    float eclipse = sight*(.68-.32*sin(phase*3.14159)+.23*closing);
    vec4 background = vec4(quiet, pane.y*eclipse);
    vec3 ray = normalize(worldRay);
    float z = dot(ray,emitter);
    vec3 closest = z*ray - emitter;
    float r = length(closest) / max(radius,.01);
    if (r>1.48 || z < -radius) return background;
    float s = sqrt(max(.0,1.0-r*r));
    float front = max(.02,(z-radius*s)/length(worldRay));
    float depth = graspDepth(uv);
    if (depth<front) return background;
    float clear = smoothstep(.0,.075*radius,depth-front);
    vec2 n = q/max(.001,length(q));
    vec2 tangent = vec2(-n.y,n.x);
    vec3 face = closest/radius - ray*s;
    vec2 gas = graspGas(face*3.1 - phase*1.73);
    vec2 thread = graspGas(face.zxy*9.1 + .84*gas.xyx + phase*2.9);
    float shift = .028*(thread.y-.5) + .047*(gas.x-.5);
    float edge = r-1.+shift;
    float rim = exp(-13.*abs(edge));
    float fine = exp(-120.*abs(edge));
    float inside = 1.-smoothstep(.84,1.,r);
    float curl = (r*s+rim*.24)*(.039+.149*pull);
    vec2 bend = n*(r*s*(.23+.20*pull)+.064*rim) + tangent*curl;
    vec3 c = graspRefract(uv, size.y/size*bend, front);
    float shadow = inside*smoothstep(.02,.24,phase);
    c *= 1.-vec3(.98,.95,.78)*min(.98,.78*rim+.96*shadow);
    vec3 field = face + vec3(-.44,.19,.31) * r * r;
    vec2 dust = graspGas(field*23. + thread.y*1.49 + 2.2*gas.y);
    vec2 grain2 = graspGas(field*53.+dust.xyx+2.31*thread.yyx);
    float density = dot(vec4(gas.x,thread.y,dust.y,grain2.x),vec4(.37,.29,.22,.12));
    float band = abs(field.y-.51*field.x-.24*field.z-.19+.63*(density-.5));
    float veil = exp(-band*5.2)*shadow;
    c += mix(vec3(.21,.34,.95),vec3(.92,.81,.79),smoothstep(.26,.84,gas.x))
        * veil * smoothstep(.32,.78,density)*(.26+.54*dust.x);
    c += vec3(.78,.88,1.)*shadow*smoothstep(.884,.984,grain2.y)*(.34+veil);
    float arc = exp(-42.*abs(edge+.119+shift*2.7)) * smoothstep(.42,.77,gas.y);
    float corona = (rim*.54+.28*arc)*smoothstep(.14,.76,gas.x*.63+.45*thread.x);
    c += vec3(.28,.54,1.)*(corona+arc*.53+.17*shadow*thread.y);
    c += vec3(.88,.977,1.)*((.23+.69*thread.y)*fine+.33*arc)*smoothstep(.18,.69,gas.y);
    float glint = exp(-abs(q.y)*159.-abs(q.x)*4.9);
    float hot = 1.83*exp(-r*19.) + .47*exp(-r*4.8);
    c += vec3(.55,.76,1.)*(hot+.51*glint);
    c += vec3(.98,.99,1.)*(exp(-r*42.)*2.1+.63*glint*pull);
    float opacity = min(1.,.92*inside+.66*rim+.32*arc+.28*shadow+.25*(1.-smoothstep(.84,1.46,r)));
    float layer = clear * opacity;
    float alpha = layer + eclipse*(1.-layer);
    return vec4((layer*c + (1.-layer)*eclipse*quiet)/max(.001,alpha), pane.y*alpha);
}

vec4 graspMach(vec2 q, vec2 uv, vec2 size, float phase, float power) {
    float r = length(q);
    float d = r - .78;
    if (abs(d) > .21) discard;
    float mist = graspGas(vec3(q*4.,phase*2.3)).x;
    d += (mist-.5)*(.012+.047*phase);
    float front = exp(-29.0 * abs(d));
    float back = exp(-46.0 * abs(d + .087));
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
    col += vec3(.42,.69,1.) * (.41 * ring + .26 * second) + vec3(0.9, 0.96, 1.0) * thin;
    return vec4(col, pane.y * (1.0 - smoothstep(0.01, 0.194, abs(front))));
}

// Relight the visible terrain in world space. A fast pressure front moves
// over the surface, followed by a broader pool of scattered light.
vec4 graspLight(vec2 uv, vec2 size, bool blast, bool star) {
    float depth = graspDepth(uv);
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
    vec3 scene = blast && ring>.008 ? graspRefract(uv,bend,depth*.88) : texture(SceneColor,uv).rgb;
    float shade = smoothstep(.08,.95,r);
    // Resolve incident light on world-facing facets. A nearby tree or
    // ridge briefly silhouettes against the blast instead of losing its silhouette.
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
    vec3 color = blast ? mix(vec3(.93,.973,1.),vec3(.32,.55,1.),smoothstep(1.,19.,t)) : vec3(.77,.90,1.);
    float projected = clamp(.5*pane.z*span/max(.15,pane.w),.038,1.12);
    float bloom = exp(-r/max(.045,projected*.75))*(blast ? .27+.73*smoothstep(.47*pane.w,.94*pane.w,depth) : 1.);
    vec3 incident = color*(.25+1.3*scene) + vec3(.059,.107,.158);
    col += incident * (nearGlow * (blast ? 1.23*bounce : .76) + ring * .32);
    col += color * (bloom * (blast ? .58 : .20) + nearGlow*nearGlow*.35);
    if (blast) {
        float rim = exp(-abs(screen.y-.015)*37.0-abs(screen.x)*3.8);
        col += vec3(.55,.79,1.) * rim * .62 * exp(-.092*t);
    }
    if (star) {
        // The spinning block meshes are already in scene depth. Catch
        // the light on the planes facing the star, not on their dark sides.
        if (dist < 1.45*span && sky < .5) {
            float scatter = nearGlow * (1.-smoothstep(1.,1.45,dist/span));
            vec3 halfRay = toSource/max(.01,dist) - normalize(worldRay);
            float spec = max(.0,dot(normal,halfRay)/max(.001,length(halfRay)));
            float rim = pow(1.-clamp(abs(dot(normal,normalize(worldRay))),.0,1.),3.);
            col += vec3(.58,.82,1.)*scatter*diffuse*(.88 + 2.3*rim + 2.8*pow(spec,28.));
        }
        // A high core behind thin vanilla clouds needs a halo wider than
        // its depth-tested disc. Opaque foreground terrain still occludes it.
        float sizeOnScreen = max(.001,.5*pane.z*t/max(pane.w,.05));
        float ratio = r/sizeOnScreen;
        float visibility = graspSight(t);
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
    vec3 charred = scene*(.27 + .37*stone.y) + vec3(.025,.033,.062)*ash.y;
    vec3 emission = vec3(.12,.52,1.71)*heat*heat;
    emission += vec3(.043,.12,.38)*field + vec3(1.54,1.39,1.13)*cracks*field*field;
    vec3 hot = 1.-(1.-charred)*exp(-emission);
    return vec4(hot,pane.y*fade*.93);
}

// Perspective-correct world ribbon, with the luminous core and penumbra
// measured in pixels. A negative phase is the short release pulse.
vec4 graspThread(vec2 q, vec2 size) {
    float px = max(1.e-6,length(vec2(dFdx(q.y), dFdy(q.y))));
    float d = abs(q.y)/px;
    float u = q.x*.5+.5;
    float shot = step(axis.x,-.5);
    float surge = clamp(-1.-axis.x,0.,1.);
    float wave = fract(u*clamp(floor(axis.y/24.+.5),2.,12.)-max(0.,axis.x)/16.);
    float flow = pow(wave,8.)*(1.-smoothstep(.978,1.,wave));
    float hot = shot*exp(-abs(u-surge)*6.);
    float w = clamp(size.y/950.,.82,2.1)*(.67+.27*flow+.74*shot+1.8*hot);
    float line = 1.-smoothstep(w-.52,w+.52,d);
    float veil = exp(-d/(2.8*w));
    float fade = (1.-smoothstep(.78,1.,abs(q.y)))*smoothstep(0.,.016,u);
    fade *= 1.-smoothstep(.982,1.,u);
    // Prevent a sheet of light when the segment grazes the camera.
    fade *= smoothstep(.22,1.4,1./gl_FragCoord.w);
    vec3 c = mix(vec3(.10,.52,1.),vec3(.83,.99,1.),line);
    c += vec3(.32,.15,.04)*(flow+hot);
    return vec4(c,pane.y*fade*min(.98,line*(.75+.24*flow)+veil*(.34+.32*shot)));
}

vec4 graspReticle(vec2 uv, vec2 size) {
    vec2 p = (uv-.5-.5*viewPoint.xy)*size;
    float r = length(p);
    float scale = clamp(size.y/920.,.83,1.85);
    if (r>64.*scale || pane.w<.1) discard;
    float sight = graspSight(max(.25,.013*pane.w));
    if (sight < .01) discard;
    float shot = step(axis.x,-.5);
    float u = clamp(-1.-axis.x,0.,1.);
    float radius = scale*(19.+3.*(1.-axis.y)+1.2*sin(max(0.,axis.x)*.392699)-12.*u);
    float edge = abs(r-radius);
    vec2 unit = abs(p)/max(1.,r);
    float arcs = smoothstep(.50-.38*axis.y,.61-.39*axis.y,min(unit.x,unit.y));
    float line = arcs*(1.-smoothstep(.34*scale,1.42*scale,edge));
    float light = exp(-edge/(3.7*scale))*arcs;
    float flare = shot*exp(-abs(r-scale*(19.+35.*u))/(1.7*scale));
    float mask = (1.-smoothstep(1.5*scale,3.2*scale,edge))*arcs;
    vec3 tint = mix(vec3(.35,.74,1.),vec3(.8,1.,1.),axis.y);
    vec3 c = mix(vec3(.021,.059,.17),tint,clamp(line+.36*light+shot,0.,1.));
    return vec4(c,pane.y*sight*min(1.,.45*mask+.78*line+.35*light+.84*flare));
}

vec4 grasp(vec2 uv, vec2 size) {
    if (pane.x == 39.0) return graspReticle(uv, size);
    if (pane.x == 38.0) return graspThread(material, size);
    if (pane.x == 37.0) return graspFlare(uv, size, axis.x, axis.y);
    if (pane.x == 36.0) return graspFront(uv, size, axis.x, axis.y);
    if (pane.x == 35.0) return graspOrbit(uv, axis.x, axis.y);
    if (pane.x == 34.0) return graspFlash(uv, size, axis.x, axis.y);
    if (pane.x == 33.0) return graspGlint(material, axis.x, axis.y);
    if (pane.x == 32.0) return graspFlyby(uv, size, axis.x, axis.y);
    if (pane.x == 27.0) return graspLaunch(uv, size, axis.x, axis.y);
    if (pane.x == 28.0) return graspRail(material, uv, size, axis.x, axis.y);
    if (pane.x == 29.0) return graspLight(uv,size,false,true);
    if (pane.x == 30.0) return graspImpact(uv, size, axis.x, axis.y, true);
    if (pane.x == 31.0) return graspMist(uv, axis.x, axis.y);
    if (pane.x == 25.0) return graspShell(uv, size, axis.x, axis.y);
    if (pane.x == 26.0) return graspMach(material, uv, size, axis.x, axis.y);
    if (pane.x == 22.0) return graspSever(uv, size);
    if (pane.x == 23.0) return graspConvergence(uv, size);
    if (pane.x == 24.0) return graspAfterheat(uv);
    if (pane.x == 16.0) return graspNova(uv, axis.x, axis.y);
    if (pane.x == 18.0) return graspStreamer(material, uv, axis.x, axis.y);
    if (pane.x == 21.0) return graspShear(material, uv, size);
    if (pane.x >= 19.0) return graspLight(uv, size, pane.x == 19.0, false);
    if (pane.x == 13.0) return graspEdge(material, uv, size, axis.x, axis.y);
    if (pane.x == 14.0) return graspCore(material, uv, size, axis.x, axis.y);
    if (pane.x == 15.0) return graspWave(material, uv, size, axis.x, axis.y);
    if (pane.x == 17.0) return graspImpact(uv, size, axis.x, axis.y, false);
    return vec4(0.);
}
