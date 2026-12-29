package app.adskip;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Кладёт готовый файл в галерею телефона, в альбом TikTok. */
final class Gallery {
    static final String ACCESS = Manifest.permission.WRITE_EXTERNAL_STORAGE;
    private static final String ALBUM = "TikTok";

    private Gallery() {}

    /** До Android 10 писать в общую память можно только с разрешения человека. Дальше галерея принимает файлы от любого приложения. */
    static boolean locked(Context c) {
        return Build.VERSION.SDK_INT < 29 && c.checkSelfPermission(ACCESS) != PackageManager.PERMISSION_GRANTED;
    }

    /** Переписывает фотографию в JPEG: WebP и HEIC, в которых их отдаёт TikTok, понимают не все приложения. Ответ: получилось. */
    static boolean jpeg(File photo) throws IOException {
        Bitmap picture = BitmapFactory.decodeFile(photo.getPath());
        if (picture == null) return false;
        try (OutputStream out = new FileOutputStream(photo)) {
            return picture.compress(Bitmap.CompressFormat.JPEG, 95, out);
        } finally {
            picture.recycle();
        }
    }

    /** Ответ: адрес файла в галерее. null: файл на месте, но галерея его ещё не заметила. */
    static Uri put(Context c, File from, String name, String mime) throws IOException, InterruptedException {
        return Build.VERSION.SDK_INT < 29 ? old(c, from, name, mime) : fresh(c, from, name, mime);
    }

    private static Uri fresh(Context c, File from, String name, String mime) throws IOException {
        ContentResolver gallery = c.getContentResolver();
        ContentValues about = new ContentValues();
        about.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        about.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        about.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/" + ALBUM);
        // Пока файл не записан целиком, его никто не видит.
        about.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = gallery.insert(mime.startsWith("video/") ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), about);
        if (uri == null) throw new IOException("галерея не приняла файл");
        boolean done = false;
        try {
            try (OutputStream out = gallery.openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("галерея не открыла файл");
                copy(from, out);
            }
            about.clear();
            about.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (gallery.update(uri, about, null, null) != 1) throw new IOException("галерея не показала файл");
            done = true;
            return uri;
        } finally {
            if (!done) gallery.delete(uri, null, null);
        }
    }

    private static Uri old(Context c, File from, String name, String mime) throws IOException, InterruptedException {
        File album = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), ALBUM), to = new File(album, name);
        if (!album.isDirectory() && !album.mkdirs()) throw new IOException("альбом не создан");
        boolean done = false;
        try (OutputStream out = new FileOutputStream(to)) {
            copy(from, out);
            done = true;
        } finally {
            if (!done && !to.delete()) Log.say("недописанный файл не удалился");
        }
        Uri[] found = new Uri[1];
        CountDownLatch seen = new CountDownLatch(1);
        MediaScannerConnection.scanFile(c, new String[]{to.getPath()}, new String[]{mime}, (path, uri) -> {
            found[0] = uri;
            seen.countDown();
        });
        return seen.await(5, TimeUnit.SECONDS) ? found[0] : null;
    }

    private static void copy(File from, OutputStream out) throws IOException {
        byte[] part = new byte[1 << 16];
        try (InputStream in = new FileInputStream(from)) {
            for (int n; (n = in.read(part)) > 0; ) out.write(part, 0, n);
        }
    }
}
