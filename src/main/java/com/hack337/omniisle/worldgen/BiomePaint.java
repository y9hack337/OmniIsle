package com.hack337.omniisle.worldgen;

import java.util.Base64;
import java.util.List;

/** Paint follows the island mask in world space. Byte zero means automatic distribution.
 * Store paths separately so changing the order of the editor palette cannot remap a world. */
public final class BiomePaint {
    public static final int SIZE = 192;
    private static final int AREA = SIZE * SIZE;

    private BiomePaint() {}

    public static int index(double x, double z, double span) {
        int px = (int)Math.floor((x / span + 0.5) * SIZE);
        int pz = (int)Math.floor((z / span + 0.5) * SIZE);
        return px < 0 || pz < 0 || px >= SIZE || pz >= SIZE ? -1 : pz * SIZE + px;
    }

    public static String[] decode(String data, List<String> palette) {
        if (data.isEmpty()) return new String[0];
        if (data.length() != AREA / 3 * 4 || palette.size() > 255) {
            throw new IllegalArgumentException("Invalid OmniIsle biome paint size");
        }
        byte[] pixels = Base64.getDecoder().decode(data);
        if (pixels.length != AREA) throw new IllegalArgumentException("Incomplete OmniIsle biome paint");
        String[] result = new String[AREA];
        for (int i = 0; i < AREA; i++) {
            int id = pixels[i] & 255;
            if (id > palette.size()) throw new IllegalArgumentException("Invalid OmniIsle paint index");
            if (id != 0) result[i] = palette.get(id - 1);
        }
        return result;
    }
}
