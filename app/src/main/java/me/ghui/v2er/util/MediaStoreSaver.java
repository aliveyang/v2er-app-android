package me.ghui.v2er.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Saves images to the system gallery. API 29+ uses scoped MediaStore storage,
 * so the file survives uninstall and needs no storage permission.
 */
public final class MediaStoreSaver {
    private MediaStoreSaver() {
    }

    public static String save(Context context, File source, String type) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return FileUtils.saveImg(source, type);
        }
        ContentResolver resolver = context.getContentResolver();
        String extension = (Check.isEmpty(type) ? "jpg" : type).toLowerCase(Locale.US);
        String displayName = "v2er_" + System.currentTimeMillis() + "." + extension;
        String mimeExtension = "jpg".equals(extension) ? "jpeg" : extension;
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/" + mimeExtension);
        values.put(MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/V2er");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return null;
        try (InputStream input = new FileInputStream(source);
             OutputStream output = resolver.openOutputStream(uri)) {
            if (output == null) throw new IllegalStateException("Cannot open output stream");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(uri, values, null, null);
            return uri.toString();
        } catch (Exception e) {
            resolver.delete(uri, null, null);
            return null;
        }
    }
}
