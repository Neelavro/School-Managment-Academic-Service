package com.example.academic_service.service;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PrincipalSignatureTest {

    static byte[] png(int type, boolean ink) throws Exception {
        BufferedImage im = new BufferedImage(600, 400, type);
        Graphics2D g = im.createGraphics();
        if (type == BufferedImage.TYPE_INT_RGB) { g.setColor(Color.WHITE); g.fillRect(0, 0, 600, 400); }
        g.setColor(new Color(20, 30, 120));
        if (ink) g.fillRect(150, 160, 300, 80);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(im, "png", out);
        return out.toByteArray();
    }

    @Test
    void cutsWhiteAndTransparentMargins() throws Exception {
        for (int type : new int[]{BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_INT_ARGB}) {
            BufferedImage out = ImageIO.read(new ByteArrayInputStream(PrincipalSignature.trim(png(type, true))));
            assertEquals(300, out.getWidth());
            assertEquals(80, out.getHeight());
        }
    }

    @Test
    void keepsBlankOrUnreadableImagesAsTheyAre() throws Exception {
        byte[] blank = png(BufferedImage.TYPE_INT_RGB, false), junk = {1, 2, 3};
        assertSame(blank, PrincipalSignature.trim(blank));
        assertSame(junk, PrincipalSignature.trim(junk));
    }
}
