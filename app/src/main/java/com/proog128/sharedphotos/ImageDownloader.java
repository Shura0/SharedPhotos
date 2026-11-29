package com.proog128.sharedphotos;

import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Saves a full-size picture from the DLNA server into the device gallery. */
public final class ImageDownloader {
    private static final String GALLERY_FOLDER = "SharedPhotos";
    private static final int BUFFER_SIZE = 64 * 1024;

    private ImageDownloader() {
    }

    public static Uri download(Context context, String sourceUrl, String name) throws IOException {
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            connection = (HttpURLConnection) new URL(sourceUrl).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setDoInput(true);
            connection.connect();
            input = connection.getInputStream();

            String fileName = sanitizeName(name);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Scoped storage: MediaStore owns the file, no storage permission needed.
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + File.separator + GALLERY_FOLDER);
                values.put(MediaStore.Images.Media.IS_PENDING, 1);

                Uri uri = context.getContentResolver()
                        .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    throw new IOException("Could not create a gallery entry");
                }

                try {
                    OutputStream output = context.getContentResolver().openOutputStream(uri);
                    if (output == null) {
                        throw new IOException("Could not open the gallery entry for writing");
                    }
                    try {
                        copy(input, output);
                    } finally {
                        output.close();
                    }
                } catch (IOException e) {
                    context.getContentResolver().delete(uri, null, null);
                    throw e;
                }

                ContentValues published = new ContentValues();
                published.put(MediaStore.Images.Media.IS_PENDING, 0);
                context.getContentResolver().update(uri, published, null, null);
                return uri;
            } else {
                // Legacy devices need WRITE_EXTERNAL_STORAGE (checked by the caller).
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_PICTURES), GALLERY_FOLDER);
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IOException("Could not create " + dir);
                }

                File file = new File(dir, fileName);
                OutputStream output = new FileOutputStream(file);
                try {
                    copy(input, output);
                } finally {
                    output.close();
                }

                MediaScannerConnection.scanFile(context,
                        new String[]{file.getAbsolutePath()},
                        new String[]{"image/jpeg"}, null);
                return Uri.fromFile(file);
            }
        } finally {
            if (input != null) {
                input.close();
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
    }

    private static String sanitizeName(String name) {
        String result = name == null ? "" : name.trim();
        if (result.isEmpty()) {
            result = "image";
        }
        result = result.replaceAll("[\\\\/:*?\"<>|]", "_");
        String lower = result.toLowerCase();
        if (!lower.endsWith(".jpg") && !lower.endsWith(".jpeg")) {
            result += ".jpg";
        }
        return result;
    }
}
