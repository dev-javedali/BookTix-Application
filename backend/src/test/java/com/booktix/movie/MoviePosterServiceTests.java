package com.booktix.movie;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class MoviePosterServiceTests {

    private final MoviePosterService posterService = new MoviePosterService();

    @Test
    void detectsActualPngAndJpegFormatsInsteadOfTrustingUploadHeaders() throws Exception {
        byte[] png = imageBytes("png");
        byte[] jpeg = imageBytes("jpeg");

        assertEquals("image/png", posterService.validateAndRead(
            new MockMultipartFile("file", "poster.jpg", "image/jpeg", png)).contentType());
        assertEquals("image/jpeg", posterService.validateAndRead(
            new MockMultipartFile("file", "poster.png", "image/png", jpeg)).contentType());
    }

    @Test
    void rejectsEmptyMalformedUnsupportedAndOversizedPosters() throws Exception {
        assertThrows(MoviePosterException.class, () -> posterService.validateAndRead(
            new MockMultipartFile("file", "empty.png", "image/png", new byte[0])));
        assertThrows(MoviePosterException.class, () -> posterService.validateAndRead(
            new MockMultipartFile("file", "fake.svg", "image/svg+xml", "<svg/>".getBytes())));

        byte[] oversized = new byte[(int) MoviePosterService.MAX_FILE_SIZE_BYTES + 1];
        assertThrows(MoviePosterException.class, () -> posterService.validateAndRead(
            new MockMultipartFile("file", "large.png", "image/png", oversized)));

        byte[] tooWide = imageBytes(6001, 1, "png");
        assertThrows(MoviePosterException.class, () -> posterService.validateAndRead(
            new MockMultipartFile("file", "wide.png", "image/png", tooWide)));
    }

    private static byte[] imageBytes(String format) throws Exception {
        return imageBytes(4, 3, format);
    }

    private static byte[] imageBytes(int width, int height, String format) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        return output.toByteArray();
    }
}
