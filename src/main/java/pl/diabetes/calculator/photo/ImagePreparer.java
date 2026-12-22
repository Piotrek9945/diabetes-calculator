package pl.diabetes.calculator.photo;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Checks that the photo is good enough for an estimate and turns it into a JPEG of a sensible size: big enough for the
 * models to see details, no bigger than they can use (larger images only cost more).
 */
public class ImagePreparer {

    private static final float JPEG_QUALITY = 0.85f;

    private final int minShortSide;
    private final int maxLongSide;

    public ImagePreparer(int minShortSide, int maxLongSide) {
        this.minShortSide = minShortSide;
        this.maxLongSide = maxLongSide;
    }

    /**
     * @return the JPEG to send to the models
     * @throws EstimationException with a Polish message when the photo cannot be used
     */
    public byte[] prepare(byte[] photo) {
        BufferedImage image;
        try {
            image = photo == null || photo.length == 0 ? null : ImageIO.read(new ByteArrayInputStream(photo));
        } catch (IOException e) {
            image = null;
        }
        if (image == null) {
            throw new EstimationException("Nie udało się odczytać zdjęcia (obsługiwane: JPEG, PNG).");
        }
        int shortSide = Math.min(image.getWidth(), image.getHeight());
        if (shortSide < minShortSide) {
            throw new EstimationException("Zdjęcie ma za niską rozdzielczość (" + image.getWidth() + "×"
                                                  + image.getHeight() + ", min. " + minShortSide
                                                  + " px krótszego boku).");
        }
        int longSide = Math.max(image.getWidth(), image.getHeight());
        double scale = Math.min(1.0, (double) maxLongSide / longSide);
        int width = (int) Math.round(image.getWidth() * scale);
        int height = (int) Math.round(image.getHeight() * scale);
        return toJpeg(resize(image, width, height));
    }

    private static BufferedImage resize(BufferedImage source, int width, int height) {
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private static byte[] toJpeg(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(JPEG_QUALITY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException e) {
            throw new IllegalStateException("JPEG encoding failed", e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
