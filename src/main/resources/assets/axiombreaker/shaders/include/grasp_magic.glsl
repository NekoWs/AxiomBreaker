// All distances used for intersection and motion below are in blocks.
// No temporal history: density is locked to the source even as the camera moves.
float graspDepth(vec2 uv) {
    float z = texture(SceneDepth, uv).r;
    return z < 1.e-7 ? 1.e6 : depthAB.x / max(1.e-8, z + depthAB.y);
}

// The non-OIT renderer writes the depth of translucent vanilla clouds.
// Keep their colour for scattering but don't slice the plasma on the
// cloud's near plane. Only inspect the known four-block sky layer.
float graspAirDepth(vec2 uv) {
    float depth = graspDepth(uv);
    float h = worldRay.y * depth - material.x;
    if (material.x > -512. && h > -.20 && h < 4.20) {
        vec3 c = texture(SceneColor,uv).rgb;
        if (max(c.r,max(c.g,c.b))-min(c.r,min(c.g,c.b)) < .25 && c.b > .36) return 1.e6;
    }
    return depth;
}

vec2 graspGas(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 texel = i.xy + vec2(37.,71.) * i.z + f.xy + .5;
    vec4 v = textureLod(VolumeNoise, texel * (1.0 / 256.0), 0.0);
    return mix(v.rb, v.ga, f.z);
}

// Subtract the local low frequencies from a stationary random field.
// Neighbouring rays sample different parts of a step without a regular
// screen-door pattern. Only paid once per ray, outside both integrators.
float graspDither() {
    vec2 uv = gl_FragCoord.xy/256.;
    vec2 d = vec2(1./256.,0.);
    float mean = .25*(textureLod(VolumeNoise,uv+d.xy,0.).b + textureLod(VolumeNoise,uv-d.xy,0.).b
                    + textureLod(VolumeNoise,uv+d.yx,0.).b + textureLod(VolumeNoise,uv-d.yx,0.).b);
    return smoothstep(-.69,.69,textureLod(VolumeNoise,uv,0.).b-mean);
}

// Pressure arriving at the camera. Sample a continuous radial shutter,
// leaving the centre of aim stable even when the source is behind us.
vec4 graspLaunch(vec2 uv, vec2 size, float t, float power) {
    vec2 aim = .5 + clamp(.5 * viewPoint.xy, vec2(-.38), vec2(.38));
    vec2 v = uv - aim;
    vec2 d = v * size / size.y;
    float r = length(d);
    float edge = smoothstep(.045,.71,r);
    float release = smoothstep(1.72,2.18,t);
    float push = exp(-.45 * max(.0, t - 2.12)) * release;
    float pull = smoothstep(.0,1.82,t) * (1.0 - release);
    float front = r - .045 - .276 * max(.0,t-1.98);
    float wave = exp(-13.0 * abs(front)) * release;
    float shock = (.038 * pull - .106 * push) * edge - .056 * wave;
    vec2 bend = v * shock;
    vec3 c = dispersed(uv, bend) * .32;
    for (int i = 0; i < 5; ++i) {
        float sampleTime = (float(i) + .36) * .2;
        c += texture(SceneColor, uv + bend * sampleTime).rgb * .136;
    }
    c *= 1.0 - vec3(.69,.56,.40) * (pull * (.57 + .32*edge) + .47*edge + .25*wave);
    float glint = exp(-abs(d.y+.017*d.x)*94.0 - abs(d.x)*4.8);
    float flare = exp(-r * 3.3) + glint * .46;
    c += vec3(.75,.89,1.0) * ((.62+.35*power)*push*flare + .18*wave);
    return vec4(c, pane.y * min(1.0, .62*edge + .91*push + .68*pull + wave));
}

// A compact white emitter with two soft diffraction lobes. The footprint
// follows its depth-tested world position through the implosion.
vec4 graspGlint(vec2 q, float pulse, float seed) {
    vec2 p = abs(q);
    float r = length(q);
    float aa = min(.23, .41*fwidth(r));
    float iris = exp(-r/(.042+aa));
    float halo = exp(-r*(5.2-1.6*pulse));
    float wide = exp(-p.y/(.009+aa*.55) - p.x*(4.3-1.44*pulse));
    float high = exp(-p.x/(.011+aa*.45) - p.y*(6.1+2.5*seed));
    float light = 2.2*iris+.26*halo+wide+.81*high;
    vec3 tint = mix(vec3(.49,.77,1.),vec3(1.,.84,.59),smoothstep(.82,.97,seed));
    vec3 color = mix(tint,vec3(1.),clamp(iris*3.8+.79*wide+.56*high,.0,1.));
    return vec4(color,pane.y*min(1.,light)*(1.-smoothstep(.62,1.,r)));
}

// World-space column of compressed gas and a narrow incandescent channel.
vec4 graspRail(vec2 q, vec2 uv, vec2 size, float t, float power) {
    float u = q.x * .5 + .5;
    float envelope = smoothstep(.0,.04,u) * (1.0-smoothstep(.955,1.,u));
    vec2 n = vec2(dFdx(q.y),dFdy(q.y));
    n /= max(.00001,length(n));
    vec2 gas = graspGas(vec3(u*14.-t*.54,q.y*4.,t*.25));
    vec2 shear = graspGas(vec3(u*38.-t*1.44,q.y*13.,gas.x*1.6));
    float y = q.y + (.048*(gas.r-.5)+.017*(shear.r-.5))*(1.-u*.83);
    float d = abs(y);
    float tail = 1.0 - smoothstep(.39,.82,d);
    if (d > .82) discard;
    float roll = exp(-9.0 * abs(d - .34 - .12 * (gas.g-.5)));
    float core = exp(-d * (28.0+12.0*gas.x));
    float scatter = exp(-d * (6.1+2.8*shear.y));
    vec2 bend = (.014 + .014 * power) * roll * sign(y) * n * size.y / size;
    vec3 c = dispersed(uv,bend);
    c *= 1.0 - .38*roll;
    float vapour = clamp(1.87*(gas.g*.61+.39*shear.g)-.21,.13,1.);
    c += vec3(.44,.72,1.0) * (scatter * (.57+.96*vapour) + roll * gas.r * .36);
    c += vec3(.97,.987,1.0) * (2.8 * core + scatter * (.17+.34*shear.x));
    return vec4(c, pane.y * envelope * tail);
}

// Distinct short optical events: a cool glancing impact, then the warmer
// blowout at collapse. Only the centre saturates. Keep silhouettes intact.
vec4 graspImpact(vec2 uv, vec2 size, float phase, float power, bool blast) {
    vec2 v = uv - .5 - .5 * viewPoint.xy;
    vec2 p = v * size / size.y;
    float r = length(p);
    float edge = smoothstep(.08,.74,r);
    float range = clamp(.5*pane.z*(blast ? 15.0+37.0*power : 8.0+19.0*power)/max(.2,pane.w), .14,.72);
    float exposure = exp(-r / (range * (.71 + .51*phase)));
    float streak = exp(-abs(p.y) * 88.0 - abs(p.x) * 2.87);
    float glow = exp(-abs(p.y) * 16.4 - abs(p.x) * 3.45);
    float cover = 1.0-smoothstep(.75,1.64,length(viewPoint.xy));
    float shock = .018+.55*phase;
    float wave = exp(-18.0*abs(r-shock));
    vec3 scene = dispersed(uv, -v * (.037 + wave*.064) * (1.0-phase));
    vec3 light = blast ? vec3(1.0,.88,.67) : vec3(.65,.84,1.0);
    float scale = blast ? 1.0 : .71;
    vec3 col = scene * (1.0 - edge * .42 - .14*wave);
    col += scale * light * (1.96*exposure + .50*streak + .36*glow + .10*wave);
    col += vec3(.95,.988,1.0) * exposure*exposure * (1.3+.57*power);
    return vec4(col, pane.y * cover * clamp(.32+exposure*1.84+.5*glow, .0,1.));
}

// Reversed-depth clipping gives the integrating interval along an actual
// camera ray. Near structures occlude the volume and cuts reveal its inside.
vec2 graspBounds(vec3 origin, vec3 ray, vec3 radius, float depth) {
    vec3 o = origin / radius;
    vec3 d = ray / radius;
    float a = dot(d,d);
    float b = dot(d,o);
    float disc = b*b - a*(dot(o,o)-1.);
    if (disc <= .0) return vec2(.0);
    float x = sqrt(disc);
    return vec2(max(.05,(-b-x)/a),min(depth,(-b+x)/a));
}

vec4 graspVolume(vec3 light, float transmittance) {
    float opacity = 1.0-transmittance;
    if (opacity < .003) discard;
    return vec4(light / opacity, pane.y*opacity);
}

// The integrated density has a white photosphere, a turbulent incandescent
// mantle and a layer of progressively cooler, backlit ash. Horizontal
// expansion precedes the buoyant rise, exposing the lip of the actual crater.
vec4 graspNova(vec2 uv, float t, float radius) {
    float surge = 1.0-exp(-t*.55);
    float rise = smoothstep(4.0,26.,t);
    float old = smoothstep(10.,51.,t);
    float lift = .16 + .22*surge + 1.39*rise + .94*old;
    float width = .40+1.04*surge + .18*old;
    vec3 center = emitter + radius * vec3(.094 * old, lift, -.19 * old);
    vec3 axes = radius * vec3(width, .48 + .83*surge + .31*rise, width);
    float scene = graspAirDepth(uv);
    vec2 hit = graspBounds(-center, worldRay, axes * 1.19, scene);
    if (hit.x >= hit.y) discard;
    vec3 dir = worldRay / axes;
    float span = (hit.y-hit.x)*length(dir);
    // Only the central rays need many steps. Bound work on UHD displays.
    float quality = clamp(1440. / float(textureSize(SceneDepth,0).y),.65,1.);
    // Keep the stride continuous across adjacent pixels. Rounding the
    // count first produces concentric contours as a section enters view.
    float steps = clamp(span*24.0*quality,9.,52.);
    float dt = (hit.y-hit.x) / steps;
    float stepSize = span / steps;
    float offset = .08 + .84*graspDither();
    vec3 p = (worldRay * (hit.x + dt * offset) - center) / axes;
    vec3 stride = dir * dt;
    float trans = 1.;
    vec3 sum = vec3(.0);
    float cooling = smoothstep(3.0,27.,t);
    float heat = exp(-.089 * max(.0,t-2.6));
    float fill = 1.0-smoothstep(24.,57.,t);
    for (int i=0; i<52; ++i, p+=stride) {
        if (float(i)+offset>=steps || trans < .014) break;
        float distance = length(p);
        if (distance>1.165) continue;
        // Roll the outside back toward the centre while hot gas rises up
        // the middle. Sample the same advected material at four scales.
        vec3 a = p * vec3(3.26,3.11,3.26);
        a.y -= t*.042 + .86 * exp(-2.31*dot(p.xz,p.xz));
        a.xz *= 1.0 - .15*p.y;
        vec2 l = graspGas(a + vec3(17.5,4.4,3.6));
        vec3 b = a.yzx * 2.14 + vec3(l.x,l.y,l.x)*1.22 - vec3(t*.038,.0,.0);
        vec2 m = graspGas(b);
        vec2 h = graspGas(b.zxy*2.17 + .74*m.yxy + t*.031);
        vec2 fine = graspGas(b.xyz*5.58 + h.yxy*1.13);
        vec2 grit = graspGas(b.yzx*11.41 + .97*fine.yxy);
        vec2 turbulence = .43*l + .276*m + .158*h + .089*fine + .047*grit;
        float billow = turbulence.x-.50;
        float ridges = abs(turbulence.y-.51);
        float edge = .849 + .94*billow + .22*(m.y-.5) + .15*(h.y-.5) + .095*(fine.y-.5);
        float shell = edge-distance;
        float density = smoothstep(-.052,.098,shell) * (1.-smoothstep(1.06,1.165,distance));
        if (density < .004) continue;
        float tau = stepSize * density * fill * (3.4 + 6.1*turbulence.y + 2.9*heat);
        float absorb = 1.0 - exp(-tau);
        float inner = 1.0-distance;
        float vein = (.086-ridges)*3.37 + (fine.x-.5)*.22 + (grit.y-.5)*.12;
        float temp = max(.0, .64 + 1.36*inner + vein - .99*billow - .79*cooling - .21*p.y);
        float flash = exp(-.58*t);
        float fire = temp*temp * (1.68*heat+.14) + 1.68*flash;
        vec3 incandescent = vec3(fire*2.71,fire*fire*.89,fire*fire*fire*.29);
        float silver = max(0.0,.77+p.y*.46-.29*p.x);
        vec3 smoke = mix(vec3(.028,.026,.027),vec3(.49,.477,.45),clamp(silver*(.09+turbulence.y*.51),.0,1.));
        vec3 bounce = vec3(1.,.39,.11) * heat * (1.18-distance) * (.44+1.42*ridges);
        float scatter = clamp(.69 + 2.5 * (l.y - m.y) + .48 * p.y, .08, 1.);
        vec3 source = smoke * (.39 + .73*scatter) + bounce + incandescent;
        source += vec3(1.,.91,.71) * heat * (1.0-smoothstep(.12,.48,distance)) * 7.2;
        sum += trans * absorb * source;
        trans *= 1.0-absorb;
    }
    // A soft shoulder preserves the gradation in hot highlights.
    float opacity = 1.-trans;
    vec3 hdr = sum/max(.001,opacity);
    vec3 mapped = 1.-exp(-1.09*hdr);
    return graspVolume(opacity * mapped,trans);
}

// Low annulus of entrained soil. It skims out from the lip as the faster
// pressure wave runs ahead. Avoid fading the whole scene under a flat disc.
vec4 graspDust(vec2 uv, float t, float radius) {
    float run = 1.0 - exp(-.052 * t);
    float ring = .68+2.4*run;
    float height = .083+.33*run;
    float depth = graspAirDepth(uv);
    vec3 origin = -emitter/radius;
    vec3 ray = worldRay/radius;
    // Clip the ray against the finite annulus. Split out the empty
    // centre so grazing views don't waste samples or show dotted ridges.
    float width = .15 + .50*run;
    vec2 limits = vec2(.05,depth);
    if (abs(ray.y) > .000001) {
        vec2 y = (vec2(-.047,1.6*height) - origin.y) / ray.y;
        limits = vec2(max(limits.x,min(y.x,y.y)), min(limits.y,max(y.x,y.y)));
    } else if (origin.y < -.047 || origin.y > height * 1.6) discard;
    float a = max(1.e-10,dot(ray.xz,ray.xz));
    float closest = -dot(origin.xz,ray.xz)/a;
    vec2 mid = origin.xz + closest*ray.xz;
    vec2 radii = ring + vec2(-1.76,1.52) * width;
    vec2 halfLength = sqrt(max(vec2(.0),(radii*radii - dot(mid,mid))/a));
    limits = vec2(max(limits.x,closest-halfLength.y),min(limits.y,closest+halfLength.y));
    if (limits.x>=limits.y) discard;
    vec2 hole = clamp(closest+vec2(-halfLength.x,halfLength.x),limits.xx,limits.yy);
    float skip = hole.y-hole.x;
    float span = limits.y-limits.x-skip;
    if (span <= .0) discard;
    float lengthInBlocks = span * length(ray);
    float quality = clamp(1440. / float(textureSize(SceneDepth,0).y),.65,1.);
    float steps = clamp(lengthInBlocks*15.5*quality,10.,36.);
    float dt = span/steps;
    float v = exp(-.099 * max(.0,t-3.));
    vec3 sum = vec3(.0);
    float trans = 1.0;
    float stepSize = min(.27,lengthInBlocks/steps);
    float offset = graspDither();
    for (int i=0; i<36; ++i) {
        if (float(i)+offset>=steps || trans<.025) break;
        float d0 = limits.x+dt*(float(i)+offset);
        vec3 p = origin + ray*(d0 + (d0>=hole.x ? skip : .0));
        float d=length(p.xz);
        float drift = graspGas(vec3(p.xz / ring * 3.65, .7)).x - .5;
        float wake=(d-ring)/width+.54*drift;
        if (abs(wake)>1.49) continue;
        float h = p.y/height;
        vec3 coord = p * vec3(3.1,4.,3.1);
        coord.xz *= 1.0-.21*run;
        coord.y += wake*.74-t*.057;
        vec2 n = graspGas(coord);
        vec2 n2 = graspGas(coord.yzx*2.48+2.1*n.xyx);
        vec2 n3 = graspGas(coord.zxy*6.15+n2.y);
        vec2 fog = .51*n+.33*n2+.16*n3;
        float shape = 1.-abs(wake+.31- .84*(fog.x-.5)) - h;
        float density = smoothstep(-.22,.28,shape+1.81*(fog.y-.53)) * smoothstep(-.04,.12,h);
        density *= 1.0-smoothstep(1.12,1.58,h);
        float absorb = 1.-exp(-stepSize*(2.7 + 6.4*fog.x)*density);
        // Backlight the crest, allowing the low, dense leading edge to
        // stay in shadow. Break the silhouette into windblown wisps.
        float forward = max(.0,.5-.49*wake);
        float scatter = clamp(.31 + .64*h + 1.42*(n.x-n2.x) + .57*(n3.y-.5),.0,1.);
        vec3 light = vec3(.107,.091,.077)+vec3(.55,.519,.49)*(.09+.47*scatter+.38*fog.x);
        light += vec3(1.0,.58,.254)*v*(.085+.90*forward+.41*scatter);
        sum += light*absorb*trans;
        trans *= 1.-absorb;
    }
    return graspVolume(sum,trans);
}

// Tapered plumes left by high speed ejecta. Advect the filaments along
// each plume's own direction, with soft intersection against world geometry.
vec4 graspJet(vec2 q, vec2 uv, float u, float seed) {
    float x = q.x*.5+.5;
    vec2 g = graspGas(vec3(x*6.,seed*37.,q.y*1.35-u));
    vec2 n = graspGas(vec3(x*17.-u*1.6,seed*19.,q.y*4.2)+g.yyx);
    vec2 f = graspGas(vec3(x*41.-u*2.3,seed*23.,q.y*9.)+n.xyy);
    vec2 billow = .50*g + .32*n + .18*f;
    float span = sqrt(max(.0,1.-x))*(.92+.13*seed);
    float j = q.y+.37*(g.x-.5)+.27*(n.y-.5)+.17*(f.y-.5);
    float tissue = span*(.45+1.04*(billow.x-.43)) - abs(j);
    float density = smoothstep(-.21,.24,tissue)*smoothstep(.0,.34,x)*(1.-smoothstep(.74,1.,x));
    density *= .44+.54*smoothstep(.23,.68,billow.y);
    float soft = smoothstep(.0,2.2,graspDepth(uv)-1./gl_FragCoord.w);
    float glow = exp(-u*4.3) * (1.0-.58*x);
    vec3 c = vec3(.067,.055,.049)+(.067+.82*billow.y)*vec3(.57,.54,.512);
    c += vec3(1.,.53,.126)*glow*(.47+1.08*billow.x+2.1*max(.0,n.y-.48));
    return vec4(c,pane.y*soft*density);
}

// Optical scatter from the moving point. Glare reaches the periphery
// before the hot particle crosses into frame. Never draw a duplicate sun.
vec4 graspFlyby(vec2 uv, vec2 size, float t, float radius) {
    vec2 origin = .5+.5*viewPoint.xy;
    vec2 delta = (uv-origin)*size/size.y;
    float r = length(delta);
    float dist = max(1.,length(emitter));
    float towards = smoothstep(-.65,.35,pane.w/dist);
    float inside = 1.-smoothstep(.98,1.13,max(abs(viewPoint.x),abs(viewPoint.y)));
    float born = smoothstep(1.60,2.15,t);
    float snap = exp(-1.55*max(.0,t-2.1));
    float scale = clamp(.5*pane.z*radius/dist,.008,.137);
    float broad = exp(-r/(.13+scale*1.7));
    float glint = exp(-abs(delta.y)/(.006+scale*.081)-abs(delta.x)*2.7);
    float bright = (snap*.88+1.0) * born;
    float peak = exp(-pow(r/scale,2.)*.55)*towards*inside;
    float visible = mix(.42,1.0,towards);
    float air = broad * (1.19-towards*.48);
    float gain = (air*visible+.39*glint+.8*peak)*bright;
    float depth = graspAirDepth(uv);
    float block = 1.-.86*smoothstep(.0,10.,pane.w-radius-depth);
    float spill = exp(-length(worldRay*depth-emitter)/max(.01,radius*4.7))*born;
    if (gain+spill<.004) discard;
    vec3 scene = texture(SceneColor,uv).rgb;
    vec3 col = scene*.88 + vec3(.46,.76,1.)*(.58+1.64*gain) + vec3(1.)*gain;
    col += vec3(.52,.77,1.)*spill*(.36+1.17*scene);
    return vec4(col,pane.y*clamp(gain*block+spill,.0,1.));
}
