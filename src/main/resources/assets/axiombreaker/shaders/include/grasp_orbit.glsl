// Each stream is a slightly inclined, eccentric sheet. Intersect the
// actual eye ray, including when the core itself is outside the viewport.
// Integrate the cross section of each filament over its projected width.
float graspFiber(float d, float width, float px) {
    float sig = sqrt(width*width + .29*px*px);
    return width / sig * exp2(-d*d/(sig*sig));
}

vec2 graspTurn(vec2 v, float angle) {
    vec2 a = vec2(cos(angle), sin(angle));
    return vec2(dot(v,a),dot(v,vec2(-a.y,a.x)));
}

// rgb = radiance, a = optical depth. Layers add light but also absorb the
// sky just behind the brightest seams, so white threads read in daylight.
vec4 graspStream(vec3 o, vec3 d, float pixel, vec2 hit, vec2 tilt,
                 float spin, float id, float center, float spread) {
    vec3 normal = vec3(tilt,1.);
    float rate = dot(d,normal);
    float slope = abs(rate)/length(d);
    if (slope < .025) return vec4(0.);
    float z = -dot(o,normal)/rate;
    if (z <= hit.x || z >= hit.y) return vec4(0.);
    vec2 p = (o + d*z).xy;
    float r = length(p);
    if (r < .12 || r > 1.19) return vec4(0.);
    vec2 u = p/r;
    // Project the pixel cone onto this sheet along the local radial axis.
    float px = max(.00003, pixel*z * length(vec3(u,0.) - normal*dot(d.xy,u)/rate));
    vec2 dir = graspTurn(u, spin + id*2.17);
    vec2 swirl = graspTurn(dir, -r*(3.5 + .35*id));
    vec2 tide = graspGas(vec3(dir*1.86,17.*id));
    float orbit = r - center + spread * (.52*dir.x + .45*swirl.y + .38*(tide.y-.5));
    float v = orbit / spread;
    if (abs(v) > 1.55) return vec4(0.);
    float envelope = (1.-smoothstep(.62,1.55,abs(v))) * smoothstep(.025,.16,slope);
    envelope *= smoothstep(.0, max(.0001,z*pixel), (hit.y-z)*length(d));
    // Smooth ripples shear detached strands away from the primary crest.
    // All angular functions are periodic across the paused phase wrap.
    vec2 wake = graspGas(vec3(swirl*3.3 + id*9., v*2.6));
    vec2 plasma = graspGas(vec3(swirl*7.5+id*4.,v*7. + wake.x));
    float crest = orbit + spread*(tide.x-.5)*.28;
    float edge = crest + spread*(.20+.21*wake.x);
    float intensity = smoothstep(.33,.82,.45*tide.y+.33*wake.y+.22*plasma.y);
    float ridge = graspFiber(crest,.0028,px) + .55*graspFiber(edge,.0016,px);
    float glow = graspFiber(crest,.022,px) + .54*graspFiber(edge,.012,px);
    float band = exp2(-2.8*v*v)*(.25+.75*wake.x);
    // Narrow lanes carry discontinuous luminous knots. Sample the noise
    // on a circle to avoid a seam or a stationary spoke at the azimuth cut.
    float lane = crest*52. + .72*(wake.x-.5) + .12*(plasma.y-.5);
    float index = floor(lane);
    vec2 knots = graspGas(vec3(swirl*4.8 + id*13., index*2. + id*29.));
    float dist = (fract(lane) - .5 + .49*(knots.x-.5))/52.;
    float fine = graspFiber(dist,.00135,px) * (1.-smoothstep(.007,.018,px));
    fine *= smoothstep(.29,.79,knots.y) * (1.-smoothstep(.65,1.36,abs(v)));
    // Tangentially stretched eddies split the sheets into short bright
    // bundles. Fade the smallest octave before it can alias on a distant ring.
    vec2 silk = graspGas(vec3(dir*12.,crest*106. + 1.2*wake.y));
    vec2 fleck = graspGas(vec3(dir*39.,crest*180. + 1.8*plasma.y));
    float detail = 1.-smoothstep(.002,.009,px);
    float braid = smoothstep(.38,.86,.57*silk.x+.43*plasma.x);
    float glints = smoothstep(.47,.83,silk.y) * smoothstep(.38,.74,knots.y);
    float dust = smoothstep(.54,.91,fleck.x) * smoothstep(.38,.81,plasma.y);
    float hot = intensity*(ridge*1.28 + glow*.22) + fine*(.51+2.5*glints);
    hot += band*(.18*braid+.68*detail*dust) + fine*detail*fleck.y*braid;
    float scatter = (.09+.91*intensity)*(.49*glow+.23*band) + .11*band*braid;
    vec3 color = mix(vec3(.36,.69,1.),vec3(.99,.98,1.),smoothstep(.02,.68,hot));
    float warm = smoothstep(.53,.91,tide.x) * (.28+.72*glints);
    color = mix(color,vec3(1.0,.76,.47),warm);
    vec3 light = color*hot + mix(vec3(.10,.32,.98),vec3(.51,.40,1.),tide.y*.67)*scatter;
    float depth = .78*band + .39*glow + .25*hot;
    return envelope * vec4(light,depth);
}

vec4 graspOrbit(vec2 uv, float t, float radius) {
    // Same right-handed plane as the captured block meshes in GraspOrbit.
    vec3 n = normalize(vec3(.33,.89,-.32));
    vec3 x = normalize(vec3(.89,-.33,.0));
    mat3 basis = transpose(mat3(x,cross(n,x),n));
    float sink = smoothstep(43.,60.,t);
    float scale = radius * (1. - .88*sink);
    vec3 o = -basis * emitter / scale;
    vec3 d = basis * worldRay / scale;
    float pixel = max(length(dFdx(d)),length(dFdy(d)));
    vec2 hit = graspBounds(o,d,vec3(1.24,1.24,.39),graspDepth(uv));
    if (hit.x >= hit.y) discard;
    float spin = t*(.13 + .0025*t) + 1.94*sink;
    // The four speeds are integral multiples of a 1/4 turn. The phase
    // carried in material.x counts four full rotations before wrapping.
    float yaw = spin + material.x*4.;
    vec4 flow = graspStream(o,d,pixel,hit,vec2(.06,-.13),yaw*1.5,1.,.397,.161);
    flow += graspStream(o,d,pixel,hit,vec2(.16,.037),yaw*1.75,5.,.265,.083);
    flow += graspStream(o,d,pixel,hit,vec2(-.086,.025),yaw*1.25,2.,.617,.164);
    flow += graspStream(o,d,pixel,hit,vec2(.013,.024),yaw,3.,.797,.187);
    flow += graspStream(o,d,pixel,hit,vec2(-.025,.107),yaw*.75,4.,.966,.112);
    // At grazing angles the thin surfaces compress to subpixels. A
    // shallow volume catches this light from both sides of the plane.
    float rim = 1. - smoothstep(.08,.45,abs(d.z)/length(d));
    if (rim > .001) {
        vec3 stepRay = d*((hit.y-hit.x)/14.);
        vec3 p = o + d*hit.x + .5*stepRay;
        float veil = .0;
        for (int i=0;i<14;++i,p+=stepRay) {
            float r = length(p.xy);
            float h = p.z - .025*sin(8.*r-yaw)*r;
            veil += exp2(-h*h*272.) * smoothstep(.22,.65,r)*(1.-smoothstep(.84,1.11,r));
        }
        flow += vec4(.12,.36,.72,.94)*(veil*length(stepRay)*rim);
    }
    float alpha = 1.-exp(-flow.w*1.24 - dot(flow.rgb,vec3(.22,.43,.35))*2.);
    if (alpha < .003) discard;
    vec3 sky = texture(SceneColor,uv).rgb;
    vec3 shadow = sky * vec3(.042,.087,.21);
    vec3 beam = 1.-exp(-flow.rgb*(2.2+.84*sink));
    return vec4(shadow + beam/alpha, pane.y*alpha);
}
