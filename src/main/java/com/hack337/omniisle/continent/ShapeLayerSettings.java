package com.hack337.omniisle.continent;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.noise.OctavePerlinNoiseSampler;
import net.minecraft.util.math.random.CheckedRandom;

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
        this.rotSin = this.hasRot ? MathHelper.sin(rotation) : 0.0F;
        this.rotCos = this.hasRot ? MathHelper.cos(rotation) : 0.0F;
        this.multiplier = entry.multiplier;
        this.overlap = entry.overlap;
        this.noise = new ShapeLayerSettings.Noise(entry.noise);
    }

    public static class Noise {
        private final OctavePerlinNoiseSampler sampler;
        private final double scale;

        public Noise(IslandShapeConfig.Entry.Noise noise) {
            this.sampler = OctavePerlinNoiseSampler.create(
                new CheckedRandom(noise.getSeed()),
                noise.first_octave,
                (DoubleList)(noise.amplitudes instanceof DoubleList l ? l : new DoubleArrayList(noise.amplitudes))
            );
            this.scale = noise.scale / this.sampler.method_40556(-1.0);
        }

        public double sample(double x, double z) {
            return this.sampler.sample(x, 1.95, z) * this.scale;
        }
    }
}
