package io.github.brooswitminecraft.dynamicatmosphere.illumination;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

/** Additional client-only partial-face cost. Sixteen regular samples use the visual outline,
 * not high-resolution entity collision ramps. The native full-face opacity remains authoritative. */
public final class PartialLightFace {
    private PartialLightFace() {}
    public static VoxelShape outline(BlockState state,BlockGetter view,BlockPos pos) {
        // Layered Blocks' outline may be the same expensive precision ramp collider. Use
        // its documented nominal anchor/layer height here, not its live neighbour ramp cache.
        var id=BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if(id.getNamespace().equals("dynamicterrain")&&id.getPath().startsWith("layered_")) {
            Integer layers=null;boolean ceiling=false;
            for(var e:state.getValues().entrySet()) {
                if(e.getKey().getName().equals("layers")&&e.getValue() instanceof Integer n)layers=n;
                if(e.getKey().getName().equals("anchor"))ceiling=e.getValue().toString().equalsIgnoreCase("ceiling");
            }
            if(layers!=null&&layers>0&&layers<=16) {
                double h=layers/16d;return Shapes.box(0,ceiling?1-h:0,0,1,ceiling?1:h,1);
            }
        }
        return state.getShape(view,pos);
    }
    public static int mask(VoxelShape shape,Direction side) {
        if(shape.isEmpty())return 0;
        int bits=0;var axis=side.getAxis();boolean positive=side.getAxisDirection()==Direction.AxisDirection.POSITIVE;
        for(AABB b:shape.toAabbs()) {
            double edge=positive?b.max(axis):b.min(axis);
            if(positive?edge<.999999:edge>.000001)continue;
            for(int u=0;u<4;u++)for(int v=0;v<4;v++) {
                double a=(u+.5)/4,c=(v+.5)/4;
                boolean covered=switch(axis) {
                    case X->a>=b.minY&&a<b.maxY&&c>=b.minZ&&c<b.maxZ;
                    case Y->a>=b.minX&&a<b.maxX&&c>=b.minZ&&c<b.maxZ;
                    case Z->a>=b.minX&&a<b.maxX&&c>=b.minY&&c<b.maxY;
                };
                if(covered)bits|=1<<(u*4+v);
            }
        }
        return bits;
    }
    public static int extra(int from,int to) {
        int union=(from|to)&0xffff;
        // Full transparent shape (e.g. glass) is still governed by the vanilla light property.
        // Partial obstruction attenuates by one to three, never becomes a false opaque wall.
        int count=Integer.bitCount(union);
        return count==0||from==0xffff||to==0xffff?0:Math.min(3,(count+4)/5);
    }
}
