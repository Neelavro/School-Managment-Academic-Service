package com.example.academic_service.service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;

/**
 * The Principal's signature on printed PDFs: one size on every A4 sheet, filling the line it stands on
 * (user, 2026-12-21). The panel's student-portal progress report uses the same numbers
 * (sms-web: src/features/student-portal/pdf/ProgressReportDocument.tsx) — keep them in step.
 */
final class PrincipalSignature {

    private PrincipalSignature() {}

    /** .principal-sig = the image, .principal-line = the line under it. !important: stored Grand Final pages carry an old inline height. */
    static final String CSS =
            ".principal-sig, .signatures img { display: block !important; width: 116px !important; height: 80px !important;"
            + " object-fit: contain !important; object-position: center bottom; margin: 0 auto 2px !important; }"
            + ".principal-line { width: 120px; margin: 0 auto; }";

    static String img(String dataUri) {
        return dataUri.isEmpty() ? "" : "<img src=\"" + dataUri + "\" class=\"principal-sig\">";
    }

    /** Data URI of the image without its blank margins, so the signature itself fills its space. */
    static String dataUri(byte[] image) {
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(trim(image));
    }

    /** Cuts white / transparent margins; returns the original bytes when there is nothing to cut or it can't be read. */
    static byte[] trim(byte[] image) {
        try {
            BufferedImage in = ImageIO.read(new ByteArrayInputStream(image));
            if (in == null) return image;
            int left = in.getWidth(), top = in.getHeight(), right = -1, bottom = -1;
            for (int y = 0; y < in.getHeight(); y++) {
                for (int x = 0; x < in.getWidth(); x++) {
                    if (!isInk(in.getRGB(x, y))) continue;
                    left = Math.min(left, x);
                    right = Math.max(right, x);
                    top = Math.min(top, y);
                    bottom = y;
                }
            }
            if (right < 0 || (left == 0 && top == 0 && right == in.getWidth() - 1 && bottom == in.getHeight() - 1)) return image;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(in.getSubimage(left, top, right - left + 1, bottom - top + 1), "png", out);
            return out.toByteArray();
        } catch (Exception e) {
            return image;
        }
    }

    private static boolean isInk(int argb) {
        int alpha = argb >>> 24, r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        return alpha >= 40 && Math.min(r, Math.min(g, b)) < 200;
    }
}
