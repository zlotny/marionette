const FRAG = `precision highp float;
uniform vec2 R;uniform float dp,rad,T,lvl,open,wRing,wComet,wSpk,wSplit,wErr,alpha,hold,soft,still,haloK,shadeK;
uniform vec3 c0,c1,c2,cNo,cErr,cGone,surf;uniform float gone;
const float TAU=6.2831853;
vec3 flow(float f){f=fract(f)*3.;return f<1.?mix(c0,c1,smoothstep(0.,1.,f)):f<2.?mix(c1,c2,smoothstep(0.,1.,f-1.)):mix(c2,c0,smoothstep(0.,1.,f-2.));}
void main(){
  vec2 p=vec2(gl_FragCoord.x,R.y-gl_FragCoord.y)-R*.5,b=R*.5;
  vec2 q=abs(p)-b+rad;
  float d=(rad-length(max(q,0.))-min(max(q.x,q.y),0.))/dp;
  float rp=max(rad,130.*dp);q=abs(p)-b+rp;
  float hx=b.x-rp,hy=b.y-rp,qa=1.5707963*rp,L=2.*(hx+hy+qa),u;
  if(q.x>0.&&q.y>0.){float f=atan(q.x,q.y);u=p.y>0.?hx+rp*f:L-hx-rp*f;}
  else if(q.x>q.y)u=hx+qa+hy-p.y;
  else u=p.y>0.?abs(p.x):L-abs(p.x);
  float h=u/L,s=p.x>0.?h*.5:1.-h*.5;
  float w=(sin(TAU*s*9.-T*3.4)*.5+sin(TAU*s*16.+T*4.6)*.3+sin(TAU*s*27.-T*7.1)*.2)*(1.-still);
  float br=mix(.5-.5*cos(T*TAU/2.4),.6,still)*(1.-lvl);
  float coreR=7.+6.*br+lvl*(20.+12.*w),reachR=20.+24.*br+lvl*50.;
  float head=mix(fract(T*.42),.57,still),behind=fract(head-s);
  float m=max(exp(-behind*5.),1.-smoothstep(0.,.02,1.-behind));
  float coreC=1.5+25.*m,reachC=4.+56.*m,aC=.3+.7*m;
  float k=exp(-pow(h/.15,2.));
  float coreS=k*(24.+58.*lvl*(.85+.25*w)),reachS=6.+k*(60.+40.*lvl),aS=1.-smoothstep(.13,.32,h);
  float aP=smoothstep(.115,.15,h)*smoothstep(.10,.135,1.-h);
  float ds=fract(h*6.5),aE=smoothstep(.0,.03,ds-.16)*smoothstep(.0,.03,.84-ds);
  float core=coreR*wRing+coreC*wComet+coreS*wSpk+(coreR+4.)*wSplit+10.*wErr;
  float reach=reachR*wRing+reachC*wComet+reachS*wSpk+reachR*wSplit+12.*wErr;
  float mask=wRing+aC*wComet+aS*wSpk+aP*wSplit+aE*wErr;
  core*=1.-.62*hold;reach*=1.-.5*hold;
  mask*=smoothstep(0.,.07,open*1.08-h);
  core*=1.-gone;
  float solid=(1.-smoothstep(core-.7,core+.7,d))*(1.-soft);
  float e=max(d-core*(1.-soft),0.),fade=1.-smoothstep(70.,130.,d);
  float halo=exp(-e/(reach+core*soft)*2.3)*fade;
  float sh=exp(-e/(reach*1.7)*2.)*fade*shadeK*mask;
  vec3 c=flow(s*1.+T*.05*(1.-still));
  c=mix(c,mix(cNo,c0,step(0.,p.x)),wSplit);
  c=mix(c,cErr,wErr);c=mix(c,cGone,gone);
  float n=fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5453)/255.;
  float a=max(solid,halo*haloK)*mask;
  float o=a+sh*(1.-a);
  gl_FragColor=vec4(c*a+surf*sh*(1.-a),o)*alpha+n*step(.004,o*alpha);
}`;
const hex = h => [1, 3, 5].map(i => parseInt(h.slice(i, i + 2), 16) / 255);
const PAL = {
  light: {
    c0: "#D98A00",
    c1: "#E8641B",
    c2: "#D13A66",
    cNo: "#D13A66",
    cErr: "#BA1A1A",
    cGone: "#827568",
    surf: "#FFF8F4",
    haloK: 0.72,
    shadeK: 0.75,
  },
  dark: {
    c0: "#FFC04D",
    c1: "#FF8A45",
    c2: "#F0608A",
    cNo: "#F0608A",
    cErr: "#FF5449",
    cGone: "#9D8E81",
    surf: "#120D07",
    haloK: 0.62,
    shadeK: 0.6,
  },
};
function Band(cv) {
  const gl = cv.getContext("webgl", { premultipliedAlpha: true, preserveDrawingBuffer: true, antialias: false });
  if (!gl) return null;
  const sh = (t, s) => {
    const x = gl.createShader(t);
    gl.shaderSource(x, s);
    gl.compileShader(x);
    return x;
  };
  const pr = gl.createProgram();
  gl.attachShader(pr, sh(gl.VERTEX_SHADER, "attribute vec2 a;void main(){gl_Position=vec4(a,0.,1.);}"));
  gl.attachShader(pr, sh(gl.FRAGMENT_SHADER, FRAG));
  gl.linkProgram(pr);
  if (!gl.getProgramParameter(pr, gl.LINK_STATUS)) return null;
  gl.useProgram(pr);
  gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0);
  gl.bindAttribLocation(pr, 0, "a");
  gl.vertexAttribPointer(gl.getAttribLocation(pr, "a"), 2, gl.FLOAT, false, 0, 0);
  const loc = {},
    U = n => loc[n] ?? (loc[n] = gl.getUniformLocation(pr, n));
  return {
    draw(v, pal, radius, scale, zoom = 1) {
      const w = cv.clientWidth,
        h = cv.clientHeight,
        k = scale || 1;
      if (cv.width != Math.round(w * k) || cv.height != Math.round(h * k)) {
        cv.width = Math.round(w * k);
        cv.height = Math.round(h * k);
      }
      gl.viewport(0, 0, cv.width, cv.height);
      gl.uniform2f(U("R"), cv.width, cv.height);
      gl.uniform1f(U("dp"), k * zoom);
      gl.uniform1f(U("rad"), radius * k);
      for (const n in v) gl.uniform1f(U(n), v[n]);
      for (const n of ["c0", "c1", "c2", "cNo", "cErr", "cGone", "surf"]) gl.uniform3fv(U(n), hex(pal[n]));
      gl.uniform1f(U("haloK"), pal.haloK);
      gl.uniform1f(U("shadeK"), pal.shadeK);
      gl.drawArrays(gl.TRIANGLES, 0, 3);
    },
  };
}
