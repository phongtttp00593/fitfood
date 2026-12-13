package com.fitfood.combo;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import static org.junit.jupiter.api.Assertions.*;

class ComboImageTest {
    @Test
    void resizesPngToJpegForMenu() throws Exception {
        var stream = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2000, 1000, BufferedImage.TYPE_INT_ARGB), "png", stream);
        var file = new MockMultipartFile("imageFile", "test.png", "image/png", stream.toByteArray());
        byte[] result = ComboImage.read(file);
        assertEquals(0xff, result[0] & 0xff);
        assertEquals(0xd8, result[1] & 0xff);
        var image = ImageIO.read(new ByteArrayInputStream(result));
        assertEquals(1600, image.getWidth());
        assertEquals(800, image.getHeight());
    }

    @Test
    void allowsNoFileButRejectsDisguisedText() {
        assertNull(ComboImage.read(null));
        var file = new MockMultipartFile("imageFile", "food.jpg", "image/jpeg", "text".getBytes());
        assertThrows(IllegalArgumentException.class, () -> ComboImage.read(file));
    }
}
