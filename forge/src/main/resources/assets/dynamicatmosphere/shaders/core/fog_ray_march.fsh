#version 150
uniform sampler2D DensitySampler;
uniform sampler2D SceneDepth;
uniform mat4 InverseProjection;
uniform mat4 InverseModelView;
uniform vec3 GridOrigin;
uniform float GridSize;
uniform float CellSize;
uniform float TilesAcross;
uniform int MaxSteps;
uniform float Reach;
in vec2 uv;
out vec4 fragColor;
vec4 lookupDensity(ivec3 c){
    int n=int(GridSize);if(any(lessThan(c,ivec3(0)))||any(greaterThanEqual(c,ivec3(n))))return vec4(0);
    int tiles=int(TilesAcross);return texelFetch(DensitySampler,ivec2(c.x+(c.z%tiles)*n,c.y+(c.z/tiles)*n),0);
}
void main(){
    float depth=texture(SceneDepth,uv).r;
    vec4 farView=InverseProjection*vec4(uv*2.0-1.0,1.0,1.0);
    vec3 ray=normalize(mat3(InverseModelView)*(farView.xyz/farView.w));
    vec4 hit=InverseProjection*vec4(uv*2.0-1.0,depth*2.0-1.0,1.0);
    float limit=depth>=0.999999?1.0e6:length(hit.xyz/hit.w);
    float horizontal=length(ray.xz);if(horizontal>0.0001)limit=min(limit,Reach/horizontal);
    float enter=0.0,leave=limit;
    vec3 upper=GridOrigin+vec3(GridSize*CellSize);
    for(int a=0;a<3;a++){
        if(abs(ray[a])<0.000001){if(GridOrigin[a]>0.0||upper[a]<0.0){fragColor=vec4(0);return;}}
        else {float t0=GridOrigin[a]/ray[a],t1=upper[a]/ray[a];enter=max(enter,min(t0,t1));leave=min(leave,max(t0,t1));}
    }
    if(leave<=enter){fragColor=vec4(0);return;}
    // Exact cell traversal (DDA): no camera-dependent slice planes or sampling phase.
    float t=enter;vec3 at=ray*(enter+0.0001);
    ivec3 cell=clamp(ivec3(floor((at-GridOrigin)/CellSize)),ivec3(0),ivec3(int(GridSize)-1));
    ivec3 stepDirection=ivec3(sign(ray));
    vec3 nextT=vec3(1.0e20),deltaT=vec3(1.0e20);
    for(int a=0;a<3;a++)if(abs(ray[a])>=0.000001){
        float boundary=GridOrigin[a]+float(cell[a]+(stepDirection[a]>0?1:0))*CellSize;
        nextT[a]=max(enter,boundary/ray[a]);deltaT[a]=CellSize/abs(ray[a]);
    }
    float trans=1.0;vec3 sum=vec3(0);
    for(int i=0;i<256;i++){
        if(i>=MaxSteps||trans<0.005||t>=leave||any(lessThan(cell,ivec3(0)))||any(greaterThanEqual(cell,ivec3(int(GridSize)))))break;
        float boundary=min(nextT.x,min(nextT.y,nextT.z));float end=min(leave,max(t,boundary));
        vec4 m=lookupDensity(cell);float alpha=1.0-exp(-m.a*m.a*8.0*(end-t));
        sum+=trans*alpha*m.rgb;trans*=1.0-alpha;t=end;
        if(t>=leave)break;
        for(int axis=0;axis<3;axis++)if(nextT[axis]<=boundary+0.00001){cell[axis]+=stepDirection[axis];nextT[axis]+=deltaT[axis];}
    }
    float alpha=1.0-trans;fragColor=alpha>0.0?vec4(sum/alpha,alpha):vec4(0);
}
