package io.github.brooswitminecraft.dynamicatmosphere.client.lighting;

import io.github.brooswitminecraft.dynamicatmosphere.clientmixin.WorldLightViewAreaAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ViewArea;

/** Exact ViewArea residency, rather than letting far section modulo indices dirty unrelated meshes. */
public final class ResidentTerrainSection {
    private ResidentTerrainSection() {}
    public static ViewArea area(Minecraft mc) {
        return mc.levelRenderer==null?null:((WorldLightViewAreaAccessor)mc.levelRenderer).atmosphere$viewArea();
    }
    public static boolean contains(ViewArea area,ClientLevel level,int sx,int sy,int sz) {
        if(area.getLevelHeightAccessor()!=level)return false;
        int grid=area.getViewDistance()*2+1,height=level.getSectionsCount(),y=sy-level.getMinSection();
        if(y<0||y>=height)return false;
        int x=Math.floorMod(sx,grid),z=Math.floorMod(sz,grid),i=(z*height+y)*grid+x;
        if(i<0||i>=area.sections.length)return false;
        var origin=area.sections[i].getOrigin();
        return origin.getX()==sx*16&&origin.getY()==sy*16&&origin.getZ()==sz*16;
    }
}
