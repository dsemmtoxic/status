package com.toxic.status;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Finds status directories inside the tree that Android granted to this app. */
final class WhatsAppFolders {
  private static final String STORAGE = "com.android.externalstorage.documents";
  private static final String ANDROID_MEDIA = "android/media/";
  private static final String STATUSES = ".Statuses";
  private static final String[] DIRECTORY_COLUMNS = {
    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    DocumentsContract.Document.COLUMN_MIME_TYPE
  };

  private enum Scope {
    VOLUME,
    ANDROID,
    SHARED_MEDIA,
    PACKAGE,
    APP,
    ACCOUNTS,
    ACCOUNT,
    MEDIA,
    STATUSES,
    UNKNOWN
  }

  record Discovery(boolean recognized, List<Uri> directories) {}

  private final ContentResolver resolver;
  private final String packageName;
  private final String appName;
  private final Map<Uri, Map<String, Uri>> children = new HashMap<>();
  private final Set<Uri> matches = new LinkedHashSet<>();
  private Exception failure;

  WhatsAppFolders(ContentResolver resolver, int source) {
    this.resolver = resolver;
    packageName = packageName(source);
    appName = source == 0 ? "WhatsApp" : "WhatsApp Business";
  }

  private static String packageName(int source) {
    return source == 0 ? "com.whatsapp" : "com.whatsapp.w4b";
  }

  static Uri initialFolder(int source) {
    String appDirectory = source == 0 ? "WhatsApp" : "WhatsApp Business";
    String path =
        Build.VERSION.SDK_INT >= 30
            ? "Android/media/" + packageName(source) + "/" + appDirectory
            : appDirectory;
    return DocumentsContract.buildDocumentUri(STORAGE, "primary:" + path);
  }

  static Uri childrenUri(Uri directory) {
    return DocumentsContract.buildChildDocumentsUriUsingTree(
        directory, DocumentsContract.getDocumentId(directory));
  }

  static boolean isSharedRoot(Uri tree) {
    if (tree == null || !isExternalStorage(tree) || !DocumentsContract.isTreeUri(tree)) return false;
    String path = storagePath(DocumentsContract.getTreeDocumentId(tree));
    return "".equals(path) || "android".equals(path) || "android/media".equals(path);
  }

  private static boolean isExternalStorage(Uri uri) {
    return STORAGE.equals(uri.getHost());
  }

  private static String lower(String name) {
    return name.toLowerCase(Locale.ROOT);
  }

  private static String storagePath(String id) {
    int separator = id.indexOf(':');
    return separator < 0 ? null : lower(id.substring(separator + 1)).replaceAll("^/+|/+$", "");
  }

  Discovery discover(Uri tree) throws IOException {
    if (!DocumentsContract.isTreeUri(tree)) return new Discovery(false, Collections.emptyList());
    String id = DocumentsContract.getTreeDocumentId(tree);
    Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, id);
    boolean external = isExternalStorage(tree);
    Scope scope = external ? storageScope(id) : providerScope(directoryName(root));
    boolean recognized =
        switch (scope) {
          case APP, PACKAGE, ACCOUNT, ACCOUNTS, STATUSES -> true;
          case MEDIA -> external;
          default -> false;
        };
    switch (scope) {
      case VOLUME -> {
        Uri android = child(root, "Android");
        Uri sharedMedia = child(android, "media");
        Uri app = child(root, appName);
        Uri modern = child(sharedMedia, packageName);
        scanApp(app);
        scanPackage(modern);
        recognized = external || app != null || modern != null;
      }
      case ANDROID, SHARED_MEDIA -> {
        Uri media = scope == Scope.ANDROID ? child(root, "media") : root;
        Uri modern = child(media, packageName);
        scanPackage(modern);
        recognized = external || modern != null;
      }
      case PACKAGE -> scanPackage(root);
      case APP, ACCOUNT -> scanApp(root);
      case ACCOUNTS -> scanAccounts(root);
      case MEDIA -> {
        if (external) scanMedia(root);
        else {
          Uri modern = child(root, packageName);
          if (modern == null) scanMedia(root);
          else scanPackage(modern);
          recognized = modern != null || !matches.isEmpty();
        }
      }
      case STATUSES -> {
        directoryName(root);
        matches.add(root);
      }
      case UNKNOWN -> {}
    }
    if (matches.isEmpty() && failure != null) {
      if (failure instanceof SecurityException denied) throw denied;
      throw new IOException("Could not list the granted folders", failure);
    }
    return new Discovery(recognized, new ArrayList<>(matches));
  }

  private Scope storageScope(String id) {
    String path = storagePath(id);
    if (path == null) return Scope.UNKNOWN;
    if (path.isEmpty()) return Scope.VOLUME;
    if (path.equals("android")) return Scope.ANDROID;
    if (path.equals("android/media")) return Scope.SHARED_MEDIA;
    String prefix = ANDROID_MEDIA + packageName;
    String legacy = lower(appName);
    if (path.equals(prefix)) return Scope.PACKAGE;
    if (path.startsWith(prefix + "/")) {
      String relative = path.substring(prefix.length() + 1);
      if (relative.equals(legacy) || relative.equals("whatsapp")) return Scope.APP;
      if (relative.startsWith(legacy + "/")) relative = relative.substring(legacy.length() + 1);
      else if (relative.startsWith("whatsapp/"))
        relative = relative.substring("whatsapp/".length());
      return descendantScope(relative);
    }
    if (path.equals(legacy)) return Scope.APP;
    if (path.startsWith(legacy + "/")) return descendantScope(path.substring(legacy.length() + 1));
    return Scope.UNKNOWN;
  }

  private Scope descendantScope(String relative) {
    if (relative.equals("media/accounts") || relative.startsWith("media/accounts/")) {
      relative = relative.substring("media/".length());
    }
    if (relative.equals("accounts")) return Scope.ACCOUNTS;
    if (relative.startsWith("accounts/")) {
      int suffix = relative.indexOf('/', "accounts/".length());
      if (suffix < 0) return Scope.ACCOUNT;
      relative = relative.substring(suffix + 1);
    }
    return switch (relative) {
      case "media" -> Scope.MEDIA;
      case ".statuses", "media/.statuses" -> Scope.STATUSES;
      default -> Scope.UNKNOWN;
    };
  }

  private Scope providerScope(String name) {
    if (name.equals(lower(appName))) return Scope.APP;
    if (name.equals(packageName)) return Scope.PACKAGE;
    return switch (name) {
      case "android" -> Scope.ANDROID;
      case "media" -> Scope.MEDIA;
      case ".statuses" -> Scope.STATUSES;
      default -> Scope.UNKNOWN;
    };
  }

  private String directoryName(Uri uri) throws IOException {
    try (Cursor cursor = resolver.query(uri, DIRECTORY_COLUMNS, null, null, null)) {
      if (cursor != null
          && cursor.moveToFirst()
          && DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))
          && cursor.getString(1) != null) {
        return lower(cursor.getString(1));
      }
    }
    throw new IOException("Status directory is unavailable");
  }

  private Map<String, Uri> directories(Uri parent) {
    if (parent == null) return Collections.emptyMap();
    if (children.containsKey(parent)) return children.get(parent);
    Map<String, Uri> result = new LinkedHashMap<>();
    try (Cursor cursor = resolver.query(childrenUri(parent), DIRECTORY_COLUMNS, null, null, null)) {
      if (cursor == null) throw new IOException("Folder listing unavailable");
      while (cursor.moveToNext()) {
        String id = cursor.getString(0), name = cursor.getString(1);
        if (id != null
            && name != null
            && DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
          result.put(
              lower(name),
              DocumentsContract.buildDocumentUriUsingTree(parent, id));
        }
      }
    } catch (IOException | SecurityException | IllegalArgumentException e) {
      if (failure == null || e instanceof SecurityException) failure = e;
    }
    children.put(parent, result);
    return result;
  }

  private Uri child(Uri parent, String name) {
    if (parent == null) return null;
    String key = lower(name);
    Map<String, Uri> listed = children.get(parent);
    if (listed != null && listed.containsKey(key)) return listed.get(key);
    if (isExternalStorage(parent)) {
      // Keep the original tree ID. Android still validates the grant for each known descendant.
      String id = DocumentsContract.getDocumentId(parent);
      String separator = id.endsWith(":") || id.endsWith("/") ? "" : "/";
      Uri expected = DocumentsContract.buildDocumentUriUsingTree(parent, id + separator + name);
      try {
        directoryName(expected);
        return expected;
      } catch (IOException | SecurityException | IllegalArgumentException unavailable) {
        // A missing directory or a differently cased path may still be resolved by listing.
      }
    }
    return directories(parent).get(key);
  }

  private void scanPackage(Uri folder) {
    if (folder == null) return;
    scanApp(child(folder, appName));
    if (appName.equals("WhatsApp Business")) scanApp(child(folder, "WhatsApp"));
    scanApp(folder);
  }

  private void scanApp(Uri folder) {
    if (folder == null) return;
    scanStatusChild(folder);
    scanMedia(child(folder, "Media"));
    scanAccounts(child(folder, "accounts"));
  }

  private void scanMedia(Uri folder) {
    if (folder == null) return;
    scanStatusChild(folder);
    scanAccounts(child(folder, "accounts"));
  }

  private void scanAccounts(Uri folder) {
    for (Uri account : directories(folder).values()) {
      scanStatusChild(account);
      Uri media = child(account, "Media");
      if (media != null) scanStatusChild(media);
    }
  }

  private void scanStatusChild(Uri parent) {
    Uri found = child(parent, STATUSES);
    if (found != null) matches.add(found);
  }
}
