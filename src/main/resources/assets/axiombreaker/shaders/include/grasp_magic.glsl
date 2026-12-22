// All distances used for intersection and motion below are in blocks.
// No temporal history: density is locked to the source even as the camera moves.
float graspDepth(vec2 uv) {
    float z = texture(SceneDepth, uv).r;
    return z < 1.e-7 ? 1.e6 : depthAB.x / max(1.e-8, z + depthAB.y);
}

// The non-OIT renderer writes the depth of translucent vanilla clouds.
// Keep their colour for scattering but don't slice the plasma on the
// cloud's near plane. Only inspect the known four-block sky layer.
float graspAirAt(vec2 uv, float rayY) {
    float depth = graspDepth(uv);
    float h = rayY * depth - material.x;
    if (material.x > -512. && h > -.20 && h < 4.20) {
        vec3 c = texture(SceneColor,uv).rgb;
        if (max(c.r,max(c.g,c.b))-min(c.r,min(c.g,c.b)) < .25 && c.b > .36) return 1.e6;
    }
    return depth;
}

float graspAirDepth(vec2 uv) {
    return graspAirAt(uv, worldRay.y);
}

// Screen triangles sit at the near plane. Test the displaced sample against
// the actual optical surface, not gl_FragCoord.z as for ordinary billboards.
vec3 graspRefract(vec2 uv, vec2 offset, float surface) {
    vec2 hit = clamp(uv + offset, vec2(.001), vec2(.999));
    vec2 red = mix(uv, hit, .90);
    vec2 blue = clamp(uv + 1.11 * offset, vec2(.001), vec2(.999));
    // The three wavelengths share one visibility test. Switching each
    // channel separately leaves coloured seams on sloping ground.
    float nearest = min(graspDepth(hit), min(graspDepth(red), graspDepth(blue)));
    float weight = smoothstep(0., max(.35, surface*.05), nearest-surface);
    if (weight <= 0.) return texture(SceneColor, uv).rgb;
    vec3 c = vec3(texture(SceneColor, red).r, texture(SceneColor, hit).g, texture(SceneColor, blue).b);
    return weight >= 1. ? c : mix(texture(SceneColor, uv).rgb, c, weight);
}

// Sample visibility once at the actual projected source. Never clamp a
// behind-camera or off-frame emitter onto the edge of the lens.
float graspSight(float radius) {
    vec2 center = .5 + .5 * viewPoint.xy;
    if (pane.w < .05 || any(greaterThan(abs(viewPoint.xy), vec2(1.)))) return .0;
    float z = graspAirAt(center, emitter.y / pane.w);
    float edge = max(abs(viewPoint.x), abs(viewPoint.y));
    return (1. - smoothstep(.92, 1., edge)) * smoothstep(-radius, -.12 * radius, z - pane.w);
}

// Film gate distances, in units of picture height. The narrow ray retains
// exposure all the way to either edge, including on ultra-wide displays.
float graspStreak(vec2 p, float pixel) {
    vec2 d = abs(p);
    float line = exp(-d.y / max(.00118, pixel * .87));
    float veil = exp(-d.y * 98.);
    float blade = (line + .31 * veil) / (1. + .52 * d.x);
    float secondary = exp(-abs(d.y - .0031) * 870. - 2.2 * d.x);
    return blade + .18 * secondary + .35 * exp(-d.y * 36. - 3.1 * d.x);
}

vec4 graspFlash(vec2 uv, vec2 size, float age, float radius) {
    float sight = graspSight(radius);
    if (sight < .001) discard;
    vec2 p = (uv - .5 - .5 * viewPoint.xy) * size / size.y;
    float r = length(p);
    float bright = exp(-.34 * max(.0, age - 1.1));
    float spike = graspStreak(p, 1./size.y) + .74 * graspStreak(p.yx, 1./size.y);
    vec2 diagonal = abs(vec2(p.y-p.x, p.y+p.x)) * .7071;
    float flare = exp(-min(diagonal.x,diagonal.y) * 256. - r * (7. + age));
    float iris = exp(-r * (5.6 + age * .64));
    float flareSize = pane.z * radius / max(pane.w, .01);
    float bloom = exp(-r / clamp(.44 * flareSize, .048, .18));
    float light = bright * (spike + .53 * flare + .42 * iris) + 1.84 * bloom;
    vec3 color = mix(vec3(.50,.76,1.),vec3(1.),smoothstep(.09, .83, light));
    return vec4(color, pane.y * sight * min(1.,light));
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
    float visible = 1.-smoothstep(.88,1.32,max(abs(viewPoint.x),abs(viewPoint.y)));
    if (visible < .001) discard;
    vec2 v = uv - .5 - .5 * viewPoint.xy;
    vec2 p = v * size / size.y;
    float r = length(p);
    float edge = smoothstep(.038,.64,r);
    float snap = smoothstep(1.82,2.10,t);
    float tension = smoothstep(.0,1.72,t) * (1.-snap);
    float drive = snap * exp(-.56*max(.0,t-2.16));
    float front = r - .033 - .36*max(.0,t-1.92);
    float wave = exp(-13.0 * abs(front)) * snap;
    vec2 bend = v * ((.059*tension-.115*drive)*edge-.071*wave) * visible;
    vec3 c = dispersed(uv, bend)*.25;
    for (int i=0;i<6;++i) {
        c += texture(SceneColor,clamp(uv + bend * ((float(i)+.37)/6.),vec2(.001),vec2(.999))).rgb*.125;
    }
    // Contract the exposure first. Light tears across the glass only
    // as the projectile is released, well before the impact exposure.
    c *= 1. - vec3(.89,.78,.62) * min(.94,tension*(.58+.31*edge)+.24*edge+.18*wave);
    float line = graspStreak(vec2(p.x,p.y+.045*p.x), 1./size.y);
    float edgeLight = .39*edge+.48*exp(-r*3.4);
    c += vec3(.47,.73,1.) * (.15*wave + drive*(.48+.29*power)*edgeLight);
    c += vec3(.94,.97,1.) * line * drive * .50;
    return vec4(c, visible * pane.y * min(1.,.39*edge+.96*drive+.98*tension+wave));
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
    float roll = exp(-11. * abs(d - .43 - .18 * (gas.g-.5)));
    float core = exp(-d * (15. + 8. * gas.x));
    float scatter = exp(-d * (4.3 + 1.9 * shear.y));
    float seam = exp(-72.*abs(d-.235+.042*(gas.y-.5))) * smoothstep(.32,.72,shear.x);
    vec2 bend = (.021+.019*power) * (roll-.43*scatter) * sign(y) * n * size.y / size;
    vec3 c = dispersed(uv,bend);
    c *= 1. - vec3(.76,.70,.56)*min(1.,.82*roll+.44*scatter);
    float vapour = smoothstep(.21,.75,gas.g*.61+.39*shear.g);
    c += vec3(.34,.63,1.) * (scatter * (.79+.81*vapour) + roll * gas.r * .35);
    c += vec3(.97,.987,1.) * (2.76 * core + seam*.74 + scatter * (.27+.51*shear.x));
    return vec4(c, pane.y * envelope * tail);
}

// Expose the edges of the world as the incoming point arrests. The second
// cue is pure scattered light over the volume, never another scene copy.
vec4 graspImpact(vec2 uv, vec2 size, float phase, float power, bool blast) {
    float sight = graspSight(1.7 + power * 3.);
    if (sight < .001) discard;
    vec2 p = (uv - .5 - .5*viewPoint.xy) * size / size.y;
    float r = length(p);
    float range = clamp(.5*pane.z*(8.+24.*power)/max(.2,pane.w), .08,.62);
    float line = graspStreak(p,1./size.y);
    if (blast) {
        float halo = exp(-r / (.12+range*1.36));
        float flare = 1.87*halo + line * .63 + .18*exp(-r*3.4);
        float hot = smoothstep(.15,1.18,flare);
        return vec4(mix(vec3(.52,.72,1.),vec3(1.),hot),pane.y*sight*min(1.,flare));
    }
    vec2 dx = vec2(1.18, .0) / size;
    vec2 dy = vec2(.0, 1.18) / size;
    float z = texture(SceneDepth,uv).r;
    float zx = texture(SceneDepth,uv+dx).r - texture(SceneDepth,uv-dx).r;
    float zy = texture(SceneDepth,uv+dy).r - texture(SceneDepth,uv-dy).r;
    float edge = smoothstep(.055,.35,length(vec2(zx,zy))/max(.00001,z));
    vec3 scene = texture(SceneColor,uv).rgb;
    float grey = dot(scene,vec3(.24,.68,.08));
    vec3 c = vec3(.009,.017,.046) + vec3(.081,.15,.26)*grey*grey;
    float radial = exp(-r/(range*.66+.035));
    c += vec3(.54,.79,1.) * (edge*(.31+radial)+radial*.48);
    float diagonal = graspStreak(vec2(p.y,p.x+.22*p.y),1./size.y);
    float burn = exp(-r / (.028+phase*.046)) * 3.5;
    float opening = exp(-abs(r-.019-phase*.42)*28.) * .27;
    c += vec3(.91,.962,1.)*(line*1.34+burn+.49*diagonal+opening);
    return vec4(c,pane.y*sight);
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

// Intersect the same tilted plane as the captured blocks in GraspOrbit.
// A shallow participating layer, sheared by orbital speed, remains legible
// edge-on. Rays stop on block meshes and on unconverted terrain.
vec4 graspOrbit(vec2 uv, float t, float radius) {
    vec3 n = normalize(vec3(.33,.89,-.32));
    vec3 x = normalize(vec3(.89,-.33,.0));
    mat3 basis = transpose(mat3(x, cross(n,x), n));
    float sink = smoothstep(43.,60.,t);
    float scale = radius * (1. - .88 * sink);
    vec3 org = -basis * emitter / scale;
    vec3 ray = basis * worldRay / scale;
    vec2 hit = graspBounds(org, ray, vec3(1.26,1.26,.34), graspAirDepth(uv));
    if (hit.x >= hit.y) discard;
    float steps = clamp((hit.y-hit.x) * length(ray)*21., 18., 32.);
    float dt = (hit.y-hit.x)/steps;
    float ds = dt * length(ray);
    float jitter = .38 + .24 * graspDither();
    vec3 p = org + ray * (hit.x + dt * jitter);
    float tr = 1.;
    vec3 light = vec3(.0);
    float spin = t * (.12 + .0019 * t) + sink * 1.9;
    vec2 rot = vec2(cos(spin),sin(spin));
    for (int i=0;i<32;++i,p+=ray*dt) {
        if (float(i)+jitter>=steps || tr<.04) break;
        float r = length(p.xy);
        if (r>1.16) continue;
        vec2 uvw = vec2(dot(p.xy,rot),dot(p.xy,vec2(-rot.y,rot.x)));
        vec2 cloud = graspGas(vec3(uvw*3.6, r * 8. + t*.028));
        vec2 thread = graspGas(vec3(uvw*6., r*37. + cloud.y*2.9 - t*.26));
        float warp = .084 * (cloud.x-.5) + .086 * uvw.x * uvw.y;
        float h = abs(p.z - warp - .016*(thread.x-.5));
        float shape = (1.-smoothstep(.75,1.16,r)) * smoothstep(.04,.35,r);
        float filaments = smoothstep(.36,.83,thread.y*.57 + cloud.x*.54);
        float veil = exp(-h*14.) * (.07 + .67 * filaments);
        float line = exp(-h*34.) * filaments * (1. + 2.5*thread.x);
        float a = 1.-exp(-shape*ds*(veil*3.4+line*12.)*(1.+1.7*sink));
        vec3 dye = mix(vec3(.19,.49,1.),vec3(.86,.96,1.),min(1.,.72*line+.57*sink));
        light += tr * a * (dye + vec3(.30,.24,.16)*line);
        tr *= 1.-a;
    }
    vec3 mid = org + ray * ((hit.x+hit.y)*.5);
    float dark = (1.-smoothstep(.31,1.2,length(mid)))*.76;
    float opacity = 1.-tr*(1.-dark);
    if (opacity < .003) discard;
    vec3 sky = texture(SceneColor,uv).rgb*vec3(.19,.26,.45);
    return vec4((light + sky*tr*dark)/opacity,pane.y*opacity);
}

#include <axiombreaker:grasp_nova.glsl>

// Optical scatter from the moving point. Glare reaches the periphery
// before the hot particle crosses into frame. Never draw a duplicate sun.
vec4 graspFlyby(vec2 uv, vec2 size, float t, float radius) {
    vec2 origin = .5+.5*viewPoint.xy;
    vec2 delta = (uv-origin)*size/size.y;
    float r = length(delta);
    float dist = max(1.,length(emitter));
    float towards = smoothstep(.0,.19,pane.w/dist);
    if (towards < .001) discard;
    float inside = 1.-smoothstep(.92,1.10,max(abs(viewPoint.x),abs(viewPoint.y)));
    float sight = graspSight(radius);
    float born = smoothstep(1.70,2.09,t);
    float snap = exp(-1.8*max(.0,t-2.1));
    float scale = clamp(.5*pane.z*radius/dist,.008,.15);
    vec2 toEdge = viewPoint.xy * size / size.y;
    vec2 axisDir = toEdge / max(.001,length(toEdge));
    float along = dot(delta,axisDir);
    float crossDir = dot(delta,vec2(-axisDir.y,axisDir.x));
    // Even if the source is overhead the crest of light enters the lens
    // from that direction. Do not pin another sun to the top of the frame.
    float fan = exp(-abs(crossDir)*4.8-abs(along)*2.8);
    float glint = graspStreak(delta,1./size.y);
    float broad = exp(-r/(.096+scale*1.81));
    float peak = exp(-pow(r/scale,2.)*.38);
    float gain = ((broad*1.18+glint*.73+peak*1.56)*sight +
                  (1.-inside)*fan*(.82+.69*snap)) * born * (.95+snap*.34)*towards;
    float depth = graspAirDepth(uv);
    float block = 1.-smoothstep(.0,6.,pane.w-radius-depth);
    float spill = exp(-length(worldRay*depth-emitter)/max(.01,radius*5.3))*born;
    if (gain+spill<.004) discard;
    vec3 scene = texture(SceneColor,uv).rgb;
    vec3 c = scene*.88 + vec3(.43,.68,1.)*(.32+1.14*gain) + vec3(1.)*gain*.87;
    c += vec3(.52,.77,1.)*spill*(.36+1.17*scene);
    return vec4(c,pane.y*clamp(gain*block+spill,.0,1.));
}
