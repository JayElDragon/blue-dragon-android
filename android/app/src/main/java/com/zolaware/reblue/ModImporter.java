package com.zolaware.reblue;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;

final class ModImporter {
  private static final long MAX_ARCHIVE_BYTES = 512L * 1024 * 1024;

  private static native boolean nativeImport(String root, String zip, String name);

  static void importZip(Context context, Uri uri, String root) throws IOException {
    String name = "Imported mod";
    try (Cursor cursor = context.getContentResolver().query(uri,
        new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
        name = cursor.getString(0).replaceFirst("(?i)[.]zip$", "")
            .replaceAll("[^A-Za-z0-9 _-]", "_").trim();
      }
    }
    if (name.isEmpty()) name = "Imported mod";
    if (name.length() > 80) name = name.substring(0, 80).trim();
    File zip = File.createTempFile("mod-", ".zip", context.getCacheDir());
    try {
      try (InputStream in = context.getContentResolver().openInputStream(uri);
           OutputStream out = Files.newOutputStream(zip.toPath())) {
        if (in == null) throw new IOException("Cannot read the selected file.");
        byte[] buffer = new byte[65536];
        long total = 0;
        for (int read; (read = in.read(buffer)) != -1;) {
          total += read;
          if (total > MAX_ARCHIVE_BYTES) throw new IOException("The ZIP exceeds 512 MB.");
          out.write(buffer, 0, read);
        }
      }
      System.loadLibrary("c++_shared");
      System.loadLibrary("rexruntime");
      System.loadLibrary("reblue");
      if (!nativeImport(root, zip.getAbsolutePath(), name))
        throw new IOException("Choose a valid mod ZIP with mod.toml. The mod may already be installed.");
    } finally {
      Files.deleteIfExists(zip.toPath());
    }
  }
}
