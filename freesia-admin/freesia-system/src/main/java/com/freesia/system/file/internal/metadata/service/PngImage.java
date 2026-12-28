package com.freesia.system.file.internal.metadata.service;

import com.freesia.system.file.internal.management.dto.FileError;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.CRC32;

/** Avatar and brand crop surfaces export PNG. Bound both the encoded input and the decoded raster. */
final class PngImage {
    static final long MAX_BYTES = 2 * 1024 * 1024 - 1;
    private PngImage() {}

    static void verify(InputStream content, long size) {
        try (var image = new MemoryCacheImageInputStream(content)) {
            verifyChunks(image, size);
            image.seek(0);
            var reader = ImageIO.getImageReadersByFormatName("png").next();
            try {
                reader.setInput(image, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 2048 || height > 2048) throw FileError.INVALID.error();
                reader.read(0).flush();
            } finally { reader.dispose(); }
        } catch (IOException | RuntimeException invalid) { throw FileError.INVALID.error(); }
    }

    // ImageIO may finish decoding a raster without checking the CRCs or even seeing IEND.
    private static void verifyChunks(MemoryCacheImageInputStream image, long size) throws IOException {
        if (size > MAX_BYTES || image.readLong() != 0x89504e470d0a1a0aL) throw FileError.INVALID.error();
        var crc = new CRC32();
        byte[] buffer = new byte[8192];
        while (true) {
            int length = image.readInt();
            if (length < 0 || length > size - image.getStreamPosition() - 8) throw FileError.INVALID.error();
            image.readFully(buffer, 0, 4);
            boolean end = buffer[0] == 'I' && buffer[1] == 'E' && buffer[2] == 'N' && buffer[3] == 'D';
            crc.reset();
            crc.update(buffer, 0, 4);
            for (int left = length; left > 0;) {
                int count = Math.min(left, buffer.length);
                image.readFully(buffer, 0, count);
                crc.update(buffer, 0, count);
                left -= count;
            }
            if (image.readUnsignedInt() != crc.getValue()) throw FileError.INVALID.error();
            if (end) {
                if (length != 0 || image.getStreamPosition() != size) throw FileError.INVALID.error();
                return;
            }
        }
    }
}
