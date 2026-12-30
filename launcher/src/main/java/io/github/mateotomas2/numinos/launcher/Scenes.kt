package io.github.mateotomas2.numinos.launcher

/** The scenes of [OurStyles], each one a place: sky, a light, and a dark, calm part below for the apps. Here a place is measured in widths of the screen. */
internal object Scenes {
    private const val TOOLS = """
float2 placeOf(float2 p) { float u = size.y / 2.2231; return mix(float2((p.x - 0.5 * size.x) / u + 0.5, p.y / u), (float2((p.x - 0.5 * size.x) / u + 0.5, p.y / u) - float2(0.5, 0.7)) * 0.94 + float2(0.5, 0.7), menu); }
float2 clockPlace() { return placeOf(0.5 * (clockBox.xy + clockBox.zw)); }
// Whatever is bright gets darker from the first app down.
float3 calm(float3 c, float2 p) {
    if (appCount < 1.0) return c;
    float u = size.x > 0.0 ? size.y / 2.2231 : 1.0;
    float light = dot(c, float3(0.299, 0.587, 0.114));
    return c * mix(1.0, min(1.0, 0.20 / max(light, 0.01)), smoothstep(appBox[0].y - 0.14 * u, appBox[0].y + 0.02 * u, p.y));
}
float square(float x) { return x * x; } // pow() of a negative number is garbage in many phones.
float fbm5(float2 p){float v=0.,a=.5;for(int i=0;i<5;i++){v+=a*noise(p);p=float2x2(1.6,1.2,-1.2,1.6)*p+17.;a*=.5;}return v;}
float fbm3(float2 p){float v=0.,a=.5;for(int i=0;i<3;i++){v+=a*noise(p);p=float2x2(1.6,1.2,-1.2,1.6)*p+17.;a*=.5;}return v;}
float starsAt(float2 p,float many,float s){float2 g=p*s,c=floor(g);float2 f=fract(g)-.15-.7*float2(hash(c),hash(c+7.));float b=hash(c+3.);
 float on=step(1.-many,b);float r=.045+.05*hash(c+11.);return on*(1.-smoothstep(0.,r*2.,length(f)))*(.35+.65*hash(c+5.))*(.75+.25*sin(time*(.5+hash(c+2.))+b*60.));}
"""

    const val MOUNTAINS = TOOLS + """float up(){return sin((day-.25)*6.28318);} // Height of the sun: 0 at six.
float3 low3(float3 night,float3 edge,float3 noon){float u=up();return mix(mix(night,edge,smoothstep(-.32,-.02,u)),noon,smoothstep(.04,.5,u));}
float crest(float x,float s){float v=0.,a=.5;for(int i=0;i<6;i++){float n=noise(float2(x,s));v+=a*(1.-abs(2.*n-1.));x=x*2.03+5.3;s+=9.;a*=.46;}return v;}
float ridged(float2 p){float v=0.,a=.5,w=1.;for(int i=0;i<6;i++){float n=1.-abs(2.*noise(p)-1.);n*=n;v+=a*n*w;w=clamp(n*1.7,0.,1.);p=float2x2(1.6,1.2,-1.2,1.6)*p+9.;a*=.5;}return v;}
// How high the rock is at each place: the edges go down from the summit like the fingers of a hand.
float rock(float2 p){float2 q=p-float2(.40,.505);float r=length(q*float2(1.,.8));
 float2 w=float2(fbm3(p*5.),fbm3(p*5.+30.))-.5;float a=atan(q.x+w.x*.16,q.y+.10+w.y*.10);
 return ridged(float2(a*2.1+3.,r*1.7+1.))*.85*smoothstep(.0,.22,r)+ridged(p*float2(5.5,4.2)+w*.7)*.42+.10*fbm3(p*40.);}
float skyline(float x){float t=x-.40;float side=t<0.?1.42:1.02;float y=.525+.57*(1.-exp(-abs(t)*side*1.55));
 y-=.085*(crest(x*2.4+1.,3.)-.42)*smoothstep(.0,.16,abs(t));y-=.030*(crest(x*11.,5.)-.4);
 return y-.13*exp(-square((x-.93)/.17));}
float firs(float x,float n,float s){float c=floor(x*n),f=fract(x*n)-.5;float h=.35+.65*hash(float2(c,s));return h*(1.-abs(f)*2.)*(.8+.2*noise(float2(x*n*9.,s)));}
float3 scene(float2 p){
 float u=up();float2 sun=float2(mix(.70,.90,smoothstep(.10,.40,u)),.80-.62*u);float2 moon=float2(.86,.25);
 float3 zen=low3(float3(.012,.020,.060),float3(.13,.17,.40),float3(.13,.36,.70));
 float3 mid=low3(float3(.045,.075,.170),float3(.62,.36,.50),float3(.25,.43,.62));
 float3 hor=low3(float3(.130,.195,.330),float3(1.0,.62,.36),float3(.80,.89,.95));
 float h=clamp(p.y/.98,0.,1.);
 float3 c=h<.55?mix(zen,mid,smoothstep(0.,.55,h)):mix(mid,hor,smoothstep(.55,1.,h));
 float night=1.-smoothstep(-.25,.05,u);
 c+=night*(starsAt(p,.22,26.)+.6*starsAt(p+3.,.25,47.))*float3(.85,.92,1.)*(1.-h);
 float ds=length(p-sun);c+=float3(1.,.72,.42)*(1.-night)*(.55*exp(-ds*5.)+.9*exp(-ds*26.))*smoothstep(-.25,.1,u);
 c=mix(c,float3(1.,.95,.84),(1.-smoothstep(.040,.046,ds))*(1.-night));
 float dm=length(p-moon);c+=night*float3(.35,.45,.70)*(.30*exp(-dm*7.));c=mix(c,float3(.93,.95,1.)*(.82+.18*fbm3(p*40.)),night*(1.-smoothstep(.038,.042,dm)));
 float cl=fbm5(float2(p.x*1.5-time*.006,p.y*5.5+2.));cl=smoothstep(.50,.80,cl)*smoothstep(.05,.35,h)*(1.-.5*h);
 c=mix(c,mix(hor*1.05,float3(1.),.25)*mix(1.,.45,night),cl*.55*fog);
 float3 lit=low3(float3(.34,.43,.66),float3(1.05,.66,.52),float3(1.0,.98,.94));
 float3 shade=low3(float3(.060,.090,.185),float3(.30,.24,.42),float3(.33,.45,.62));
 float top=skyline(p.x);
 if(p.y>top-.004&&p.y<.97){ // Further down the woods cover it.
  float d=max(p.y-top,0.);float e=.0045;float n=rock(p),nx=(rock(p+float2(e,0.))-n)/e,ny=(rock(p+float2(0.,e))-n)/e;
  float3 N=normalize(float3(-nx*.115,-ny*.085,1.));float3 L=normalize(mix(float3(.85,-.30,.36),float3(.62,-.52,.45),clamp(u,0.,1.)));
  float l=smoothstep(.02,.72,dot(N,L));
  float bare=smoothstep(.40,.62,length(float2(nx,ny))*.050+.34*fbm5(p*float2(14.,9.))+d*.55-.10);
  float3 snow=mix(shade,lit,l),stone=mix(shade*.34,lit*.34,l*.9);
  float3 b=mix(snow,stone,bare*.88);b=mix(b,hor*mix(.95,.8,night),smoothstep(.10,.44,d)*.88);
  c=mix(c,b,smoothstep(-.002,.001,p.y-top));
 }
 float3 dark=low3(float3(.006,.010,.024),float3(.050,.040,.085),float3(.030,.062,.092));
 for(int i=0;i<4;i++){
  float k=float(i)/3.;float s=11.+float(i)*13.;
  float y=mix(.90,1.20,k)-mix(.10,.07,k)*(crest(p.x*mix(2.2,1.1,k)+s+time*.0006*k,s)*1.5-.5);
  float even=y;float n=mix(70.,22.,k);y-=firs(p.x+s,n,s)*mix(.010,.050,k)+firs(p.x*1.31+s,n*1.6,s+2.)*mix(.006,.026,k);
  float d=p.y-y;float a=smoothstep(0.,.0025,d);
  float3 far=mix(hor*.80,mix(shade,hor,.25),.5);
  float3 b=mix(far,dark,pow(k,.55)*.93+.04);
  float mist=fbm5(float2(p.x*1.6+time*.010*(1.+k)+s,p.y*4.5-s));
  b=mix(b,mix(hor,shade,.30)*mix(1.,.55,k),clamp(smoothstep(-.01,.17,p.y-even)*mix(.90,.36,k)*fog*(.30+1.1*mist),0.,.94)*(1.-smoothstep(.14,.48,p.y-even)*k));
  c=mix(c,b,a);
 }
 return mix(c,dark*.8,smoothstep(1.28,1.75,p.y)*.88);
}
half4 main(float2 p) {
    float3 c = calm(scene(placeOf(p)), p);
    c += (hash(floor(p)) - 0.5) / 170.0; // Or the soft skies show steps.
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
half4 inkAt(float2 p) { // The numbers are in the sky, so the summit covers some of them.
    float2 q = placeOf(p);
    return half4(1.0, 1.0, 1.0, half(1.0 - smoothstep(-0.001, 0.002, q.y - skyline(q.x))));
}"""

    const val GALAXY = TOOLS + """float3 scene(float2 p){
 float2 m=float2(.62,.76);float2 q=p-m;float a0=-.42;q=float2x2(cos(a0),sin(a0),-sin(a0),cos(a0))*q;q.y/=.52;q*=1.-.28*menu;
 float r=length(q),a=atan(q.y,q.x)+time*speed*.006;
 float3 c=mix(float3(.010,.012,.034),float3(.020,.012,.040),fbm3(p*2.));
 float neb=fbm5(p*2.3+5.);c+=float3(.05,.03,.11)*smoothstep(.45,.85,neb)*(1.-smoothstep(1.1,1.6,p.y));
 c+=(.9*starsAt(p,.10,24.)+.6*starsAt(p+4.,.20,43.)+.45*starsAt(p+9.,.34,78.))*mix(float3(.75,.85,1.),float3(1.,.86,.7),hash(floor(p*24.)));
 float w=a-3.1*log(r+.035);                      // Along the arms it doesn't change.
 float2 e=float2(cos(w),sin(w));float2 rt=float2(cos(a),sin(a))*r;
 float grain=fbm5(rt*9.+e*.9),fine=fbm5(rt*26.+e*2.);
 float arm=.5+.5*cos(2.*w+1.6*(grain-.5));arm=pow(arm,1.7);
 float arm2=pow(.5+.5*cos(2.*w+2.2+2.4*(fine-.5)),4.);
 float disc=exp(-r*3.9)*smoothstep(1.02,.45,r);
 float den=(arm*1.25+arm2*.40+.13)*disc*(.40+1.25*grain)*2.2;
 float lane=smoothstep(.45,.72,fbm5(rt*13.+e*1.7+3.))*pow(.5+.5*cos(2.*w-.95),2.)*smoothstep(.04,.16,r); // Dust along the inner side.
 float3 old=float3(1.,.77,.50),young=float3(tint.rgb);
 float3 col=mix(old,young,smoothstep(.05,.36,r));
 float3 g=col*den*(1.-.80*lane);
 float knots=smoothstep(.62,.80,fbm5(rt*21.+40.))*arm*smoothstep(.10,.2,r)*smoothstep(.75,.35,r);
 g+=float3(1.,.30,.48)*knots*.55*exp(-r*1.6);
 float sp=starsAt(rt+2.,.55,70.)+starsAt(rt+7.,.5,120.);g+=sp*(arm*.9+.15)*disc*2.2*float3(.8,.9,1.);
 g+=float3(1.,.86,.62)*(1.15*exp(-r*r*190.)+.62*exp(-r*11.));
 c+=g;c=1.-exp(-c*1.55);
 return mix(c,float3(.010,.011,.030),smoothstep(1.02,1.45,p.y)*.80);
}
half4 main(float2 p) {
    float3 c = calm(scene(placeOf(p)), p);
    c += (hash(floor(p)) - 0.5) / 170.0; // Or the soft skies show steps.
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}"""

    const val PLANET = TOOLS + """float3 scene(float2 p){
 float z=1.+.35*menu;float2 m=float2(.92,1.66)+float2(.0,.40)*menu;float R=1.03*z;float2 q=(p-m)/R;float r=length(q);
 float3 L=normalize(float3(-.46+.08*sin(time*.02),-.86,.02));
 float3 c=float3(.006,.009,.020);
 c+=(.9*starsAt(p,.10,22.)+.55*starsAt(p+4.,.20,41.)+.4*starsAt(p+9.,.34,80.))*float3(.85,.92,1.);
 c+=float3(.05,.07,.16)*smoothstep(.5,.9,fbm5(p*float2(1.6,2.2)+1.))*.6;
 float2 dir=q/max(r,.001);float facing=max(dot(dir,normalize(L.xy)),0.);
 float out1=max(r-1.,0.);
 c+=(float3(.20,.52,1.)*exp(-out1*30.)*.95+float3(.10,.28,.80)*exp(-out1*8.)*.36)*pow(facing,2.2);
 if(r<1.){
  float nz=sqrt(1.-r*r);float3 N=float3(q,nz);float sp=time*speed*.0035;
  float2 g=float2(atan(N.x,N.z)+sp,asin(clamp(N.y,-1.,1.)))*float2(2.6,3.0)+float2(1.7,.4);
  float land=fbm5(g*1.25+float2(3.,8.))+.16*(fbm3(g*7.)-.5);
  float2 w1=float2(fbm5(g*1.5+9.),fbm5(g*1.5+21.))-.5;float2 w2=float2(fbm5(g*3.+w1*4.+2.),fbm5(g*3.+w1*4.+13.))-.5;
  float2 cg=g*float2(2.4,3.4)+w1*1.9+w2*.7+sp*.6;float cf=fbm5(cg)*.72+fbm5(cg*4.3)*.28;
  float cloud=smoothstep(.46,.72,cf);float cs=smoothstep(.46,.72,fbm5(cg+float2(.10,.16))*.72+.14);  // And their shadow on the ground.
  float sun=dot(N,L);float lit=smoothstep(-.04,.60,sun);
  float3 sea=mix(float3(.006,.030,.090),float3(.012,.085,.170),fbm3(g*3.));float isle=smoothstep(.545,.565,land);
  float3 soil=mix(float3(.055,.075,.045),float3(.24,.19,.125),smoothstep(.3,.7,fbm5(g*8.)));
  float3 s=mix(sea,soil,isle);s*=1.-.45*cs*(1.-cloud);
  float3 H=normalize(L+float3(0.,0.,1.));s+=float3(.9,.85,.75)*pow(max(dot(N,H),0.),240.)*(1.-isle)*.10;
  s=mix(s,float3(.92,.95,1.)*(.55+.55*smoothstep(.46,.85,cf)),cloud*.95*clouds);
  float3 b=s*lit*1.55;b+=s*float3(1.,.40,.16)*smoothstep(-.10,.05,sun)*(1.-smoothstep(.05,.26,sun))*.75;
  float town=smoothstep(.66,.80,fbm3(g*17.))*isle*step(.35,hash(floor(g*110.)));
  b+=float3(1.,.66,.30)*town*(1.-smoothstep(-.18,-.02,sun))*(1.-cloud)*.55;
  float rim=pow(1.-nz,3.2);b+=float3(.26,.58,1.)*rim*smoothstep(-.22,.45,sun)*1.25;
  b+=float3(.012,.020,.045);
  c=mix(c,b,smoothstep(1.,.997,r));
 }
 float2 s=m+normalize(L.xy)*R*1.004;float f=length((p-s)*float2(1.,1.));
 c+=float3(1.,.90,.74)*(.60*exp(-f*17.)+1.1*exp(-f*70.))+float3(.35,.5,1.)*.20*exp(-abs(p.y-s.y)*70.)*exp(-abs(p.x-s.x)*3.2);
 c=1.-exp(-c*1.35);
 return mix(c,float3(.008,.012,.028),smoothstep(.95,1.5,p.y)*.86);
}
half4 main(float2 p) {
    float3 c = calm(scene(placeOf(p)), p);
    c += (hash(floor(p)) - 0.5) / 170.0; // Or the soft skies show steps.
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}"""

    const val SEA = TOOLS + """float up(){return sin((day-.25)*6.28318);} // Height of the sun: 0 at six.
float3 low3(float3 night,float3 edge,float3 noon){float u=up();return mix(mix(night,edge,smoothstep(-.32,-.02,u)),noon,smoothstep(.04,.5,u));}
float sunX(){return mix(.62,.89,smoothstep(.05,.38,up()));} // Beside the numbers when it is high.
float3 sky(float2 p,float hz){
 float u=up();float h=clamp(p.y/hz,0.,1.);float night=1.-smoothstep(-.25,.02,u);
 float3 zen=low3(float3(.010,.018,.055),float3(.16,.20,.42),float3(.10,.34,.70));
 float3 mid=low3(float3(.025,.045,.110),float3(.70,.42,.46),float3(.24,.43,.62));
 float3 hor=low3(float3(.080,.130,.230),float3(1.05,.66,.34),float3(.84,.92,.96));
 float3 c=h<.6?mix(zen,mid,smoothstep(.0,.6,h)):mix(mid,hor,smoothstep(.6,1.,h));
 float2 s=night>.5?float2(.68,.62):float2(sunX(),hz-.03-.86*max(u,-.1));float d=length(p-s);
 float3 sc=mix(float3(1.,.80,.50),float3(.70,.80,1.),night);
 float far=max(hz-p.y,.015);float2 q=float2((p.x-.5)/far*.34+time*.008,.55/far);
 float n=fbm5(q*float2(1.,1.25)),n2=fbm5(q*float2(1.,1.25)+float2(.10,.16)*clamp((p.x-s.x)*5.,-1.,1.));
 float cl=smoothstep(.47,.76,n)*smoothstep(.02,.18,far);float edge=clamp((n-n2)*3.4+.45,0.,1.);
 float3 bright=mix(hor*1.15,sc*1.25,exp(-d*2.6)),dim=mix(mid,zen,.45)*.85;
 c+=night*(starsAt(p,.24,27.)+.5*starsAt(p+5.,.3,50.))*(1.-h)*(1.-cl);
 c+=sc*(mix(.50,.26,night)*exp(-d*5.5)+.85*exp(-d*22.));
 c=mix(c,mix(dim,bright,edge),cl*.82);
 c=mix(c,mix(float3(1.3,1.12,.86),float3(1.02,1.03,1.08)*(.80+.25*fbm3(p*36.)),night),(1.-smoothstep(.043,.047,d))*(1.-cl*.55));
 return c;
}
float3 scene(float2 p){
 float hz=.98;float u=up();float night=1.-smoothstep(-.25,.02,u);
 float3 deep=low3(float3(.004,.010,.026),float3(.040,.050,.100),float3(.012,.085,.150));
 if(p.y<hz){float3 c=sky(p,hz);return c;}
 float y=p.y-hz;float z=.16/(y+.012);float2 w=float2((p.x-.5)*z*5.2,z*7.5);
 float t=time*.42;float e=.06;
 float a=fbm5(w*.55+float2(t*.20,t*.55))*1.5+fbm3(w*1.7+float2(-t*.35,t*.9))*.55;
 float ax=fbm5(w*.55+float2(e,0.)+float2(t*.20,t*.55))*1.5+fbm3(w*1.7+float2(e,0.)+float2(-t*.35,t*.9))*.55;
 float ay=fbm5(w*.55+float2(0.,e)+float2(t*.20,t*.55))*1.5+fbm3(w*1.7+float2(0.,e)+float2(-t*.35,t*.9))*.55;
 float2 g=float2(ax-a,ay-a)/e;float near=smoothstep(0.,.75,y);g*=waves;
 float2 m=float2(p.x+g.x*mix(.03,.16,near),hz-y*.72-abs(g.y)*mix(.05,.34,near));m.y=clamp(m.y,0.,hz-.012);
 float3 r=sky(m,hz);float fres=mix(.94,.22,smoothstep(0.,.62,y));fres=clamp(fres+g.y*.13,0.05,1.);
 float3 c=mix(deep*(1.2+.8*g.y),r,fres);
 float sx=night>.5?.68:sunX();float path=exp(-square((p.x-sx+g.x*.05)/(.045+y*.30)));
 float spark=smoothstep(.55,1.25,g.y+.55*noise(w*3.+t));
 c+=mix(float3(1.,.74,.42),float3(.62,.74,1.),night)*path*spark*mix(1.15,.08,smoothstep(0.,.22,y))*mix(1.,.55,night)*smoothstep(-.6,.0,u+night);
 c=mix(c,low3(float3(.09,.14,.24),float3(1.,.66,.40),float3(.82,.90,.95)),exp(-y*36.)*.55);
 return mix(c,deep*.75,smoothstep(.0,.40,y)*.86);
}
half4 main(float2 p) {
    float3 c = calm(scene(placeOf(p)), p);
    c += (hash(floor(p)) - 0.5) / 170.0; // Or the soft skies show steps.
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
half4 inkAt(float2 p) { return half4(1.0); }"""

    const val AURORA = TOOLS + """float curtain(float2 p,float s,out float up1){
 float x=p.x*1.15+s;float wave=fbm3(float2(x*1.4+time*.012,s+time*.010));
 float foot=.46+.66*wave-.16*sin(x*2.6+s*3.+time*.03);
 float fold=fbm3(float2(x*3.+2.*wave,s*2.+time*.02));
 float d=foot-p.y;                                   // Above the foot, positive.
 float rays=.35+.95*noise(float2(x*34.+fold*16.,time*.10+s))*noise(float2(x*11.+fold*6.,s+time*.05))*1.6;
 float len=.13+.30*fold;up1=clamp(d/(len*2.3),0.,1.);
 float a=smoothstep(-.022,.018,d)*exp(-max(d,0.)/len)*rays;
 return a*smoothstep(.30,.62,fbm3(float2(x*1.1-time*.008,s+4.)));
}
float3 heaven(float2 p,float soft){
 float3 c=mix(float3(.006,.012,.034),float3(.018,.055,.085),smoothstep(0.,1.,p.y));
 c+=(.8*starsAt(p,.09,25.)+.5*starsAt(p+4.,.18,46.)+.35*starsAt(p+9.,.3,80.))*float3(.85,.94,1.)*soft;
 for(int i=0;i<3;i++){float h;float s=2.3+float(i)*4.7;float a=curtain(p*float2(1.,1.+.10*float(i)),s,h);
  float3 k=mix(float3(low.rgb),float3(.10,.62,.72),smoothstep(0.,.45,h));k=mix(k,float3(high.rgb),smoothstep(.30,.95,h));
  c+=k*a*(1.15-.22*float(i));}
 return c;
}
float pine(float x,float n,float s,float y){float c=floor(x*n),f=(fract(x*n)-.5)*2.+.4*(hash(float2(c,s+1.))-.5);float h=.45+.55*hash(float2(c,s));
 float v=y/h;if(v>1.||v<0.)return 0.;float br=.55+.45*fract(v*7.);float w=(1.-v)*.62*br+.03;return 1.-smoothstep(w-.07,w,abs(f));}
float woods(float2 p,float base){float far=.026*(fbm3(float2(p.x*3.,2.))*2.);float d=base-far-p.y;float k=step(d,0.);
 k=max(k,pine(p.x,30.,3.,(d+.004)/.075));k=max(k,pine(p.x+.37,21.,8.,(d+.004)/.105));k=max(k,pine(p.x+.11,43.,5.,(d+.004)/.055));return k;}
float3 scene(float2 p){
 float hz=1.10;float3 night=float3(.004,.010,.018);
 if(p.y<hz){
  float3 c=1.-exp(-heaven(p,1.)*1.55);
  float ridge=hz-.06-.19*fbm5(float2(p.x*2.1+4.,1.));c=mix(c,float3(.010,.032,.046)+.10*c,smoothstep(0.,.004,p.y-ridge));
  c=mix(c,float3(.04,.12,.13),exp(-abs(p.y-hz)*26.)*.45);
  return mix(c,night,woods(p,hz));
 }
 float y=p.y-hz;float rip=(noise(float2(p.x*9.,y*120./(1.+y*4.)-time*.5))-.5)*(.012+.07*y);
 float2 m=float2(p.x+rip,hz-y*1.05-rip*1.5);
 float3 c=1.-exp(-heaven(m,.25)*1.45);c*=float3(.60,.72,.78);
 float ridge=hz-.06-.19*fbm5(float2(m.x*2.1+4.,1.));c=mix(c,float3(.008,.022,.030),smoothstep(0.,.02,m.y-ridge));
 c=mix(c,night,woods(m,hz)*.92);c+=float3(.05,.13,.13)*exp(-y*60.)*.6;
 return mix(c,night*1.3,smoothstep(.05,.72,y)*.80);
}
half4 main(float2 p) {
    float3 c = calm(scene(placeOf(p)), p);
    c += (hash(floor(p)) - 0.5) / 170.0; // Or the soft skies show steps.
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}"""

    const val FOREST = TOOLS + """float fir(float2 q,float s){ // One tree: q.x around 0, q.y from 0 at the top to 1 at the foot, both in heights of the tree.
 if(q.y<0.)return 0.;float t=pow(q.y,.85)*11.;float tier=fract(t+.12*sign(q.x)+s);float w=q.y*.235*(.46+.54*tier)+.0015;
 w*=.72+.60*noise(float2(q.y*60.,s*9.+sign(q.x)*5.));w+=.012*noise(float2(q.x*160.,q.y*30.+s))*smoothstep(.02,.2,q.y);
 return 1.-smoothstep(w-.004,w+.004,abs(q.x));}
float row(float2 p,float n,float s,float foot,float high,float open){float k=0.;for(int j=0;j<4;j++){float x=p.x*n+float(j)*.27+s;float c=floor(x);float b=hash(float2(c,s+float(j)));
  float h=high*(.62+.55*b);float2 q=float2((fract(x)-.5+.22*(hash(float2(c,s+9.))-.5))/n/h,(p.y-(foot-h))/h);float at=p.x-q.x*h;if(abs(at-.52)>open)k=max(k,fir(q,b*31.));}return k;}
float3 scene(float2 p){
 float2 m=clockPlace();float d=length(p-m);
 float3 far=float3(.17,.33,.43),near=float3(.004,.012,.018);
 float3 c=mix(float3(.018,.045,.085),far*.85,smoothstep(0.,1.05,p.y));
 c+=starsAt(p,.25,25.)*(1.-smoothstep(.2,.7,p.y))*float3(.8,.9,1.);
 c+=float3(.42,.60,.72)*(.42*exp(-d*3.4)+.35*exp(-d*9.));
 c=mix(c,float3(.93,.96,.94)*(.80+.22*fbm3(p*22.)),1.-smoothstep(.166,.171,d));
 for(int i=0;i<5;i++){float k=float(i)/4.;float foot=mix(1.02,1.98,k*k*.6+k*.4),high=mix(.30,1.28,k*k*.7+k*.3);
  float t=row(p+float2(.0015*sin(time*.4+float(i))*(foot-p.y),0.),1.62/mix(.30,1.28,k*k*.7+k*.3),float(i)*7.+3.,foot,high,i==4?.42:i==3?.24:0.);
  float3 b=mix(far*.78,near,pow(k,.62));c=mix(c,b,max(t,smoothstep(foot-.02,foot+.03,p.y)));
  float mist=fbm5(float2(p.x*1.9-time*.016*(1.+k)+float(i)*3.,p.y*3.6+float(i)*7.));
  float band=exp(-square((p.y-foot+.05)/mix(.13,.26,k)));c=mix(c,mix(far*1.25,far*.45,k),band*clamp(mist*2.-.35,0.,1.)*mix(1.,.80,k)*fog);}
 c=mix(c,near*1.1,smoothstep(1.22,1.70,p.y)*.80);
 for(int i=0;i<24;i++){float f=float(i);if(f>=(6.+10.*screenTime)*fireflies)break;float2 b=float2(hash(float2(f,1.)),hash(float2(f,2.)));
  float2 at=float2(.06+.88*b.x+.05*sin(time*.23*(.6+b.y)+f*2.),.92+.98*b.y+.045*sin(time*.31*(.5+b.x)+f*1.3));
  float on=pow(.5+.5*sin(time*(.55+.5*b.x)+f*2.4),2.2);float e=length(p-at)/(.75+.7*b.y);
  c+=float3(1.,.83,.32)*on*(.95*exp(-e*e*52000.)+.26*exp(-e*42.));}
 return c;
}
half4 main(float2 p) {
    float3 c = calm(scene(placeOf(p)), p);
    c += (hash(floor(p)) - 0.5) / 170.0; // Or the soft skies show steps.
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
half4 inkAt(float2 p) { // Dark on the moon, and light outside.
    return half4(half3(mix(float3(0.05, 0.11, 0.16), float3(1.0), smoothstep(0.155, 0.18, length(placeOf(p) - clockPlace())))), 1.0);
}"""

    const val PHOTO = TOOLS + """float3 yours(float2 p) { // Any photo: it fills the screen and goes round very slowly, darker where there are words.
    float t = time * speed * 0.03; float tall = 2.2231;
    float2 room = photoSize.x / photoSize.y > 1.0 / tall ? float2(photoSize.y / photoSize.x / tall, 1.0) : float2(1.0, photoSize.x / photoSize.y * tall);
    float2 q = (float2(p.x, p.y / tall) - 0.5) * (0.92 - 0.05 * menu) + 0.035 * float2(sin(t), cos(t * 0.8));
    float3 c = photoAt(q * room + 0.5);
    float h = p.y / tall;
    return c * (1.0 - 0.45 * smoothstep(0.32, 0.05, h)) * (1.0 - 0.72 * smoothstep(0.42, 0.72, h));
}
float3 scene(float2 p){
 if(photoSize.z>.5)return yours(p);
 float2 q=p-float2(.58,.70);float a=.05*sin(time*speed*.05);q=float2x2(cos(a),sin(a),-sin(a),cos(a))*q;q*=.66*(1.+.03*sin(time*speed*.07))*(1.-.20*menu);
 float r=length(q);q+=.004*float2(noise(q*7.+time*speed*.05)-.5,noise(q*7.+40.-time*speed*.05)-.5)*smoothstep(.0,.2,r); // The gas moves a little.
 float2 t=q*float2(1.,.742)+float2(.512,.350);float3 c=photoAt(t);
 float bright=dot(c,float3(.33));c*=1.-.35*smoothstep(.35,.95,bright);
 c*=.62+.45*c;
 c*=mix(.30,1.,smoothstep(.18,.62,p.y+.25*(p.x-.4)));
 return mix(c,float3(.010,.009,.016),smoothstep(.86,1.32,p.y));
}
half4 main(float2 p) {
    float3 c = calm(scene(placeOf(p)), p);
    c += (hash(floor(p)) - 0.5) / 170.0; // Or the soft skies show steps.
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}"""

    const val YIN = TOOLS + """float light(float2 q,float s){float v=smoothstep(-s,s,q.x);
 v=mix(v,1.,1.-smoothstep(.5-s,.5+s,length(q-float2(0.,.5))));v=mix(v,0.,1.-smoothstep(.5-s,.5+s,length(q+float2(0.,.5))));
 v=mix(v,0.,1.-smoothstep(.13-s,.13+s,length(q-float2(0.,.5))));return mix(v,1.,1.-smoothstep(.13-s,.13+s,length(q+float2(0.,.5))));}
const float R = 0.405;
float2x2 turned() { float a = 0.30 * sin(time * speed * 0.06); return float2x2(cos(a), sin(a), -sin(a), cos(a)); }
float3 scene(float2 p){
 float2 m=clockPlace();float2 g=(p-m)/R;float2x2 T=turned();float2 q=T*g;float r=length(g);
 float3 c=mix(float3(.030,.034,.042),float3(.008,.009,.012),smoothstep(.2,1.8,length(p-float2(.4,.45))));
 c+=float3(.55,.62,.74)*.16*exp(-max(r-1.,0.)*4.2);
 float v=light(q,.006);
 float s=.045;float2 sl=float2(light(T*(g+float2(s,0.)),s)-light(T*(g-float2(s,0.)),s),light(T*(g+float2(0.,s)),s)-light(T*(g-float2(0.,s)),s));
 float2 w=float2(fbm3(q*1.6+3.),fbm3(q*1.6+8.+time*.01));
 float vein=1.-abs(2.*fbm5(q*1.7+w*2.2)-1.);
 float3 white=float3(.93,.92,.89)-float3(.20,.19,.17)*pow(vein,7.)*veins;
 float3 black=float3(.030,.034,.042)+float3(.26,.235,.19)*pow(1.-abs(2.*fbm5(q*1.9+w*2.+20.)-1.),16.)*veins;
 float3 L=normalize(float3(-.5,-.75,.62));float dome=sqrt(max(1.-r*r*.86,0.));float3 N=normalize(float3(g*.55-sl*.28*float2(1.),dome));
 float3 b=mix(black,white,v);float dif=clamp(dot(N,L),0.,1.);b*=.42+.82*dif;
 float spec=pow(max(dot(reflect(-L,N),float3(0.,0.,1.)),0.),26.);b+=spec*mix(.16,.06,v);
 b*=1.-.30*smoothstep(.86,1.,r);b+=float3(.8,.87,1.)*.32*smoothstep(.955,.992,r)*clamp(dot(g,float2(-.55,-.83)),0.,1.);
 c=mix(c,b,1.-smoothstep(.994,1.004,r));
 return mix(c,float3(.010,.011,.014),smoothstep(1.10,1.5,p.y)*.5);
}
half4 main(float2 p) {
    float3 c = calm(scene(placeOf(p)), p);
    c += (hash(floor(p)) - 0.5) / 170.0; // Or the soft skies show steps.
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
half4 inkAt(float2 p) { // Dark on the white side, and light on the black one.
    float2 g = (placeOf(p) - clockPlace()) / R;
    float v = light(turned() * g, 0.006) * (1.0 - smoothstep(0.99, 1.0, length(g)));
    return half4(half3(mix(float3(0.96), float3(0.05, 0.055, 0.065), v)), 1.0);
}"""
}
