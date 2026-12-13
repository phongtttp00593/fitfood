package com.fitfood.combo;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.web.multipart.MultipartFile;

final class ComboImage {
    private ComboImage() {}

    static byte[] read(MultipartFile file) {
        if (file == null || file.isEmpty()) return null;
        if (file.getSize() > 5 * 1024 * 1024) throw new IllegalArgumentException("Ảnh tối đa 5 MB.");
        try (var stream = file.getInputStream();
             var input = new MemoryCacheImageInputStream(stream)) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Hãy chọn ảnh JPG hoặc PNG.");
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"JPEG".equalsIgnoreCase(format) && !"PNG".equalsIgnoreCase(format))
                    throw new IllegalArgumentException("Hãy chọn ảnh JPG hoặc PNG.");
                reader.setInput(input, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if ((long) width * height > 24_000_000)
                    throw new IllegalArgumentException("Vui lòng chọn ảnh không quá 24 megapixel.");
                var settings = reader.getDefaultReadParam();
                int step = Math.max(1, Math.max(width, height) / 1600);
                settings.setSourceSubsampling(step, step, 0, 0);
                BufferedImage source = reader.read(0, settings);
                double scale = Math.min(1, 1600.0 / Math.max(source.getWidth(), source.getHeight()));
                var cover = new BufferedImage(Math.max(1, (int)(source.getWidth() * scale)),
                        Math.max(1, (int)(source.getHeight() * scale)), BufferedImage.TYPE_INT_RGB);
                var graphics = cover.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(source, 0, 0, cover.getWidth(), cover.getHeight(), Color.WHITE, null);
                } finally {
                    graphics.dispose();
                }
                var output = new ByteArrayOutputStream();
                ImageIO.write(cover, "jpeg", output);
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Không đọc được ảnh. Hãy chọn một tệp JPG hoặc PNG khác.", e);
        }
    }
}
