package com.software609.carchaseleds;

import java.io.ByteArrayOutputStream;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/** Pixel drawing for the LED panels and the PNG files they accept. */
final class PixelArt {

    /** One picture for one panel. Colors are 0xRRGGBB. */
    static final class Frame {
        final int w, h;
        final int[] rgb;
        Frame(int w, int h) { this.w = w; this.h = h; this.rgb = new int[w * h]; }
        void set(int x, int y, int c) {
            if (x < 0 || y < 0 || x >= w || y >= h) return;
            rgb[y * w + x] = c;
        }
    }

    // 5x8 font, ASCII 32..90 (lowercase is shown as uppercase). Each byte is one column.
    private static final byte[][] FONT = {
        {(byte)0x00,(byte)0x00,(byte)0x00,(byte)0x00,(byte)0x00},
        {(byte)0x00,(byte)0x00,(byte)0x5F,(byte)0x00,(byte)0x00},
        {(byte)0x00,(byte)0x07,(byte)0x00,(byte)0x07,(byte)0x00},
        {(byte)0x14,(byte)0x7F,(byte)0x14,(byte)0x7F,(byte)0x14},
        {(byte)0x24,(byte)0x2A,(byte)0x7F,(byte)0x2A,(byte)0x12},
        {(byte)0x23,(byte)0x13,(byte)0x08,(byte)0x64,(byte)0x62},
        {(byte)0x36,(byte)0x49,(byte)0x56,(byte)0x20,(byte)0x50},
        {(byte)0x00,(byte)0x08,(byte)0x07,(byte)0x03,(byte)0x00},
        {(byte)0x00,(byte)0x1C,(byte)0x22,(byte)0x41,(byte)0x00},
        {(byte)0x00,(byte)0x41,(byte)0x22,(byte)0x1C,(byte)0x00},
        {(byte)0x2A,(byte)0x1C,(byte)0x7F,(byte)0x1C,(byte)0x2A},
        {(byte)0x08,(byte)0x08,(byte)0x3E,(byte)0x08,(byte)0x08},
        {(byte)0x00,(byte)0x80,(byte)0x70,(byte)0x30,(byte)0x00},
        {(byte)0x08,(byte)0x08,(byte)0x08,(byte)0x08,(byte)0x08},
        {(byte)0x00,(byte)0x00,(byte)0x60,(byte)0x60,(byte)0x00},
        {(byte)0x20,(byte)0x10,(byte)0x08,(byte)0x04,(byte)0x02},
        {(byte)0x3E,(byte)0x51,(byte)0x49,(byte)0x45,(byte)0x3E},
        {(byte)0x00,(byte)0x42,(byte)0x7F,(byte)0x40,(byte)0x00},
        {(byte)0x72,(byte)0x49,(byte)0x49,(byte)0x49,(byte)0x46},
        {(byte)0x21,(byte)0x41,(byte)0x49,(byte)0x4D,(byte)0x33},
        {(byte)0x18,(byte)0x14,(byte)0x12,(byte)0x7F,(byte)0x10},
        {(byte)0x27,(byte)0x45,(byte)0x45,(byte)0x45,(byte)0x39},
        {(byte)0x3C,(byte)0x4A,(byte)0x49,(byte)0x49,(byte)0x31},
        {(byte)0x41,(byte)0x21,(byte)0x11,(byte)0x09,(byte)0x07},
        {(byte)0x36,(byte)0x49,(byte)0x49,(byte)0x49,(byte)0x36},
        {(byte)0x46,(byte)0x49,(byte)0x49,(byte)0x29,(byte)0x1E},
        {(byte)0x00,(byte)0x00,(byte)0x14,(byte)0x00,(byte)0x00},
        {(byte)0x00,(byte)0x40,(byte)0x34,(byte)0x00,(byte)0x00},
        {(byte)0x00,(byte)0x08,(byte)0x14,(byte)0x22,(byte)0x41},
        {(byte)0x14,(byte)0x14,(byte)0x14,(byte)0x14,(byte)0x14},
        {(byte)0x00,(byte)0x41,(byte)0x22,(byte)0x14,(byte)0x08},
        {(byte)0x02,(byte)0x01,(byte)0x59,(byte)0x09,(byte)0x06},
        {(byte)0x3E,(byte)0x41,(byte)0x5D,(byte)0x59,(byte)0x4E},
        {(byte)0x7C,(byte)0x12,(byte)0x11,(byte)0x12,(byte)0x7C},
        {(byte)0x7F,(byte)0x49,(byte)0x49,(byte)0x49,(byte)0x36},
        {(byte)0x3E,(byte)0x41,(byte)0x41,(byte)0x41,(byte)0x22},
        {(byte)0x7F,(byte)0x41,(byte)0x41,(byte)0x41,(byte)0x3E},
        {(byte)0x7F,(byte)0x49,(byte)0x49,(byte)0x49,(byte)0x41},
        {(byte)0x7F,(byte)0x09,(byte)0x09,(byte)0x09,(byte)0x01},
        {(byte)0x3E,(byte)0x41,(byte)0x41,(byte)0x51,(byte)0x73},
        {(byte)0x7F,(byte)0x08,(byte)0x08,(byte)0x08,(byte)0x7F},
        {(byte)0x00,(byte)0x41,(byte)0x7F,(byte)0x41,(byte)0x00},
        {(byte)0x20,(byte)0x40,(byte)0x41,(byte)0x3F,(byte)0x01},
        {(byte)0x7F,(byte)0x08,(byte)0x14,(byte)0x22,(byte)0x41},
        {(byte)0x7F,(byte)0x40,(byte)0x40,(byte)0x40,(byte)0x40},
        {(byte)0x7F,(byte)0x02,(byte)0x1C,(byte)0x02,(byte)0x7F},
        {(byte)0x7F,(byte)0x04,(byte)0x08,(byte)0x10,(byte)0x7F},
        {(byte)0x3E,(byte)0x41,(byte)0x41,(byte)0x41,(byte)0x3E},
        {(byte)0x7F,(byte)0x09,(byte)0x09,(byte)0x09,(byte)0x06},
        {(byte)0x3E,(byte)0x41,(byte)0x51,(byte)0x21,(byte)0x5E},
        {(byte)0x7F,(byte)0x09,(byte)0x19,(byte)0x29,(byte)0x46},
        {(byte)0x26,(byte)0x49,(byte)0x49,(byte)0x49,(byte)0x32},
        {(byte)0x03,(byte)0x01,(byte)0x7F,(byte)0x01,(byte)0x03},
        {(byte)0x3F,(byte)0x40,(byte)0x40,(byte)0x40,(byte)0x3F},
        {(byte)0x1F,(byte)0x20,(byte)0x40,(byte)0x20,(byte)0x1F},
        {(byte)0x3F,(byte)0x40,(byte)0x38,(byte)0x40,(byte)0x3F},
        {(byte)0x63,(byte)0x14,(byte)0x08,(byte)0x14,(byte)0x63},
        {(byte)0x03,(byte)0x04,(byte)0x78,(byte)0x04,(byte)0x03},
        {(byte)0x61,(byte)0x59,(byte)0x49,(byte)0x4D,(byte)0x43}
    };

    static int textWidth(String s, int scale) { return s.length() * 6 * scale - scale; }

    /** Draws text with its top-left corner at (x0, y0). */
    static void drawText(Frame f, String s, int x0, int y0, int scale, int color) {
        s = s.toUpperCase();
        for (int i = 0; i < s.length(); i++) {
            int ch = s.charAt(i);
            if (ch < 32 || ch > 90) ch = '?';
            int gx = x0 + i * 6 * scale;
            if (gx > f.w || gx + 6 * scale < 0) continue;
            for (int col = 0; col < 5; col++) {
                int bits = FONT[ch - 32][col] & 0xFF;
                for (int row = 0; row < 8; row++) {
                    if ((bits & (1 << row)) == 0) continue;
                    for (int sy = 0; sy < scale; sy++)
                        for (int sx = 0; sx < scale; sx++)
                            f.set(gx + col * scale + sx, y0 + row * scale + sy, color);
                }
            }
        }
    }

    /** Text centered on one panel; big letters if they fit. */
    static Frame centeredText(int w, int h, String s, int color) {
        Frame f = new Frame(w, h);
        int scale = (h >= 16 && textWidth(s, 2) <= w) ? 2 : 1;
        int x = Math.max(0, (w - textWidth(s, scale)) / 2);
        int y = Math.max(0, (h - 8 * scale) / 2);
        drawText(f, s, x, y, scale, color);
        return f;
    }

    /** Standard compressed RGB PNG (the panels only read compressed PNGs). */
    static byte[] png(Frame f) {
        byte[] raw = new byte[f.h * (1 + f.w * 3)];
        int o = 0;
        for (int y = 0; y < f.h; y++) {
            raw[o++] = 0;                                   // filter: none
            for (int x = 0; x < f.w; x++) {
                int c = f.rgb[y * f.w + x];
                raw[o++] = (byte) (c >> 16);
                raw[o++] = (byte) (c >> 8);
                raw[o++] = (byte) c;
            }
        }
        Deflater d = new Deflater(9);                        // zlib stream, as PNG needs
        d.setInput(raw);
        d.finish();
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) { int n = d.deflate(buf); z.write(buf, 0, n); }
        d.end();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 0, 8);
        byte[] ihdr = new byte[13];
        put32(ihdr, 0, f.w); put32(ihdr, 4, f.h);
        ihdr[8] = 8; ihdr[9] = 2;                            // 8-bit RGB
        chunk(out, "IHDR", ihdr);
        chunk(out, "IDAT", z.toByteArray());
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void put32(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24); b[o + 1] = (byte) (v >>> 16); b[o + 2] = (byte) (v >>> 8); b[o + 3] = (byte) v;
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] len = new byte[4]; put32(len, 0, data.length);
        out.write(len, 0, 4);
        byte[] t = type.getBytes();
        out.write(t, 0, 4);
        out.write(data, 0, data.length);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        byte[] c = new byte[4]; put32(c, 0, (int) crc.getValue());
        out.write(c, 0, 4);
    }

    private PixelArt() {}
}
