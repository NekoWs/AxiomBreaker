// A sheet of compressed space runs ahead of the light. Bend sky and
// terrain together, stopping at nearer silhouettes even inside the wave.
vec4 graspFront(vec2 uv, vec2 size, float t, float radius) {
    float front = radius * (.19 + 3.24 * (1.-exp(-.128*t)));
    vec3 ray = normalize(worldRay);
    float z = dot(ray,emitter);
    vec3 closest = z * ray - emitter;
    vec2 q = vec2(dot(closest,dFdx(worldRay))*size.x, dot(closest,dFdy(worldRay))*size.y);
    float r = length(closest)/front;
    if (r > 1.32 || z < -front) discard;
    float s = sqrt(max(0., 1.-r*r));
    float entry = max(.05, (z - front*s)/length(worldRay));
    float exitZ = (z + front*s)/length(worldRay);
    float depth = graspAirDepth(uv);
    if (entry >= depth || exitZ < .05) discard;
    // Use the tangent plane at the limb. A square root evaluated across
    // the silhouette would pinch the noise into a sharp circular seam.
    vec3 p = closest/front - s*ray*(1.-smoothstep(.62,1.,r));
    vec2 gas = graspGas(p*4.6-t*.092);
    vec2 fine = graspGas(p*14. + gas.y*1.82);
    // Compressed air peels off the advancing crest in broken, oblique
    // caustics. Let the front be visible mostly by how it displaces the sky.
    float shear = .18*p.y*p.x + .12*p.z*p.y;
    float d = r - 1. + shear + (gas.x-.5)*.105 + (fine.y-.5)*.029;
    float rim = exp(-abs(d)*11.);
    float split = exp(-abs(d+.075+.084*(gas.y-.5))*36.);
    float frontEdge = exp(-abs(d)*147.)*smoothstep(.29,.78,gas.y+.36*(fine.x-.5));
    vec2 dir = q/max(.00001,length(q));
    float lens = (.022+.029*gas.y) * (rim-.73*split) + .078*r*s;
    vec3 c = graspRefract(uv,dir*size.y/size*lens,entry);
    float shadow = (1.-smoothstep(-.41,.06,d)) * (1.-smoothstep(5.,18.,t));
    c *= 1.-vec3(.91,.85,.65)*min(.89,shadow*.91+split*.47+.23*rim);
    vec3 scatter = vec3(.52,.73,1.)*(.37*rim+.23*split)*(.47+gas.x);
    c += scatter + vec3(.94,.98,1.)*frontEdge*(.29+1.28*fine.x);
    float fade = smoothstep(.0,.34*radius,depth-entry)*(1.-smoothstep(1.10,1.31,r));
    return vec4(c,pane.y*fade*min(1.,.61*shadow+.52*rim+.39*split+.35*frontEdge));
}

// Light trapped along a folded, inclined sheet. Curvature and radial
// shear are evaluated in the source frame, even on steep or overhead views.
vec4 graspNova(vec2 uv, float t, float radius) {
    float surge = 1.-exp(-.49*t);
    float lift = smoothstep(5.,30.,t);
    float open = smoothstep(3.,15.,t);
    float after = smoothstep(8.,30.,t);
    float size = radius * (.21 + surge*1.02 + .07*open);
    vec3 n = normalize(vec3(-.28,1.,.16));
    vec3 x = normalize(cross(n,vec3(.0,.0,1.)));
    mat3 local = transpose(mat3(x, n, cross(n,x)));
    vec3 origin = -local * emitter / size;
    vec3 ray = local * worldRay / size;
    vec3 drift = vec3(.07,.86,-.12)*lift;
    vec2 hit = graspBounds(origin-drift,ray,vec3(1.96),graspAirDepth(uv));
    if (hit.x>=hit.y) discard;
    float span = (hit.y-hit.x)*length(ray);
    vec2 pixels = vec2(textureSize(SceneDepth,0));
    float quality = clamp(1920.*inversesqrt(pixels.x*pixels.y),.61,1.);
    float steps = clamp(23.*quality*span,10.,66.);
    float dt = (hit.y-hit.x)/steps;
    float ds = span/steps;
    float offset = .31 + .38*graspDither();
    vec3 p = origin + ray * (hit.x + dt*offset);
    float lightAge = exp(-.085*max(.0,t-6.));
    float immersed = (1.-smoothstep(.59,1.77,length(emitter)/radius))*smoothstep(2.,8.,t);
    float tr = 1.;
    vec3 sum = vec3(.0);
    for (int i=0; i<66; ++i,p+=ray*dt) {
        if (float(i)+offset>=steps || tr<.012) break;
        // The afterglow lifts off the floor and breaks into vertically
        // stretched ripples. Keep the luminous surface well away from the
        // observer so flying into the wave does not white out the camera.
        vec3 q = p - drift;
        float d = length(q);
        if (d>1.95) continue;
        float r = length(q.xz);
        float rise = q.y + .11 * q.z;
        vec3 flow = q * vec3(2.46,1.14,2.46);
        flow.y -= .077 * t;
        flow.xz += q.zx * vec2(-.57,.57) * (q.y + .27*open);
        vec2 cloud = graspGas(flow);
        vec2 silk = graspGas(flow*2.74 + cloud.yxy*1.65 + .31*q.zxy);
        vec2 fine = graspGas(flow*6.37 + silk.yyx*1.39 + cloud.xxy*.74);
        vec2 gas = cloud*.54 + silk*.31 + fine*.15;
        float fold = .18*q.x*q.z + .10*(q.x*q.x-q.z*q.z);
        float wind = .31*(gas.x-.5) + .18*(cloud.y-.5);
        float h = rise - fold - wind;
        float ripple = .28*(gas.y-.5)+.11*(silk.x-.5);
        float wall = d + ripple;
        float light = smoothstep(.33,.77,.36*cloud.x+.39*silk.x+.25*fine.y);
        float breakUp = smoothstep(.17,.84,gas.y+.36*(silk.y-.5));
        float fill = 1.-smoothstep(.39,.979,wall);
        float center = exp(-7.1*d*d);
        float heart = (fill*.64+center*1.61)*(1.-open)*(1.-.86*immersed);
        // The equatorial sheet curls back into a pair of broken lobes.
        // Light comes from the folds. The spaces between remain transparent.
        float rim = abs(wall-(.79+.32*open));
        float shell = exp(-rim*18.) * (.24+1.13*breakUp) * (.42+light);
        float waist = abs(h)-.065;
        float lip = .23 + .53*r - .21*r*r;
        float outside = abs(h)-lip + .38*ripple;
        float arc = exp(-abs(outside)*16.) * (.21+1.8*light);
        float channel = (1.-smoothstep(1.07,1.8,r+.41*(gas.y-.5)));
        float sheet = exp(-abs(waist)*13.)*(.48+1.28*breakUp) + exp(-abs(h)*36.)*2.12;
        float edge = 1.-smoothstep(.91,1.67,d+.38*(gas.x-.5));
        float gap = smoothstep(open*1.07-.49,open*1.07+.08,d) * (1.-smoothstep(1.7,1.94,d));
        // Smaller strands gather on the outside of the folds. Advect
        // them up the field rather than stretching every pixel radially.
        float arch = abs(r-.29-.43*rise+.59*ripple);
        float corona = exp(-arch*7.5)*smoothstep(.13,.91,rise)*breakUp;
        float wisps = light*light*max(.0,2.*fine.y-.56);
        float curtain = (arc*.98+corona*(1.52+2.9*wisps)+.41*wisps)*edge;
        // Light bends back on itself above the poles. Long, fine strands
        // share a moving base but separate with height like an aurora.
        float pole = length(q.xz + vec2(.19,.11)*rise);
        float foldBack = pole - .76 + .37*rise*rise + .36*ripple + .17*q.z;
        float ribbon = exp(-abs(foldBack)*26.) * smoothstep(.05,.56,rise);
        float aurora = ribbon*(.13+1.66*light+1.79*wisps);
        float veil = (sheet*channel + shell*.87 + curtain + aurora)*gap;
        float nearFade = smoothstep(.08,.72,length(p-origin));
        float optical = ds*(9.3*heart + 2.47*veil*(1.-.79*after)) * nearFade * (1.-.55*immersed);
        float alpha = 1.-exp(-optical);
        float energy = (.17*light + .52*sheet + .43*shell + .31*curtain + .73*aurora);
        float white = clamp(heart*1.76 + lightAge*energy*.79,0.,1.);
        vec3 tint = mix(vec3(.086,.125,.41),vec3(.22,.84,1.),smoothstep(.26,.84,gas.x));
        tint = mix(tint,vec3(1.,.82,.53),smoothstep(.53,.80,gas.y)*.83);
        vec3 c = mix(tint,vec3(1.,.994,.985),white);
        c *= .68 + .35*lightAge + .52*white;
        sum += tr * alpha * c;
        tr *= 1.-alpha;
    }
    return graspVolume(sum,tr);
}

// Resolve the grazing edge of a fold as a fine luminous fibre. Width is
// filtered in screen pixels so the strand does not break into dashes.
vec4 graspStreamer(vec2 q, vec2 uv, float age, float seed) {
    float x = q.x * .5 + .5;
    float u = seed*53.;
    vec2 flow = graspGas(vec3(5.7*x-.14*age, u, .32*age));
    vec2 ripple = graspGas(vec3(17.3*x-.37*age, u+1.73*flow.y, q.y*2.5));
    float curve = (seed-.5) * 1.53 * (x*x-.16) + .19 * (flow.y-.5);
    float y = q.y + curve + .064*(ripple.x-.5);
    float pixel = max(.003,.62*fwidth(y));
    float d = abs(y);
    float inFront = smoothstep(.0,1.8,graspDepth(uv)-1./gl_FragCoord.w);
    float along = smoothstep(.09+.023*age,.45+.019*age,x)*(1.-smoothstep(.62,.995,x));
    float side = 1.-smoothstep(.72,.99,abs(q.y));
    float core = exp(-d/(.008+pixel)) * min(1.,.046/pixel);
    float glow = exp(-d*8.3);
    float trail = exp(-abs(y-.084-.25*(flow.x-.5))/(.016+pixel));
    float filament = smoothstep(.13,.87,flow.x*.55+.45*ripple.y);
    float power = (1.16*core+.32*glow+.61*trail*filament) * (.43+.85*filament);
    vec3 tint = seed>.81 ? vec3(1.,.86,.67) : vec3(.57,.79,1.);
    vec3 c = mix(tint,vec3(1.),max(1.-smoothstep(.36,.62,x),smoothstep(.055,.79,power)));
    return vec4(c,pane.y*along*side*inFront*min(1.,power));
}

// Optical bloom is composited over the volume. Retain negative space
// away from the narrow diffraction lobe and the decaying centre.
vec4 graspFlare(vec2 uv, vec2 size, float t, float radius) {
    float sight = graspSight(radius*.56);
    if (sight < .001) discard;
    vec2 p = (uv-.5-.5*viewPoint.xy)*size/size.y;
    float r = length(p);
    float span = clamp(.5*pane.z*radius/max(.1,pane.w),.066,.47);
    float lobe = graspStreak(p, 1./size.y) / (1.+abs(p.x)*1.6);
    float glow = exp(-r/(span*.87));
    float bloom = exp(-abs(p.y)/(.08*span)-abs(p.x)*2.1);
    float energy = (.79*lobe + .35*bloom + .82*glow)*exp(-.072*t);
    return vec4(mix(vec3(.44,.73,1.),vec3(1.),smoothstep(.09,.45,energy)),
        pane.y*sight*min(1.,energy));
}

// Condensation hugs the terrain at the lip of the crater. Clip to the
// visible surface and to the finite annulus before sampling the mist.
vec4 graspMist(vec2 uv, float t, float radius) {
    float run = 1.0 - exp(-.052 * t);
    float ring = .68+2.4*run;
    float height = .061+.218*run;
    float depth = graspAirDepth(uv);
    vec3 origin = -emitter/radius;
    vec3 ray = worldRay/radius;
    // Clip the ray against the finite annulus. Split out the empty
    // centre so grazing views don't waste samples or show dotted ridges.
    float width = .12 + .39*run;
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
        vec3 light = vec3(.18,.24,.39)+vec3(.46,.55,.61)*(.16+.61*scatter+.38*fog.x);
        light += vec3(.43,.68,1.)*v*(.15+.82*forward+.41*scatter);
        sum += light*absorb*trans;
        trans *= 1.-absorb;
    }
    return graspVolume(sum,trans);
}
