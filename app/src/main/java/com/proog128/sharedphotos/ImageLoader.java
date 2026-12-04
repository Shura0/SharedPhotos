package com.proog128.sharedphotos;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.util.Log;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.MetadataException;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.exif.ExifThumbnailDirectory;
import com.drew.metadata.iptc.IptcDirectory;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;

public class ImageLoader {
    public static class Image {
        private Bitmap bmp_;
        private Metadata metadata_;
        private String caption_ = "";
        private String date_ = "";

        public Image(Bitmap bmp, Metadata metadata) {
            Matrix matrix = new Matrix();

            if(metadata != null) {
                matrix.preConcat(rotation(metadata));
            }

            if(matrix.isIdentity()) {
                bmp_ = bmp;
            } else {
                bmp_ = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), matrix, true);
            }

            if(metadata != null) {
                metadata_ = metadata;

                Directory d = metadata_.getDirectory(IptcDirectory.class);
                if(d != null) {
                    caption_ = d.getString(IptcDirectory.TAG_CAPTION);
                }

                date_ = pictureDate(metadata);
            }
        }

        public Bitmap getBitmap() {
            return bmp_;
        }

        private static Matrix rotation(Metadata metadata) {
            return rotationMatrix(orientation(metadata));
        }

        public String getCaption() {
            return caption_;
        }

        /** Date the photo was taken, formatted as dd.mm.yyyy, or "" when no EXIF date exists. */
        public String getDate() {
            return date_;
        }

        private static String pictureDate(Metadata metadata) {
            String raw = exifDateTime(metadata);
            if(raw == null) {
                return "";
            }

            // EXIF stores date and time as "yyyy:mm:dd hh:mm:ss".
            String[] parts = raw.substring(0, Math.min(10, raw.length())).split(":");
            if(parts.length < 3 || !isAllDigits(parts[0]) || !isAllDigits(parts[1]) || !isAllDigits(parts[2])) {
                return "";
            }
            return parts[2] + "." + parts[1] + "." + parts[0];
        }

        private static String exifDateTime(Metadata metadata) {
            ExifSubIFDDirectory subIfd = metadata.getDirectory(ExifSubIFDDirectory.class);
            if(subIfd != null) {
                for(int tag : new int[]{ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL,
                                        ExifSubIFDDirectory.TAG_DATETIME_DIGITIZED}) {
                    String s = subIfd.getString(tag);
                    if(s != null && !s.trim().isEmpty()) {
                        return s.trim();
                    }
                }
            }

            ExifIFD0Directory ifd0 = metadata.getDirectory(ExifIFD0Directory.class);
            if(ifd0 != null) {
                String s = ifd0.getString(ExifIFD0Directory.TAG_DATETIME);
                if(s != null && !s.trim().isEmpty()) {
                    return s.trim();
                }
            }

            return null;
        }

        private static boolean isAllDigits(String s) {
            if(s.isEmpty()) {
                return false;
            }
            for(int i = 0; i < s.length(); i++) {
                if(!Character.isDigit(s.charAt(i))) {
                    return false;
                }
            }
            return true;
        }
    }

    private static int maxTextureSize_ = getMaxTextureSize();

    private static int getMaxTextureSize() {
        // Retrieve GL_MAX_TEXTURE_SIZE (maximum allowed size of bitmap in
        // hardware-accelerated ImageView) without GLSurfaceView
        // from http://stackoverflow.com/questions/15313807/android-maximum-allowed-width-height-of-bitmap

        final int IMAGE_MAX_BITMAP_DIMENSION = 2048;

        EGL10 egl = (EGL10) EGLContext.getEGL();
        EGLDisplay display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);

        int[] version = new int[2];
        egl.eglInitialize(display, version);

        int[] totalConfigurations = new int[1];
        egl.eglGetConfigs(display, null, 0, totalConfigurations);

        EGLConfig[] configurationsList = new EGLConfig[totalConfigurations[0]];
        egl.eglGetConfigs(display, configurationsList, totalConfigurations[0], totalConfigurations);

        int[] textureWidth = new int[1];
        int[] textureHeight = new int[1];
        int maximumTextureSize = 0;

        for (int i = 0; i < totalConfigurations[0]; i++) {
            egl.eglGetConfigAttrib(display, configurationsList[i], EGL10.EGL_MAX_PBUFFER_WIDTH, textureWidth);
            egl.eglGetConfigAttrib(display, configurationsList[i], EGL10.EGL_MAX_PBUFFER_HEIGHT, textureHeight);

            int textureSize = Math.min(textureWidth[0], textureHeight[0]);

            if (maximumTextureSize < textureSize)
                maximumTextureSize = textureSize;
        }

        egl.eglTerminate(display);

        // Do not allow bitmaps larger than 5000x5000 pixels. Larger images exceed the maximum
        // bitmap size of 100 MB supported by DisplayListCanvas. See
        //  platform_frameworks_base/core/java/android/view/DisplayListCanvas.java (3d8298e1a8)
        maximumTextureSize = Math.min(maximumTextureSize, 5000);

        return Math.max(maximumTextureSize, IMAGE_MAX_BITMAP_DIMENSION);
    }

    public static int nextPowerOf2(int v) {
        v--;
        v |= v >> 1;
        v |= v >> 2;
        v |= v >> 4;
        v |= v >> 8;
        v |= v >> 16;
        v++;
        return v;
    }

    public static Bitmap safeDecode(byte[] data, int maxSize) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        int imageHeight = Math.max(options.outHeight, 1);
        int imageWidth = Math.max(options.outWidth, 1);
        int size = Math.max(imageWidth, imageHeight);
        float scale = Math.min(1.0f, (float) maxSize / size);

        options = new BitmapFactory.Options();
        options.inSampleSize = nextPowerOf2((int)Math.ceil(1.0 / scale));
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, options);
        return bmp;
    }

    /** EXIF orientation code (1-8), or 0 when there is no usable tag. */
    public static int orientation(Metadata metadata) {
        if (metadata == null) return 0;

        ExifIFD0Directory d = metadata.getDirectory(ExifIFD0Directory.class);
        if (d == null) return 0;

        try {
            return d.getInt(ExifIFD0Directory.TAG_ORIENTATION);
        } catch (MetadataException e) {
            return 0;
        }
    }

    private static Matrix rotationMatrix(int orientation) {
        Matrix m = new Matrix();
        switch(orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                m.setScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                m.setRotate(180);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                m.setScale(1, -1);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                m.setRotate(90);
                m.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                m.setRotate(90);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                m.setRotate(90);
                m.postScale(1, -1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                m.setRotate(270);
                break;
        }
        return m;
    }

    public static Bitmap rotate(Bitmap bmp, int orientation) {
        Matrix m = rotationMatrix(orientation);
        if (m.isIdentity()) return bmp;
        return Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
    }

    /** Loads a thumbnail that has no associated full image (e.g. a device icon). */
    public static Bitmap loadThumbnail(URL thumbnailUrl) {
        try {
            byte[] data = readBytes(thumbnailUrl, 4 * 1024 * 1024);
            Bitmap bmp = safeDecode(data, 256);
            if (bmp == null) return null;
            Metadata metadata = null;
            try {
                metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(data));
            } catch (Exception ignored) {
            }
            return rotate(bmp, orientation(metadata));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Loads a server-provided thumbnail. The original image's EXIF determines
     * the desired orientation, but some thumbnails are already rotated, so the
     * aspect ratio is used to avoid rotating them twice.
     */
    public static Bitmap loadThumbnail(URL thumbnailUrl, URL fullImageUrl) {
        try {
            Bitmap bmp = safeDecode(readBytes(thumbnailUrl, 4 * 1024 * 1024), 256);
            if (bmp == null) return null;

            Metadata fullMetadata = readMetadata(fullImageUrl, 128 * 1024);
            if (fullMetadata != null && orientation(fullMetadata) != 0) {
                int orientation = orientation(fullMetadata);
                if (needsThumbnailRotation(bmp, fullMetadata, orientation)) {
                    bmp = rotate(bmp, orientation);
                }
            }
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private static Metadata readMetadata(URL url, int limit) {
        try {
            // EXIF lives in the first APP1 segment. Ask the server for just that
            // prefix so loading a grid doesn't download full images.
            return ImageMetadataReader.readMetadata(
                    new ByteArrayInputStream(readBytes(url, limit, true)));
        } catch (Exception e) {
            return null;
        }
    }

    private static int imageDimension(Metadata metadata, int tag) {
        if (metadata == null) return 0;
        ExifSubIFDDirectory directory = metadata.getDirectory(ExifSubIFDDirectory.class);
        if (directory == null) return 0;
        try {
            return directory.getInt(tag);
        } catch (MetadataException e) {
            return 0;
        }
    }

    /**
     * A 90/180 degree rotation is visible in the aspect ratio. If the thumbnail
     * already matches the oriented original, it must not be rotated again.
     */
    private static boolean needsThumbnailRotation(Bitmap thumbnail, Metadata full, int orientation) {
        if (orientation == 0 || orientation == 1) return false;
        if (orientation == 2 || orientation == 3 || orientation == 4) return true;

        int width = imageDimension(full, ExifSubIFDDirectory.TAG_EXIF_IMAGE_WIDTH);
        int height = imageDimension(full, ExifSubIFDDirectory.TAG_EXIF_IMAGE_HEIGHT);
        if (width <= 0 || height <= 0) return true;

        boolean thumbnailLandscape = thumbnail.getWidth() > thumbnail.getHeight();
        boolean orientedLandscape = height > width; // 90/270 swaps the axes
        return thumbnailLandscape != orientedLandscape;
    }

    private static byte[] readBytes(URL url, int limit) throws IOException {
        return readBytes(url, limit, false);
    }

    private static byte[] readBytes(URL url, int limit, boolean range) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setDoInput(true);
            if (range) {
                connection.setRequestProperty("Range", "bytes=0-" + (limit - 1));
            }
            connection.connect();

            InputStream input = connection.getInputStream();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while (total < limit && (read = input.read(buffer, 0, Math.min(buffer.length, limit - total))) != -1) {
                output.write(buffer, 0, read);
                total += read;
            }
            input.close();
            return output.toByteArray();
        } finally {
            connection.disconnect();
        }
    }

    public static Image load(URL url) {
        HttpURLConnection connection = null;
        try {
            Bitmap bmp = null;
            connection = (HttpURLConnection) url.openConnection();
            connection.setDoInput(true);
            connection.connect();
            InputStream input = connection.getInputStream();

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();

            int nRead;
            byte[] tmp = new byte[2097152];
            while ((nRead = input.read(tmp, 0, tmp.length)) != -1) {
                buffer.write(tmp, 0, nRead);
            }
            connection.disconnect();

            byte[] data = buffer.toByteArray();
            BufferedInputStream bis = new BufferedInputStream(new ByteArrayInputStream(data));

            Metadata metadata = null;
            try {
                 metadata = ImageMetadataReader.readMetadata(bis);
            } catch(ImageProcessingException e) {
            }

            return new Image(safeDecode(data, maxTextureSize_), metadata);
        } catch (Exception e) {
            return null;
        } finally {
            if(connection != null) {
                connection.disconnect();
            }
        }
    }

    public static Image loadExifThumbnail(URL url) {
        HttpURLConnection connection = null;
        try {
            Bitmap bmp = null;
            connection = (HttpURLConnection) url.openConnection();
            connection.setDoInput(true);
            connection.connect();
            InputStream input = connection.getInputStream();

            Metadata metadata = ImageMetadataReader.readMetadata(input);

            ExifThumbnailDirectory d = metadata.getDirectory(ExifThumbnailDirectory.class);
            if(d == null) {
                return null;
            }
            if(!d.hasThumbnailData()) {
                return null;
            }

            byte[] data = d.getThumbnailData();
            bmp = safeDecode(data, 256);

            if(bmp == null) {
                return null;
            }

            // Some cameras embed an already-rotated thumbnail. Rotate only when
            // it does not match the oriented original's aspect ratio.
            int orientation = orientation(metadata);
            if (needsThumbnailRotation(bmp, metadata, orientation)) {
                bmp = rotate(bmp, orientation);
            }
            return new Image(bmp, null);
        } catch (Exception e) {
            return null;
        } finally {
            if(connection != null) {
                connection.disconnect();
            }
        }
    }
}
