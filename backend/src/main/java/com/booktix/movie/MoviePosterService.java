package com.booktix.movie;

import com.booktix.movie.MovieDtos.MoviePoster;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class MoviePosterService {

    public static final long MAX_FILE_SIZE_BYTES = 5L * 1024 * 1024;
    private static final long MAX_IMAGE_PIXELS = 12_000_000L;
    private static final int MAX_DIMENSION = 6000;

    public MoviePoster validateAndRead(MultipartFile upload) {
        if (upload == null || upload.isEmpty()) {
            throw new MoviePosterException("Select a non-empty PNG or JPEG poster");
        }
        if (upload.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new MoviePosterException("Poster image must be no larger than 5 MB");
        }

        byte[] imageBytes;
        try {
            imageBytes = upload.getBytes();
        } catch (IOException exception) {
            throw new MoviePosterException("Poster image could not be read", exception);
        }
        if (imageBytes.length == 0 || imageBytes.length > MAX_FILE_SIZE_BYTES) {
            throw new MoviePosterException("Poster image must be non-empty and no larger than 5 MB");
        }

        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(imageBytes))) {
            if (input == null) {
                throw new MoviePosterException("Poster is not a supported image");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new MoviePosterException("Poster must be a valid PNG or JPEG image");
            }

            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                String contentType = switch (format) {
                    case "png" -> "image/png";
                    case "jpeg", "jpg" -> "image/jpeg";
                    default -> throw new MoviePosterException("Poster must be a PNG or JPEG image");
                };
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION
                    || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw new MoviePosterException("Poster dimensions must not exceed 6000 pixels per side or 12 megapixels");
                }
                BufferedImage decoded = reader.read(0);
                if (decoded == null) {
                    throw new MoviePosterException("Poster image could not be decoded");
                }
                return new MoviePoster(imageBytes, contentType);
            } finally {
                reader.dispose();
            }
        } catch (MoviePosterException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw new MoviePosterException("Poster must be a valid PNG or JPEG image", exception);
        }
    }
}
