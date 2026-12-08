package kz.zhsr.core.storage;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Уменьшение фото: длинная сторона - не больше заданной, результат - JPEG. Поворот из EXIF (Orientation) фото телефона
 * применяется к пикселям: в JPEG без EXIF фото не ляжет на бок. Прозрачность - на белом фоне. Читает форматы Java
 * (JPEG, PNG, GIF, BMP); WebP и HEIC - нет.
 */
public final class Photos {

    /** Длинная сторона фото в хранилище, пикселей: больше - уменьшается при загрузке. */
    public static final int MAX_SIDE = 2560;

    private static final float QUALITY = 0.85f;

    private Photos() {
    }

    /** Фото: содержимое и тип файла. */
    public record Photo(byte[] data, String contentType) {
    }

    /**
     * Фото для хранилища: длинная сторона больше {@link #MAX_SIDE} - уменьшенный JPEG; иначе или формат не читается -
     * как есть.
     */
    public static Photo shrink(byte[] data, String contentType) throws IOException {
        BufferedImage img = read(data);
        if (img == null || Math.max(img.getWidth(), img.getHeight()) <= MAX_SIDE) {
            return new Photo(data, contentType);
        }
        return new Photo(jpeg(img, MAX_SIDE), "image/jpeg");
    }

    /**
     * Фото, повёрнутое по EXIF.
     *
     * @return null - формат не читается
     */
    public static BufferedImage read(byte[] data) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(data));
        if (img == null) {
            return null;
        }
        return orient(img, exifOrientation(data));
    }

    /** JPEG: длинная сторона - не больше maxSide. */
    public static byte[] jpeg(BufferedImage src, int maxSide) throws IOException {
        int w = src.getWidth();
        int h = src.getHeight();
        double scale = Math.min(1.0, (double) maxSide / Math.max(w, h));
        int tw = Math.max(1, (int) Math.round(w * scale));
        int th = Math.max(1, (int) Math.round(h * scale));
        BufferedImage dst = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, tw, th, Color.WHITE, null);
        } finally {
            g.dispose();
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.write(null, new IIOImage(dst, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    /** Повернуть и отразить фото по EXIF Orientation (1-8); 1 и неизвестное - как есть. */
    private static BufferedImage orient(BufferedImage img, int orientation) {
        if (orientation < 2 || orientation > 8) {
            return img;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        boolean swap = orientation >= 5;
        AffineTransform t = new AffineTransform();
        switch (orientation) {
            case 2 -> { t.translate(w, 0); t.scale(-1, 1); }
            case 3 -> { t.translate(w, h); t.rotate(Math.PI); }
            case 4 -> { t.translate(0, h); t.scale(1, -1); }
            case 5 -> { t.rotate(-Math.PI / 2); t.scale(-1, 1); }
            case 6 -> { t.translate(h, 0); t.rotate(Math.PI / 2); }
            case 7 -> { t.scale(-1, 1); t.translate(-h, 0); t.translate(0, w); t.rotate(3 * Math.PI / 2); }
            case 8 -> { t.translate(0, w); t.rotate(3 * Math.PI / 2); }
            default -> { }
        }
        BufferedImage dst = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, dst.getWidth(), dst.getHeight());
            g.drawImage(img, t, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    /** EXIF Orientation из JPEG (тег 0x0112 в IFD0); нет - 1. */
    static int exifOrientation(byte[] b) {
        if (b.length < 4 || (b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8) {
            return 1;
        }
        int i = 2;
        while (i + 4 <= b.length && (b[i] & 0xFF) == 0xFF) {
            int marker = b[i + 1] & 0xFF;
            int len = ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
            if (marker == 0xDA || len < 2) {
                return 1;
            }
            int seg = i + 4;
            if (marker == 0xE1 && seg + 14 <= b.length && b[seg] == 'E' && b[seg + 1] == 'x' && b[seg + 2] == 'i'
                && b[seg + 3] == 'f') {
                int tiff = seg + 6;
                boolean le = b[tiff] == 'I';
                int ifd = tiff + u32(b, tiff + 4, le);
                if (ifd + 2 > b.length) {
                    return 1;
                }
                int count = u16(b, ifd, le);
                for (int k = 0; k < count; k++) {
                    int e = ifd + 2 + k * 12;
                    if (e + 12 > b.length) {
                        return 1;
                    }
                    if (u16(b, e, le) == 0x0112) {
                        return u16(b, e + 8, le);
                    }
                }
                return 1;
            }
            i += 2 + len;
        }
        return 1;
    }

    private static int u16(byte[] b, int i, boolean le) {
        return le ? (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8 : (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static int u32(byte[] b, int i, boolean le) {
        return le ? u16(b, i, true) | u16(b, i + 2, true) << 16 : u16(b, i, false) << 16 | u16(b, i + 2, false);
    }
}
