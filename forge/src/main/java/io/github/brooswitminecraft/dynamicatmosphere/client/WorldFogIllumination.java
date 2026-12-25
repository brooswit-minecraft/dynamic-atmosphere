package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.AtmosphereIllumination;
import io.github.brooswitminecraft.dynamicatmosphere.WorldIlluminationConfig;
import io.github.brooswitminecraft.dynamicatmosphere.client.lighting.WorldIlluminationClient;
import io.github.brooswitminecraft.dynamicatmosphere.illumination.DynamicLightColor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

/** Per-source fog evaluation independent of the terrain lighting mode. */
public final class WorldFogIllumination {
    public record Sample(int dynamicBrightness,int rgb) {
        static final Sample EMPTY=new Sample(0,0);
        Sample max(Sample b) {return new Sample(Math.max(dynamicBrightness,b.dynamicBrightness),DynamicLightColor.max(rgb,b.rgb));}
    }

    public static Sample camera(ClientLevel level,BlockPos p) {
        return point(level,p,DynamicAtmosphereClientConfig.dynamicAtmosphereIllumination()!=AtmosphereIllumination.OFF,
            DynamicAtmosphereClientConfig.blockFogIllumination()!=AtmosphereIllumination.OFF,
            DynamicAtmosphereClientConfig.skyFogIllumination()!=AtmosphereIllumination.OFF);
    }

    static Sample volume(ClientLevel level,AtmosphereLodHierarchy.Volume cell,double[][] octants,double[][] center) {
        AtmosphereIllumination dynamic=DynamicAtmosphereClientConfig.dynamicAtmosphereIllumination();
        AtmosphereIllumination block=DynamicAtmosphereClientConfig.blockFogIllumination();
        AtmosphereIllumination sky=DynamicAtmosphereClientConfig.skyFogIllumination();
        Sample result=Sample.EMPTY;
        if(dynamic==AtmosphereIllumination.BASIC||block==AtmosphereIllumination.BASIC||sky==AtmosphereIllumination.BASIC) {
            var camera=Minecraft.getInstance().gameRenderer.getMainCamera().getBlockPosition();
            result=point(level,camera,dynamic==AtmosphereIllumination.BASIC,block==AtmosphereIllumination.BASIC,sky==AtmosphereIllumination.BASIC);
        }
        boolean d=perVolume(dynamic),b=perVolume(block),s=perVolume(sky);
        if(!d&&!b&&!s)return result;
        double size=cell.size();
        boolean extra=size>4&&(dynamic==AtmosphereIllumination.PER_SAMPLE||block==AtmosphereIllumination.PER_SAMPLE||sky==AtmosphereIllumination.PER_SAMPLE);
        double[][] points=extra?octants:center;
        var pos=new BlockPos.MutableBlockPos();
        // The first point is always the centre; additional octants only belong to PER_SAMPLE sources.
        for(int i=0;i<points.length;i++) {
            var p=points[i];
            pos.set((int)Math.floor(cell.blockX()+size*p[0]),(int)Math.floor(cell.blockY()+size*p[1]),(int)Math.floor(cell.blockZ()+size*p[2]));
            result=result.max(point(level,pos,i==0?d:dynamic==AtmosphereIllumination.PER_SAMPLE,
                i==0?b:block==AtmosphereIllumination.PER_SAMPLE,i==0?s:sky==AtmosphereIllumination.PER_SAMPLE));
        }
        return result;
    }

    private static boolean perVolume(AtmosphereIllumination m) {return m==AtmosphereIllumination.PER_VOLUME||m==AtmosphereIllumination.PER_SAMPLE;}
    private static Sample point(ClientLevel level,BlockPos p,boolean dynamic,boolean block,boolean sky) {
        if(!dynamic&&!block&&!sky)return Sample.EMPTY;
        int brightness=dynamic?DynamicIlluminationClient.light(level,p):0;
        int rgb=dynamic?DynamicIlluminationClient.color(level,p):0;
        // Configured color toggles do not turn off actual light: they make its contribution neutral.
        if(dynamic&&!WorldIlluminationConfig.dynamicColorsEnabled())rgb=DynamicLightColor.atLight(DynamicLightColor.WHITE,brightness);
        if(block||sky) {
            var staticLight=WorldIlluminationClient.sample(level,p);
            // A pending section uses the actual vanilla brightness in neutral color, not an invented zero.
            int nativeLight=(!staticLight.blockComplete()&&block||!staticLight.skyComplete()&&sky)?PitchDarknessClient.sampleVanilla(level,p):-1;
            if(block) {
                int contribution=staticLight.blockComplete()?staticLight.blockRgb():nativeLight<0?0:DynamicLightColor.atLight(DynamicLightColor.WHITE,nativeLight>>4);
                rgb=DynamicLightColor.max(rgb,WorldIlluminationConfig.blockColorsEnabled()?contribution:neutral(contribution));
            }
            if(sky) {
                int contribution=staticLight.skyComplete()?staticLight.skyRgb():nativeLight<0?0:DynamicLightColor.atLight(DynamicLightColor.WHITE,nativeLight&15);
                rgb=DynamicLightColor.max(rgb,WorldIlluminationConfig.skyColorsEnabled()?contribution:neutral(contribution));
            }
        }
        return new Sample(brightness,rgb);
    }
    static int neutral(int rgb) {int max=Math.max((rgb>>16)&255,Math.max((rgb>>8)&255,rgb&255)); return max<<16|max<<8|max;}
    private WorldFogIllumination() {}
}
