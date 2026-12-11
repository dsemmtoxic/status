package com.toxic.status;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;

public final class StatusRepository {
  private final Context context;
  private final ContentResolver resolver;
  private final SharedPreferences prefs;
  private final SavedDb db;
  private static final String[] DOC_COLUMNS = {
    DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    DocumentsContract.Document.COLUMN_SIZE
  };

  StatusRepository(Context context) {
    this.context = context;
    resolver = context.getContentResolver();
    prefs = context.getSharedPreferences("storage", Context.MODE_PRIVATE);
    db = new SavedDb(context);
  }

  public Uri tree(int source) {
    Uri chosen = storedTree(source);
    Uri other = storedTree(1 - source);
    if (WhatsAppFolders.isSharedRoot(other) && !hasReadGrant(chosen) && hasReadGrant(other)) {
      return other;
    }
    return chosen;
  }

  private Uri storedTree(int source) {
    String value = prefs.getString("tree" + source, null);
    return value == null ? null : Uri.parse(value);
  }

  public boolean connected(int source) {
    return hasReadGrant(tree(source));
  }

  private boolean hasReadGrant(Uri uri) {
    if (uri == null) return false;
    for (UriPermission p : resolver.getPersistedUriPermissions())
      if (p.getUri().equals(uri) && p.isReadPermission()) return true;
    return false;
  }

  public void connect(int source, Uri tree) throws IOException {
    WhatsAppFolders.Discovery folders = new WhatsAppFolders(resolver, source).discover(tree);
    if (!folders.recognized()) {
      throw new IOException(AppLanguages.text(context, R.string.error_wrong_folder));
    }
    Uri previous = storedTree(source);
    Uri other = storedTree(1 - source);
    SharedPreferences.Editor edit = prefs.edit().putString("tree" + source, tree.toString());
    if (!hasReadGrant(other)) {
      Uri shared = WhatsAppFolders.isSharedRoot(tree) ? tree : previous;
      if (WhatsAppFolders.isSharedRoot(shared) && hasReadGrant(shared)) {
        edit.putString("tree" + (1 - source), shared.toString());
      }
    }
    edit.apply();
    if (previous != null && !previous.equals(tree) && !previous.equals(storedTree(1 - source))) {
      try {
        resolver.releasePersistableUriPermission(
            previous, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
      } catch (SecurityException ignored) {
        // A moved or deleted folder may already have lost the previous permission.
      }
    }
  }

  public List<MediaItem> statuses(int source) throws Exception {
    ArrayList<MediaItem> items = new ArrayList<>();
    Uri tree = tree(source);
    if (tree == null) return items;
    if (!hasReadGrant(tree)) throw new SecurityException("WhatsApp folder permission was revoked");

    WhatsAppFolders.Discovery folders = new WhatsAppFolders(resolver, source).discover(tree);
    if (!folders.recognized()) throw new IOException("The granted WhatsApp folder is unavailable");
    Set<String> seen = new HashSet<>();
    Exception failure = null;
    int directoriesRead = 0;
    for (Uri directory : folders.directories()) {
      try (Cursor c =
          resolver.query(WhatsAppFolders.childrenUri(directory), DOC_COLUMNS, null, null, null)) {
        if (c == null) throw new IOException("Could not read the status directory");
        while (c.moveToNext()) {
          String id = c.getString(0), name = c.getString(1), type = c.getString(2);
          if (id == null
              || name == null
              || name.trim().isEmpty()
              || name.startsWith(".")
              || DocumentsContract.Document.MIME_TYPE_DIR.equals(type)) continue;
          String mime = normalizedMime(type, name);
          if (mime == null || !seen.add(id)) continue;

          Uri uri = DocumentsContract.buildDocumentUriUsingTree(directory, id);
          long modified = c.getLong(3), size = c.isNull(4) ? -1 : c.getLong(4);
          if (size == 0) {
            // Some document providers report zero while the actual file size is unknown.
            try (ParcelFileDescriptor file = resolver.openFileDescriptor(uri, "r")) {
              if (file == null || file.getStatSize() == 0) continue;
              size = file.getStatSize();
            } catch (IOException | SecurityException | IllegalArgumentException e) {
              continue;
            }
          }
          String key = fingerprint(source + "|" + name + "|" + modified + "|" + size);
          items.add(new MediaItem(uri, name, mime, modified, size, key, false));
        }
        directoriesRead++;
      } catch (IOException | SecurityException | IllegalArgumentException e) {
        failure = e;
      }
    }
    if (directoriesRead == 0 && failure != null) throw failure;
    items.sort(
        Comparator.comparingLong((MediaItem i) -> i.modified)
            .reversed()
            .thenComparing(i -> i.name)
            .thenComparing(i -> i.uri.toString()));
    return items;
  }

  static String normalizedMime(String mime, String name) {
    String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".tmp") || lower.endsWith(".partial") || lower.endsWith(".pending")) {
      return null;
    }
    int dot = lower.lastIndexOf('.');
    if (dot >= 0) {
      String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(lower.substring(dot + 1));
      if (isMediaMime(type)) return type;
    }
    mime = mime == null ? null : mime.toLowerCase(Locale.ROOT);
    return isMediaMime(mime) ? mime : null;
  }

  private static boolean isMediaMime(String type) {
    return type != null && (type.startsWith("image/") || type.startsWith("video/"));
  }

  private static String fingerprint(String value) throws Exception {
    byte[] digest =
        MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    StringBuilder result = new StringBuilder();
    for (int i = 0; i < 12; i++) result.append(String.format(Locale.ROOT, "%02x", digest[i]));
    return result.toString();
  }

  private enum SavedState {
    AVAILABLE,
    TRASHED,
    MISSING,
    UNAVAILABLE
  }

  private record SavedCopy(MediaItem item, SavedState state) {}

  record RemovalResult(int removed, List<Uri> needsConsent) {}

  RemovalResult removeSavedBatch(List<MediaItem> requested) {
    int removed = 0;
    List<Uri> needsConsent = new ArrayList<>();
    for (MediaItem item : requested) {
      boolean useTrash = supportsTrash(item);
      try {
        if (useTrash && Build.VERSION.SDK_INT >= 30) trashSaved(item);
        else deleteSaved(item);
        removed++;
      } catch (SecurityException error) {
        if (useTrash) needsConsent.add(item.uri);
      } catch (Exception error) {
        // A missing or inaccessible copy should not interrupt the other removals.
      }
    }
    return new RemovalResult(removed, needsConsent);
  }

  public synchronized List<MediaItem> saved() {
    List<MediaItem> items = new ArrayList<>();
    for (MediaItem record : savedRecords(null, null)) {
      SavedCopy copy = resolveSavedCopy(record);
      if (copy.state() == SavedState.AVAILABLE) items.add(copy.item());
    }
    return items;
  }

  public Set<String> savedKeys() {
    Set<String> keys = new HashSet<>();
    for (MediaItem item : saved()) keys.add(item.key);
    return keys;
  }

  private List<MediaItem> savedRecords(String selection, String[] args) {
    List<MediaItem> records = new ArrayList<>();
    try (Cursor c =
        db.getReadableDatabase()
            .query("saved", null, selection, args, null, null, "saved_at DESC")) {
      while (c.moveToNext()) {
        records.add(
            new MediaItem(
                Uri.parse(c.getString(c.getColumnIndexOrThrow("uri"))),
                c.getString(c.getColumnIndexOrThrow("name")),
                c.getString(c.getColumnIndexOrThrow("mime")),
                c.getLong(c.getColumnIndexOrThrow("saved_at")),
                c.getLong(c.getColumnIndexOrThrow("size")),
                c.getString(c.getColumnIndexOrThrow("source_key")),
                true,
                c.getLong(c.getColumnIndexOrThrow("media_timestamp"))));
      }
    }
    return records;
  }

  private SavedCopy resolveSavedCopy(MediaItem record) {
    SavedState state = savedState(record.uri);
    if (state == SavedState.MISSING && Build.VERSION.SDK_INT >= 29 && inMediaStore(record.uri)) {
      Uri restored = findRestoredUri(record);
      if (restored != null && savedState(restored) == SavedState.AVAILABLE) {
        ContentValues values = new ContentValues();
        values.put("uri", restored.toString());
        db.getWritableDatabase().update("saved", values, "source_key=?", new String[] {record.key});
        return new SavedCopy(
            new MediaItem(
                restored,
                record.name,
                record.mime,
                record.modified,
                record.size,
                record.key,
                true,
                record.mediaTimestamp),
            SavedState.AVAILABLE);
      }
    }
    // Keep the record even without a visible copy so a gallery restore can bring it back.
    return new SavedCopy(record, state);
  }

  private SavedState savedState(Uri uri) {
    if (Build.VERSION.SDK_INT >= 29 && inMediaStore(uri)) {
      boolean hasTrash = Build.VERSION.SDK_INT >= 30;
      Bundle args = new Bundle();
      if (hasTrash) {
        args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
        args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE);
      }
      String[] columns =
          hasTrash
              ? new String[] {
                MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.IS_TRASHED
              }
              : new String[] {
                MediaStore.MediaColumns.IS_PENDING,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH
              };
      try (Cursor c = resolver.query(uri, columns, args, null)) {
        if (c == null) return SavedState.UNAVAILABLE;
        if (!c.moveToFirst()) return SavedState.MISSING;
        if (hasTrash && c.getInt(3) != 0) return SavedState.TRASHED;
        String name = c.getString(1), path = c.getString(2);
        if (c.getInt(0) != 0
            || (name != null && name.startsWith("."))
            || (path != null && (path.startsWith(".") || path.contains("/.")))) {
          return SavedState.UNAVAILABLE;
        }
      } catch (RuntimeException e) {
        return SavedState.UNAVAILABLE;
      }
    }
    return exists(uri) ? SavedState.AVAILABLE : SavedState.MISSING;
  }

  private static boolean inMediaStore(Uri uri) {
    return MediaStore.AUTHORITY.equals(uri.getAuthority());
  }

  static boolean supportsTrash(MediaItem item) {
    return Build.VERSION.SDK_INT >= 30 && item.saved && inMediaStore(item.uri);
  }

  @androidx.annotation.RequiresApi(29)
  private Uri findRestoredUri(MediaItem record) {
    // Some galleries reinsert a restored file under a new MediaStore ID.
    Uri collection = mediaCollection(record.video);
    String directory = savedDirectory(record.video);
    String selection =
        MediaStore.MediaColumns.DISPLAY_NAME
            + "=? AND ("
            + MediaStore.MediaColumns.RELATIVE_PATH
            + "=? OR "
            + MediaStore.MediaColumns.RELATIVE_PATH
            + "=?)";
    try (Cursor c =
        resolver.query(
            collection,
            new String[] {MediaStore.MediaColumns._ID},
            selection,
            new String[] {record.name, directory + "/", directory},
            null)) {
      return c != null && c.moveToFirst()
          ? ContentUris.withAppendedId(collection, c.getLong(0))
          : null;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static String savedDirectory(boolean video) {
    return (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES)
        + "/Whats Saver Status";
  }

  @androidx.annotation.RequiresApi(29)
  private static Uri mediaCollection(boolean video) {
    return video
        ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
  }

  @androidx.annotation.RequiresApi(30)
  synchronized void trashSaved(MediaItem item) throws IOException {
    if (!supportsTrash(item) || !indexedCopy(item)) {
      throw new IOException(AppLanguages.text(context, R.string.error_delete));
    }
    if (!setTrashed(item.uri, true) && savedState(item.uri) != SavedState.TRASHED) {
      throw new IOException(AppLanguages.text(context, R.string.error_delete));
    }
  }

  private boolean indexedCopy(MediaItem item) {
    return item.saved && !savedRecords("source_key=? AND uri=?",
        new String[] {item.key, item.uri.toString()}).isEmpty();
  }

  @androidx.annotation.RequiresApi(30)
  private boolean setTrashed(Uri uri, boolean trashed) {
    ContentValues values = new ContentValues();
    values.put(MediaStore.MediaColumns.IS_TRASHED, trashed ? 1 : 0);
    Bundle args = new Bundle();
    args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
    return resolver.update(uri, values, args) > 0;
  }

  private boolean exists(Uri uri) {
    try (ParcelFileDescriptor fd = resolver.openFileDescriptor(uri, "r")) {
      return fd != null;
    } catch (Exception e) {
      return false;
    }
  }

  public synchronized MediaItem save(MediaItem item) throws Exception {
    if (item.saved) return item;
    List<MediaItem> records = savedRecords("source_key=?", new String[] {item.key});
    if (!records.isEmpty()) {
      SavedCopy previous = resolveSavedCopy(records.get(0));
      if (previous.state() == SavedState.AVAILABLE) return previous.item();
      if (Build.VERSION.SDK_INT >= 30 && previous.state() == SavedState.TRASHED) {
        if (!setTrashed(previous.item().uri, false)) {
          throw new IOException(AppLanguages.text(context, R.string.error_save_complete));
        }
        return previous.item();
      }
      if (previous.state() == SavedState.UNAVAILABLE) {
        throw new IOException(AppLanguages.text(context, R.string.error_file_unavailable));
      }
    }
    String extension = extension(item.mime);
    String name =
        "WhatsSaver_" + System.currentTimeMillis() + "_" + item.key.substring(0, 8) + extension;
    Uri destination = null;
    File legacy = null;
    try {
      if (Build.VERSION.SDK_INT >= 29) {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, item.mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, savedDirectory(item.video));
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        destination = resolver.insert(mediaCollection(item.video), values);
        if (destination == null)
          throw new IOException(AppLanguages.text(context, R.string.error_create_file));
      } else {
        File directory =
            new File(
                Environment.getExternalStoragePublicDirectory(
                    item.video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES),
                "Whats Saver Status");
        if (!directory.isDirectory() && !directory.mkdirs())
          throw new IOException(AppLanguages.text(context, R.string.error_save_folder));
        legacy = new File(directory, name);
        destination =
            FileProvider.getUriForFile(context, context.getPackageName() + ".files", legacy);
      }
      long written;
      try (InputStream input = resolver.openInputStream(item.uri);
          OutputStream output =
              legacy == null
                  ? resolver.openOutputStream(destination, "w")
                  : new FileOutputStream(legacy)) {
        if (input == null || output == null)
          throw new IOException(AppLanguages.text(context, R.string.error_file_unavailable));
        written = copy(input, output);
      }
      if (written <= 0 || (item.size > 0 && written != item.size))
        throw new IOException(AppLanguages.text(context, R.string.error_file_changed));
      if (Build.VERSION.SDK_INT >= 29) {
        ContentValues ready = new ContentValues();
        ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
        if (resolver.update(destination, ready, null, null) == 0)
          throw new IOException(AppLanguages.text(context, R.string.error_save_complete));
      }
      long now = System.currentTimeMillis();
      ContentValues record = new ContentValues();
      record.put("source_key", item.key);
      record.put("uri", destination.toString());
      record.put("name", name);
      record.put("mime", item.mime);
      record.put("saved_at", now);
      record.put("media_timestamp", item.mediaTimestamp);
      record.put("size", written);
      long row =
          db.getWritableDatabase()
              .insertWithOnConflict("saved", null, record, SQLiteDatabase.CONFLICT_REPLACE);
      if (row < 0) throw new IOException(AppLanguages.text(context, R.string.error_save_complete));
      if (legacy != null)
        MediaScannerConnection.scanFile(
            context, new String[] {legacy.getAbsolutePath()}, new String[] {item.mime}, null);
      return new MediaItem(
          destination, name, item.mime, now, written, item.key, true, item.mediaTimestamp);
    } catch (Exception e) {
      if (legacy != null) legacy.delete();
      else if (destination != null)
        try {
          resolver.delete(destination, null, null);
        } catch (Exception ignored) {
        }
      throw e;
    }
  }

  static long copy(InputStream in, OutputStream out) throws IOException {
    byte[] bytes = new byte[65536];
    long count = 0;
    int n;
    while ((n = in.read(bytes)) != -1) {
      out.write(bytes, 0, n);
      count += n;
    }
    out.flush();
    return count;
  }

  public synchronized void deleteSaved(MediaItem item) throws IOException {
    if (!indexedCopy(item)) throw new IOException(AppLanguages.text(context, R.string.error_delete));
    try {
      int removed = resolver.delete(item.uri, null, null);
      if (removed == 0 && exists(item.uri))
        throw new IOException(AppLanguages.text(context, R.string.error_delete));
      db.getWritableDatabase().delete("saved", "source_key=?", new String[] {item.key});
    } catch (SecurityException e) {
      throw new IOException(AppLanguages.text(context, R.string.error_delete), e);
    }
  }

  public Uri shareUri(MediaItem item) throws Exception {
    if (item.saved) return item.uri;
    File directory = new File(context.getCacheDir(), "shared");
    if (!directory.isDirectory() && !directory.mkdirs())
      throw new IOException(AppLanguages.text(context, R.string.error_share));
    File file = new File(directory, item.key + extension(item.mime));
    if (!file.isFile() || file.length() == 0) {
      File temporary = new File(directory, item.key + ".partial");
      try (InputStream input = resolver.openInputStream(item.uri);
          OutputStream output = new FileOutputStream(temporary)) {
        if (input == null) throw new FileNotFoundException();
        long n = copy(input, output);
        if (n == 0 || (item.size > 0 && n != item.size))
          throw new IOException(AppLanguages.text(context, R.string.error_file_unavailable));
      } catch (Exception e) {
        temporary.delete();
        throw e;
      }
      if (!temporary.renameTo(file)) {
        temporary.delete();
        throw new IOException(AppLanguages.text(context, R.string.error_prepare_file));
      }
    }
    return FileProvider.getUriForFile(context, context.getPackageName() + ".files", file);
  }

  static String extension(String mime) {
    String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
    return extension == null ? mime.startsWith("video/") ? ".mp4" : ".jpg" : "." + extension;
  }

  public String writeSession(List<MediaItem> items) throws Exception {
    File directory = new File(context.getCacheDir(), "sessions");
    if (!directory.isDirectory() && !directory.mkdirs())
      throw new IOException(AppLanguages.text(context, R.string.error_open_file));
    String id = UUID.randomUUID().toString();
    JSONArray array = new JSONArray();
    for (MediaItem item : items) array.put(item.json());
    try (FileOutputStream output = new FileOutputStream(new File(directory, id + ".json"))) {
      output.write(array.toString().getBytes(StandardCharsets.UTF_8));
    }
    return id;
  }

  public List<MediaItem> readSession(String id) throws Exception {
    if (id == null || !id.matches("[a-f0-9\\-]{36}"))
      throw new IOException(AppLanguages.text(context, R.string.error_session));
    File file = new File(new File(context.getCacheDir(), "sessions"), id + ".json");
    byte[] bytes;
    try (InputStream input = new java.io.FileInputStream(file);
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
      copy(input, output);
      bytes = output.toByteArray();
    }
    JSONArray array = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
    ArrayList<MediaItem> items = new ArrayList<>();
    for (int i = 0; i < array.length(); i++) items.add(MediaItem.fromJson(array.getJSONObject(i)));
    return items;
  }

  void cleanTemporaryFiles() {
    long cutoff = System.currentTimeMillis() - 86400000L;
    for (String name : new String[] {"sessions", "shared"}) {
      File[] files = new File(context.getCacheDir(), name).listFiles();
      if (files != null) for (File file : files) if (file.lastModified() < cutoff) file.delete();
    }
  }

  private static final class SavedDb extends SQLiteOpenHelper {
    SavedDb(Context context) {
      super(context, "saved.db", null, 2);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
      db.execSQL(
          "CREATE TABLE saved (source_key TEXT PRIMARY KEY, uri TEXT NOT NULL, name TEXT NOT NULL,"
              + " mime TEXT NOT NULL, saved_at INTEGER NOT NULL, size INTEGER NOT NULL,"
              + " media_timestamp INTEGER NOT NULL DEFAULT 0)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
      if (oldVersion < 2) {
        db.execSQL("ALTER TABLE saved ADD COLUMN media_timestamp INTEGER NOT NULL DEFAULT 0");
      }
    }
  }
}
