package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.function.Function;

/** Shared world-corner RGB interpolation without changing quad geometry, normals, UV or AO. */
public final class TerrainColorSamples {
    private TerrainColorSamples() {}
    public record Lighting(int rgb,int baseRgb,boolean complete) {
        public Lighting(int rgb,boolean complete){this(rgb,rgb,complete);}
    }
    public static final class Face {
        private final BlockPos block;
        private final Direction normal;
        private final Function<BlockPos,Lighting> samples;
        private final Lighting[] corners=new Lighting[9];
        public Face(BlockPos block,Direction normal,Function<BlockPos,Lighting> samples) {
            this.block=block;this.normal=normal;this.samples=samples;
        }
        private Lighting at(int u,int v) {
            int i=(u+1)*3+v+1; Lighting cached=corners[i];if(cached!=null)return cached;
            BlockPos pos=switch(normal.getAxis()) {
                case X -> block.offset(0,u,v);
                case Y -> block.offset(u,0,v);
                case Z -> block.offset(u,v,0);
            };
            Lighting a=samples.apply(pos),b=samples.apply(pos.relative(normal));
            return corners[i]=new Lighting(WorldLightField.max(a.rgb,b.rgb),WorldLightField.max(a.baseRgb,b.baseRgb),a.complete&&b.complete);
        }
        /** Full and partial faces use identical tangent-space interpolation at shared world vertices. */
        public Lighting vertex(float x,float y,float z) {
            float u=normal.getAxis()==Direction.Axis.X?y:x;
            float v=normal.getAxis()==Direction.Axis.Z?y:z;
            // Unusual modded quadrilateral overhangs are clamped for this terrain-only sampler.
            u=Math.max(0,Math.min(1,u))-.5f;v=Math.max(0,Math.min(1,v))-.5f;
            int ui=(int)Math.floor(u),vi=(int)Math.floor(v);float fu=u-ui,fv=v-vi;
            Lighting a=at(ui,vi),b=fu==0?a:at(ui+1,vi),c=fv==0?a:at(ui,vi+1),d=fu==0?c:fv==0?b:at(ui+1,vi+1);
            return new Lighting(bilinear(a.rgb,b.rgb,c.rgb,d.rgb,fu,fv),bilinear(a.baseRgb,b.baseRgb,c.baseRgb,d.baseRgb,fu,fv),a.complete&&b.complete&&c.complete&&d.complete);
        }
    }
    static int bilinear(int a,int b,int c,int d,float u,float v) {
        int result=0;
        for(int shift=0;shift<=16;shift+=8) {
            float top=(a>>shift&255)*(1-u)+(b>>shift&255)*u;
            float bottom=(c>>shift&255)*(1-u)+(d>>shift&255)*u;
            result|=Math.round(top*(1-v)+bottom*v)<<shift;
        }
        return result;
    }
    /** Baked quad per-vertex RGBA bytes (R low byte, A high); alpha and existing model color survive. */
    public static int multiplyRgba(int existing,int rgb,boolean replacement) {
        return multiplyRgba(existing,rgb,replacement,1);
    }
    public static int multiplyRgba(int existing,int rgb,boolean replacement,float intensityScale) {
        float r=replacement?(rgb>>16&255)/255f:WorldLightField.hue(rgb,16);
        float g=replacement?(rgb>>8&255)/255f:WorldLightField.hue(rgb,8);
        float b=replacement?(rgb&255)/255f:WorldLightField.hue(rgb,0);
        return existing&0xFF000000 | (Math.round((existing>>16&255)*b*intensityScale)<<16) | (Math.round((existing>>8&255)*g*intensityScale)<<8) | Math.round((existing&255)*r*intensityScale);
    }
}
