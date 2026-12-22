package com.hack337.omniisle.continent;

import net.minecraft.world.level.levelgen.synth.NoiseStack;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

public class ShapeLayerSettings {
    public final double xTran;
    public final double zTran;
    public final double xSize;
    public final double zSize;
    public final float rotSin;
    public final float rotCos;
    public final float multiplier;
    public final boolean hasRot;
    public final boolean overlap;
    public final ShapeLayerSettings.Noise noise;

    public ShapeLayerSettings(IslandShapeConfig.Entry entry) {
        this.xTran = entry.center_x;
        this.zTran = entry.center_z;
        this.xSize = 1.0 / entry.x_divisor;
        this.zSize = 1.0 / entry.z_divisor;
        float rotation = -entry.rotation_degrees * (float) (Math.PI / 180.0);
        this.hasRot = rotation != 0.0F;
        this.rotSin = this.hasRot ? Mth.sin(rotation) : 0.0F;
        this.rotCos = this.hasRot ? Mth.cos(rotation) : 0.0F;
        this.multiplier = entry.multiplier;
        this.overlap = entry.overlap;
        this.noise = new ShapeLayerSettings.Noise(entry.noise);
    }

    public static class Noise {
        private final NoiseStack sampler;
        private final double scale;

        public Noise(IslandShapeConfig.Entry.Noise noise) {
            var layers = NoiseStack.builder();
            var random = new LegacyRandomSource(noise.getSeed()).forkPositional();
            double norm = 0;
            for (int i = 0; i < noise.amplitudes.size(); i++) {
                int octave = noise.first_octave + i;
                float weight = Math.scalb(noise.amplitudes.get(i).floatValue(), -i);
                if (weight == 0) continue;
                layers.add(new PerlinNoise(random.fromHashOf("octave_" + octave)), Math.scalb(1.0, octave), weight);
                norm += Math.abs(weight);
            }
            this.sampler = layers.build();
            this.scale = norm > 0 ? noise.scale / norm : 0;
        }

        public double sample(double x, double z) {
            return this.sampler.get(x, 1.95, z) * this.scale;
        }
    }
}
