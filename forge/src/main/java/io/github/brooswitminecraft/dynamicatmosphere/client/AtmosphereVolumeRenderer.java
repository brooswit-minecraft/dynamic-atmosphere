package io.github.brooswitminecraft.dynamicatmosphere.client;


import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import java.util.Map;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

public final class AtmosphereVolumeRenderer extends RenderStateShard {
    private static final int SLICES_PER_BATCH = 4096;
    private static final RenderType VOLUME = RenderType.create(
        "dynamicatmosphere_volume", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
        1024 * 1024, false, false,
        RenderType.CompositeState.builder()
            .setShaderState(POSITION_COLOR_SHADER)
            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
            .setDepthTestState(LEQUAL_DEPTH_TEST)
            .setWriteMaskState(COLOR_WRITE)
            .setCullState(NO_CULL)
            .setOutputState(PARTICLES_TARGET)
            .createCompositeState(false));
    private static AtmosphereSliceOrder ordered = new AtmosphereSliceOrder();
    private static AtmosphereSliceBuffer geometry = new AtmosphereSliceBuffer();
    private static Long2ByteOpenHashMap loadedChunks = new Long2ByteOpenHashMap();
    private static ByteBufferBuilder storage;
    private static MultiBufferSource.BufferSource buffers;
    private static int renderedCellCount;
    private static int renderedSliceCount;
    private static int renderedCoarseCount;
    private static int lastRayCells,lastRayCoarseCells;
    private record VaporShade(long period,double chance) {}
    private static final java.util.WeakHashMap<AtmosphereLodHierarchy.Volume,VaporShade> vaporShades = new java.util.WeakHashMap<>();

    private static int shadeVapor(int rgb, ClientLevel level, AtmosphereClientCache cache, AtmosphereLodHierarchy.Volume cell) {
        // Stagger climate lookups; all slices of a visible volume share one sample.
        long period = Math.floorDiv(level.getGameTime() + ((cell.x*31L+cell.y*17L+cell.z)&7),8);
        var shade = vaporShades.get(cell);
        if (shade == null || shade.period() != period) {
            double chance = cell.weightedLeafChance(leaf -> {
                if (!level.getChunkSource().hasChunk(Math.floorDiv(leaf.x,4),Math.floorDiv(leaf.z,4))) return 0;
                return cache.formationChance(level,leaf);
            });
            shade = new VaporShade(period,chance);
            vaporShades.put(cell,shade);
        }
        return VaporShadeColor.apply(rgb,shade.chance());
    }

    private record VolumeLight(long period, int light) {}
    private static final java.util.WeakHashMap<AtmosphereLodHierarchy.Volume,VolumeLight> volumeLights = new java.util.WeakHashMap<>();

    /**
     * Built-in pitch-black darkness for atmosphere volumes: a volume whose sampled light is block
     * 0 with no skylight renders black, so vapor, cave fog and coloured gases never paint a grey
     * or coloured haze over a pitch-black cave, while volumes near torches, lava or open sky keep
     * their colour (see {@link PitchDarkness#lightFactor}). Opacity is unchanged; only colour is
     * scaled. Light is re-sampled every 8 ticks per volume, staggered like the vapor shade.
     */
    private static int darken(int rgb, ClientLevel level, AtmosphereLodHierarchy.Volume cell, float strength,int dynamic) {
        long period = Math.floorDiv(level.getGameTime() + ((cell.x*31L+cell.y*17L+cell.z)&7),8);
        var cached = volumeLights.get(cell);
        if (cached == null || cached.period() != period) {
            cached = new VolumeLight(period, sampleVolumeLight(level, cell));
            volumeLights.put(cell, cached);
        }
        int light = cached.light();
        if (light < 0) return rgb;
        light=Math.max(light>>4,dynamic)<<4 | (light&15);
        return PitchDarkness.scaleRgb(rgb, PitchDarkness.lightFactor(light >> 4, light & 15, strength));
    }

    private static final double[][] CENTER_POINT = {{.5, .5, .5}};
    private static final double[][] COARSE_POINTS = {{.5, .5, .5},
        {.25, .25, .25}, {.75, .25, .25}, {.25, .75, .25}, {.75, .75, .25},
        {.25, .25, .75}, {.75, .25, .75}, {.25, .75, .75}, {.75, .75, .75}};

    /** Brightest block and sky level (packed block << 4 | sky) at the centre, plus octant centres of coarse volumes; -1 if unloaded. */
    private static int sampleVolumeLight(ClientLevel level, AtmosphereLodHierarchy.Volume cell) {
        double size = cell.size();
        int block = -1, sky = -1;
        var pos = new BlockPos.MutableBlockPos();
        for (double[] point : size > 4 ? COARSE_POINTS : CENTER_POINT) {
            pos.set((int)Math.floor(cell.blockX()+size*point[0]), (int)Math.floor(cell.blockY()+size*point[1]),
                (int)Math.floor(cell.blockZ()+size*point[2]));
            int light = PitchDarknessClient.sampleVanilla(level, pos);
            if (light < 0) continue;
            block = Math.max(block, light >> 4);
            sky = Math.max(sky, light & 15);
        }
        return block < 0 ? -1 : block << 4 | sky;
    }

    private static final BiomeFogCache<PalettedContainerRO<Holder<Biome>>> biomeFog = new BiomeFogCache<>(2048);

    static void clearBiomeFog() {
        biomeFog.clear();
    }

    private static CellLightCache lighting = new CellLightCache();
    private static ClientLevel lightingLevel;

    static void render(RenderLevelStageEvent event, ClientLevel level, AtmosphereClientCache cache,
                       Map<AtmosphereRenderMaterial, MaterialClientSession> materials) {
        renderedCellCount = 0;
        renderedSliceCount = 0;
        renderedCoarseCount = 0;
        // MINECRAFT-432: one config snapshot for the whole frame, threaded explicitly into every
        // material/cell below, instead of each of them independently calling snapshot() -- a
        // config reload mid-frame can no longer make one material/cell see different tuning than
        // another within the same frame (the acceptance criterion this preserves).
        var config = io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.snapshot();
        // Report measured readiness only after a visible fog workload actually drew.
        io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.reportFogRayMarchReady(false);
        if (!config.enabled()) return;
        if (cache.size() == 0 && materials.values().stream().allMatch(session -> session.cache().size() == 0)) return;
        var profile = AtmosphereFrameEvent.start();
        var metrics = ClientAtmosphereMetrics.instance();
        long metricStart = metrics.beginVolume();
        var position = event.getCamera().getPosition();
        var look = event.getCamera().getLookVector();
        var camera = new AtmosphereVolumeGeometry.Point(position.x, position.y, position.z);
        var forward = new AtmosphereVolumeGeometry.Point(look.x(), look.y(), look.z());
        // MINECRAFT-432: one normalized camera-facing basis for the whole frame, instead of
        // every visible volume's geometry generation renormalizing the same look vector and
        // rebuilding the same right/up cross products.
        var basis = AtmosphereVolumeGeometry.Basis.of(forward);
        if (level != lightingLevel) {
            lighting = new CellLightCache();
            clearBiomeFog();
            lightingLevel = level;
        }
        var celestial = celestialFrame(event, level, config);
        lighting.beginFrame();
        biomeFog.beginFrame();
        if (storage == null) {
            storage = new ByteBufferBuilder(1024 * 1024);
            buffers = MultiBufferSource.immediate(storage);
        }
        float[] color = RenderSystem.getShaderColor().clone();
        var shader = RenderSystem.getShader();
        RenderSystem.setShaderColor(1, 1, 1, 1);
        var batch = new Batch(level, event.getPartialTick().getGameTimeDeltaPartialTick(true), celestial, config);
        try {
            if(config.fogQuality().mode()==io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.FogRenderMode.RAY_MARCH) {
                double reach=Math.max(1,Minecraft.getInstance().options.getEffectiveRenderDistance())*16.0*config.maxDistanceMultiplier();
                var frame=WorldFogRayMarchRenderer.begin(level,config,reach,camera);
                if(frame!=null){
                    if(frame.rebuild()){
                        var grid=frame.grid();
                        for(var entry:materials.entrySet())visit(event,level,entry.getValue().cache(),camera,basis,entry.getKey(),config,batch,true,grid);
                        visit(event,level,cache,camera,basis,AtmosphereRenderMaterial.VAPOR,config,batch,true,grid);
                        lighting.refresh(key -> celestial.sample(level,key));
                        lastRayCells=renderedCellCount;lastRayCoarseCells=renderedCoarseCount;
                    }else{renderedCellCount=lastRayCells;renderedCoarseCount=lastRayCoarseCells;}
                    if(WorldFogRayMarchRenderer.draw(event,frame,camera,config.fogQuality().steps(),reach)){
                        io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.reportFogRayMarchReady(renderedCellCount+renderedCoarseCount>0);
                        batch.vertexCount=4;metrics.finishVolume(metricStart,renderedCellCount,0,4);
                        return;
                    }
                    // If the experimental backend cannot draw, retain the default path this frame.
                    renderedCellCount=0;renderedCoarseCount=0;
                }
            }else WorldFogRayMarchRenderer.invalidateGrid();
            for (var entry : materials.entrySet()) {
                visit(event, level, entry.getValue().cache(), camera, basis, entry.getKey(), config,
                    batch, true,null);
            }
            boolean mixed = !ordered.isEmpty();
            // AFTER_PARTICLES already has the event model-view rotation on RenderSystem's
            // stack. These vertices are camera-relative: do not apply that matrix twice.
            // Lit vapor can have different colors across volumes and needs depth ordering too.
            visit(event, level, cache, camera, basis, AtmosphereRenderMaterial.VAPOR, config, batch,
                mixed || celestial.active() || AtmosphereRenderMaterial.VAPOR.usesAmbientFog(),null);
            lighting.refresh(key -> celestial.sample(level,key));
            ordered.drawIndices(batch::draw);
            batch.flush();
            if(config.fogQuality().mode()==io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.FogRenderMode.SLICES)
                io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.reportFogRayMarchReady(WorldFogRayMarchRenderer.ready()&&renderedCellCount+renderedCoarseCount>0);
            metrics.finishVolume(metricStart, renderedCellCount, renderedSliceCount, batch.vertexCount);
        } finally {
            if (profile != null) profile.finish(renderedSliceCount, geometry.skipped, batch.vertexCount);
            geometry.clear();
            loadedChunks.clear();
            ordered.clear();
            // RenderType.draw does not clear its state if the GPU upload throws.
            try {
                VOLUME.clearRenderState();
            } finally {
                RenderSystem.setShader(() -> shader);
                RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
            }
        }
    }

    private static void visit(RenderLevelStageEvent event, ClientLevel level, AtmosphereClientCache cache,
                              AtmosphereVolumeGeometry.Point camera, AtmosphereVolumeGeometry.Basis basis,
                              AtmosphereRenderMaterial material,
                              io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.Snapshot config,
                              Batch batch, boolean sort, RayMarchGrid rayGrid) {
        int viewChunks = Minecraft.getInstance().options.getEffectiveRenderDistance();
        var tuning = material.tuning(config);
        double maxDistanceMultiplier = config.maxDistanceMultiplier();
        double viewBlocks = Math.max(1, viewChunks) * 16.0;
        double maxDistance = viewBlocks * maxDistanceMultiplier;
        double fadeStart = maxDistance * config.fadeStartFraction();
        cache.setReachMultiplier(maxDistanceMultiplier);
        cache.setView(camera.x(), camera.z(), viewChunks);
        var selection = cache.lodSelection(camera.x(), camera.y(), camera.z(), viewChunks);
        double tick = cache.renderTick(event.getPartialTick().getGameTimeDeltaPartialTick(false));
        java.util.function.Predicate<net.minecraft.world.phys.AABB> inFrustum = rayGrid!=null ? ignored -> true : event.getFrustum()::isVisible;
        for (int pass = 0; pass < 2; pass++) {
            boolean fallback = pass == 1;
            var cells = fallback ? selection.unloadedFallbacks() : selection.volumes();
            var groups = fallback ? selection.fallbackGroups() : selection.volumeGroups();
            // Runs wholly outside the frustum are stepped over; everything else is tested as before.
            for (int i = groups.next(0, inFrustum); i < cells.size(); i = groups.next(i + 1, inFrustum)) {
                var cell = cells.get(i);
                double distanceSquared = AtmosphereLodHierarchy.horizontalDistanceSquared(cell, camera.x(), camera.z());
                if (distanceSquared > maxDistance * maxDistance || !inFrustum.test(cell.bounds())) continue;
                if (fallback || cell.size() < 16) {
                    int cx = Math.floorDiv(cell.x, 16 / cell.baseCellSize);
                    int cz = Math.floorDiv(cell.z, 16 / cell.baseCellSize);
                    long key = ChunkPos.asLong(cx, cz);
                    byte loaded = loadedChunks.get(key);
                    if (loaded == 0) {
                        loaded = (byte) (level.getChunkSource().hasChunk(cx, cz) ? 1 : -1);
                        loadedChunks.put(key, loaded);
                    }
                    if (!AtmosphereLodHierarchy.visibleWhenLoaded(cell, fallback, loaded == 1)) continue;
                }
                double horizontalDistance = Math.sqrt(distanceSquared);
                float fade = AtmosphereVolumeGeometry.fadeMultiplier(horizontalDistance, fadeStart, maxDistance);
                if (fade <= 0) continue;
                // MINECRAFT-432: Vapor's fog-darkness opacity boost (extra optical density) and
                // distance fade (a plain post-hoc alpha multiply) must combine in that exact
                // order -- see AtmosphereRenderMaterial#vaporSliceAlpha -- every other material's
                // fade behaviour is unchanged. Folded into an AlphaAdjust hook that lodSlices
                // applies at slice-generation time, instead of copying the returned list a
                // second time afterward just to rewrite every slice's alpha.
                var ambient = material == AtmosphereRenderMaterial.VAPOR || material.usesAmbientFog()
                    ? batch.ambient(level,cell) : null;
                AtmosphereVolumeGeometry.MonotoneAlphaAdjust alphaAdjust = material == AtmosphereRenderMaterial.VAPOR
                    ? rawAlpha -> AtmosphereRenderMaterial.vaporSliceAlpha(
                        rawAlpha, fade, ambient.color(), config.vaporDarknessOpacityBoost())
                    : fade < 1 ? rawAlpha -> rawAlpha * fade : rawAlpha -> rawAlpha;
                // Farthest-corner check, horizontal only: decides whether any part of this
                // cell's box can extend past the cylindrical reach and needs clipping.
                double dx = Math.max(Math.abs(cell.blockX() - camera.x()), Math.abs(cell.blockX() + cell.size() - camera.x()));
                double dz = Math.max(Math.abs(cell.blockZ() - camera.z()), Math.abs(cell.blockZ() + cell.size() - camera.z()));
                double reach = dx * dx + dz * dz > maxDistance * maxDistance ? maxDistance : Double.POSITIVE_INFINITY;
                int first = geometry.size;
                float amount=cell.amount(tick);
                if(rayGrid==null)AtmosphereVolumeGeometry.appendSlices(cell, amount, camera, basis,
                    tuning.opticalDensity(), config.slicesPerBaseCell(), alphaAdjust, reach, geometry);
                if (rayGrid!=null ? amount>0 : geometry.size > first) {
                    int rgb = batch.color(level,cell,material,ambient);
                    if (material == AtmosphereRenderMaterial.VAPOR) rgb = shadeVapor(rgb,level,cache,cell);
                    // Glow Gas is drawn as self-lit haze (README), so darkness leaves it alone.
                    if (!material.selfLit()) {
                        var light=WorldFogIllumination.volume(level,cell,COARSE_POINTS,CENTER_POINT);
                        if(batch.darkness>0)rgb=darken(rgb,level,cell,batch.darkness,light.dynamicBrightness());
                        rgb=FogLightColor.apply(rgb,light.rgb(),DynamicAtmosphereClientConfig.fogColorAbsorption());
                    }
                    if(rayGrid!=null){
                        // Match the existing material/darkness/fade alpha at its reference spacing,
                        // then integrate equivalent optical depth through actual world length.
                        double spacing=cell.baseCellSize/(double)config.slicesPerBaseCell();
                        float reference=alphaAdjust.apply(AtmosphereVolumeGeometry.sliceAlpha(amount,spacing,cell.baseCellSize,tuning.opticalDensity()));
                        double equivalent=-Math.log1p(-Math.clamp(reference,0,.999999))*1000.0*cell.baseCellSize/(.6*amount*spacing);
                        rayGrid.add(cell.blockX(),cell.blockY(),cell.blockZ(),cell.size(),amount,equivalent,cell.baseCellSize,rgb,1);
                    }else java.util.Arrays.fill(geometry.rgb, first, geometry.size, rgb);
                    if (cell.level > 0) renderedCoarseCount++;
                    else renderedCellCount++;
                    if(rayGrid!=null)continue;
                    if (sort) ordered.add(geometry, first, material);
                    else {
                        for (int slice = first; slice < geometry.size; slice++) batch.draw(slice, material);
                        geometry.size = first;
                    }
                }
            }
        }
    }

    private static final class Batch {
        private record Ambient(float[] color, int[] palette) {}
        private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Ambient> biomeColors =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
        private final BiomeFogCache.PaletteSource<PalettedContainerRO<Holder<Biome>>> biomePalettes;
        private final float daylight;
        private final float rain;
        private final float thunder;
        private final CelestialFrame celestial;
        /** Pitch-black darkness strength for this frame (0 = off); see PitchDarknessClient#strength. */
        final float darkness;
        private final io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.Snapshot config;
        private final Map<AtmosphereRenderMaterial, int[]> palettes = new java.util.HashMap<>();
        private VertexConsumer vertices;
        private int slices;
        private int vertexCount;
        Batch(ClientLevel level, float partialTick, CelestialFrame celestial,
              io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.Snapshot config) {
            this.biomePalettes = (sx, sy, sz) -> {
                var chunk = level.getChunkSource().getChunk(sx, sz,
                    net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
                return chunk == null ? null : chunk.getSection(level.getSectionIndexFromSectionY(sy)).getBiomes();
            };
            this.daylight = net.minecraft.util.Mth.clamp(net.minecraft.util.Mth.cos(level.getTimeOfDay(partialTick)
                * (float)(Math.PI*2)) * 2 + .5f, 0, 1);
            this.rain = level.getRainLevel(partialTick);
            this.thunder = level.getThunderLevel(partialTick);
            this.celestial = celestial;
            this.config = config;
            this.darkness = PitchDarknessClient.strength(partialTick);
        }

        Ambient ambient(ClientLevel level, AtmosphereLodHierarchy.Volume cell) {
            double half = cell.size()*.5;
            int x = (int)Math.floor(cell.blockX()+half);
            int y = (int)Math.floor(cell.blockY()+half);
            int z = (int)Math.floor(cell.blockZ()+half);
            // Match ChunkAccess.getNoiseBiome's vertical clamp for distant LOD cells.
            y = net.minecraft.util.Mth.clamp(y, level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
            int rgb = biomeFog.color(x, y, z, biomePalettes,
                (palette, qx, qy, qz) -> palette.get(qx, qy, qz).value().getFogColor());
            var ambient = biomeColors.get(rgb);
            if (ambient == null) {
                var color = level.effects().getBrightnessDependentFogColor(
                    net.minecraft.world.phys.Vec3.fromRGB24(rgb),daylight);
                float weather = 1 - thunder*.5f;
                float rg = (1-rain*.5f)*weather;
                float blue = (1-rain*.4f)*weather;
                ambient = new Ambient(new float[]{(float)color.x*rg,(float)color.y*rg,(float)color.z*blue},new int[36]);
                biomeColors.put(rgb,ambient);
            }
            return ambient;
        }

        int color(ClientLevel level, AtmosphereLodHierarchy.Volume cell, AtmosphereRenderMaterial material, Ambient ambient) {
            int light = 0;
            if (celestial.active()) {
                double half = cell.size() * .5;
                long key = BlockPos.asLong((int)Math.floor(cell.blockX()+half),
                    (int)Math.floor(cell.blockY()+half), (int)Math.floor(cell.blockZ()+half));
                light = lighting.visibility(key);
                if (light < 0) {
                    // Provisional local skylight until this cell's directional rays are available.
                    var pos = BlockPos.of(key);
                    light = level.isLoaded(pos) ? Math.round(level.getBrightness(net.minecraft.world.level.LightLayer.SKY,pos)/3f)*7 : 0;
                    lighting.remember(key,light);
                }
            }
            int[] palette = material.usesAmbientFog() ? ambient.palette() : palettes.computeIfAbsent(material, m -> new int[36]);
            if (palette[light] == 0) {
                var base = material.usesAmbientFog() ? ambient.color() : unpack(material.tuning(config).color());
                float[] rgb = CelestialTint.blend(base,celestial.sunColor,celestial.sunWeight*(light/6)/5,
                    celestial.moonColor,celestial.moonWeight*(light%6)/5);
                palette[light] = 0xff000000 | ((int)(rgb[0]*255f)<<16) | ((int)(rgb[1]*255f)<<8) | (int)(rgb[2]*255f);
            }
            return palette[light] & 0xffffff;
        }

        void draw(int slice, AtmosphereRenderMaterial material) {
            if (vertices == null) vertices = buffers.getBuffer(VOLUME);
            int color = (geometry.alpha[slice] << 24) | geometry.rgb[slice];
            // MINECRAFT-387: Vapor's fog-darkness opacity boost is already baked into
            // slice.alpha() by visit() (applied before distance fade -- see there); every
            // other material's alpha is likewise already final by the time it reaches here.
            int origin = geometry.offsets[slice];
            // Quad indices (0,1,2 and 2,3,0) encode two consecutive fan triangles.
            // Repeating the final vertex pads an unpaired triangle with a zero-area one.
            int last = geometry.offsets[slice + 1] - 3;
            for (int i = origin + 3; i < last; i += 6) {
                vertex(vertices, origin, color);
                vertex(vertices, i, color);
                vertex(vertices, i + 3, color);
                vertex(vertices, Math.min(i + 6, last), color);
                vertexCount += 4;
            }
            renderedSliceCount++;
            if (++slices >= config.slicesPerBatch()) flush();
        }

        void flush() {
            if (vertices != null) buffers.endBatch(VOLUME);
            vertices = null;
            slices = 0;
        }
    }

    private static final double OCCLUSION_RAY_MAX_DISTANCE = 96.0;

    private record CelestialFrame(double sunWeight, double moonWeight, float[] sunColor, float[] moonColor,
                                  CelestialTint.Vector[] sunRays, CelestialTint.Vector[] moonRays) {
        boolean active() { return sunWeight > 0 || moonWeight > 0; }

        int sample(ClientLevel level, long key) {
            var origin = new net.minecraft.world.phys.Vec3(BlockPos.getX(key),BlockPos.getY(key),BlockPos.getZ(key));
            return clearRays(level,origin,sunRays)*6 + clearRays(level,origin,moonRays);
        }
    }

    private static CelestialFrame celestialFrame(RenderLevelStageEvent event, ClientLevel level,
            io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig.Snapshot config) {
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        double strength = level.effects().skyType() == DimensionSpecialEffects.SkyType.NORMAL
            ? config.celestialTintMaxStrength() * (1-level.getRainLevel(partial)) : 0;
        double angle = level.getSunAngle(partial);
        var sun = CelestialTint.sunDirection(angle);
        var moon = CelestialTint.moonDirection(angle);
        double sw = strength * CelestialTint.horizonWeight(sun.y(),.06);
        double mw = strength * CelestialTint.horizonWeight(moon.y(),.06);
        return new CelestialFrame(sw,mw,unpack(config.sunTintColor()),unpack(config.moonTintColor()),
            sw > 0 ? CelestialTint.jitterRing(sun,.08,4) : null,
            mw > 0 ? CelestialTint.jitterRing(moon,.08,4) : null);
    }

    private static int clearRays(ClientLevel level, net.minecraft.world.phys.Vec3 origin, CelestialTint.Vector[] rays) {
        int clear = 0;
        if (rays != null) for (var ray : rays) if (!rayObstructed(level,origin,ray)) clear++;
        return clear;
    }

    /**
     * Amanatides-Woo 3D grid traversal: visits every voxel the ray from {@code eye} along
     * {@code ray} passes through, in order, up to {@link #OCCLUSION_RAY_MAX_DISTANCE} -- unlike
     * fixed-distance point sampling, this cannot skip over a wall thinner than a sample step,
     * since every cell boundary the ray crosses is itself one of the visited voxels.
     */
    private static boolean rayObstructed(ClientLevel level, net.minecraft.world.phys.Vec3 eye, CelestialTint.Vector ray) {
        int x = (int) Math.floor(eye.x), y = (int) Math.floor(eye.y), z = (int) Math.floor(eye.z);
        int stepX = Double.compare(ray.x(), 0), stepY = Double.compare(ray.y(), 0), stepZ = Double.compare(ray.z(), 0);
        double tDeltaX = ray.x() != 0 ? Math.abs(1 / ray.x()) : Double.POSITIVE_INFINITY;
        double tDeltaY = ray.y() != 0 ? Math.abs(1 / ray.y()) : Double.POSITIVE_INFINITY;
        double tDeltaZ = ray.z() != 0 ? Math.abs(1 / ray.z()) : Double.POSITIVE_INFINITY;
        double tMaxX = ray.x() != 0 ? ((stepX > 0 ? x + 1 - eye.x : eye.x - x) / Math.abs(ray.x())) : Double.POSITIVE_INFINITY;
        double tMaxY = ray.y() != 0 ? ((stepY > 0 ? y + 1 - eye.y : eye.y - y) / Math.abs(ray.y())) : Double.POSITIVE_INFINITY;
        double tMaxZ = ray.z() != 0 ? ((stepZ > 0 ? z + 1 - eye.z : eye.z - z) / Math.abs(ray.z())) : Double.POSITIVE_INFINITY;
        var pos = new BlockPos.MutableBlockPos();
        for (double t = 0; t <= OCCLUSION_RAY_MAX_DISTANCE; ) {
            pos.set(x, y, z);
            if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) return false;
            if (level.getBlockState(pos).getLightBlock(level, pos) >= 15) return true;
            if (tMaxX < tMaxY && tMaxX < tMaxZ) { x += stepX; t = tMaxX; tMaxX += tDeltaX; }
            else if (tMaxY < tMaxZ) { y += stepY; t = tMaxY; tMaxY += tDeltaY; }
            else { z += stepZ; t = tMaxZ; tMaxZ += tDeltaZ; }
        }
        return false;
    }

    private static float[] unpack(int rgb) {
        return new float[] {((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f};
    }

    private static void vertex(VertexConsumer vertices, int offset, int color) {
        vertices.addVertex(geometry.xyz[offset], geometry.xyz[offset + 1], geometry.xyz[offset + 2]).setColor(color);
    }

    static void close() {
        WorldFogRayMarchRenderer.close();
        vaporShades.clear();
        volumeLights.clear();
        clearBiomeFog();
        ordered = new AtmosphereSliceOrder();
        geometry = new AtmosphereSliceBuffer();
        loadedChunks = new Long2ByteOpenHashMap();
        if (storage != null) {
            storage.close();
            storage = null;
            buffers = null;
        }
        renderedCellCount = 0;
        renderedSliceCount = 0;
        renderedCoarseCount = 0;
        lighting = new CellLightCache();
        lightingLevel = null;
    }

    public static int renderedCellCount() { return renderedCellCount; }
    public static int renderedSliceCount() { return renderedSliceCount; }
    public static int renderedCoarseCount() { return renderedCoarseCount; }

    private AtmosphereVolumeRenderer() {
        super("dynamicatmosphere_volume", () -> { }, () -> { });
    }
}
