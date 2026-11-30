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
  private static final String STATUSES = ".statuses";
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
    appName = source == 0 ? "whatsapp" : "whatsapp business";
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

  Discovery discover(Uri tree) throws IOException {
    if (!DocumentsContract.isTreeUri(tree)) return new Discovery(false, Collections.emptyList());
    String id = DocumentsContract.getTreeDocumentId(tree);
    Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, id);
    Scope scope =
        STORAGE.equals(tree.getAuthority()) ? storageScope(id) : providerScope(directoryName(root));
    boolean recognized =
        switch (scope) {
          case APP, PACKAGE, ACCOUNT, ACCOUNTS, STATUSES -> true;
          case MEDIA -> STORAGE.equals(tree.getAuthority());
          default -> false;
        };
    switch (scope) {
      case VOLUME -> {
        Uri android = child(root, "android");
        Uri sharedMedia = child(android, "media");
        Uri app = child(root, appName);
        Uri modern = child(sharedMedia, packageName);
        scanApp(app);
        scanPackage(modern);
        recognized = app != null || modern != null;
      }
      case ANDROID, SHARED_MEDIA -> {
        Uri media = scope == Scope.ANDROID ? child(root, "media") : root;
        Uri modern = child(media, packageName);
        scanPackage(modern);
        recognized = modern != null;
      }
      case PACKAGE -> scanPackage(root);
      case APP, ACCOUNT -> scanApp(root);
      case ACCOUNTS -> scanAccounts(root);
      case MEDIA -> {
        scanMedia(root);
        if (!recognized) {
          Uri modern = child(root, packageName);
          scanPackage(modern);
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
    int separator = id.indexOf(':');
    if (separator < 0) return Scope.UNKNOWN;
    String path = id.substring(separator + 1).toLowerCase(Locale.ROOT);
    if (path.isEmpty()) return Scope.VOLUME;
    if (path.equals("android")) return Scope.ANDROID;
    if (path.equals("android/media")) return Scope.SHARED_MEDIA;
    String prefix = ANDROID_MEDIA + packageName;
    if (path.equals(prefix)) return Scope.PACKAGE;
    if (path.startsWith(prefix + "/")) {
      String relative = path.substring(prefix.length() + 1);
      if (relative.equals(appName) || relative.equals("whatsapp")) return Scope.APP;
      if (relative.startsWith(appName + "/")) relative = relative.substring(appName.length() + 1);
      else if (relative.startsWith("whatsapp/"))
        relative = relative.substring("whatsapp/".length());
      return descendantScope(relative);
    }
    if (path.equals(appName)) return Scope.APP;
    if (path.startsWith(appName + "/"))
      return descendantScope(path.substring(appName.length() + 1));
    return Scope.UNKNOWN;
  }

  private Scope descendantScope(String relative) {
    if (relative.startsWith("media/accounts")) relative = relative.substring("media/".length());
    if (relative.equals("accounts")) return Scope.ACCOUNTS;
    if (relative.startsWith("accounts/")) {
      int suffix = relative.indexOf('/', "accounts/".length());
      if (suffix < 0) return Scope.ACCOUNT;
      relative = relative.substring(suffix + 1);
    }
    return switch (relative) {
      case "media" -> Scope.MEDIA;
      case STATUSES, "media/" + STATUSES -> Scope.STATUSES;
      default -> Scope.UNKNOWN;
    };
  }

  private Scope providerScope(String name) {
    if (name.equals(appName)) return Scope.APP;
    if (name.equals(packageName)) return Scope.PACKAGE;
    return switch (name) {
      case "android" -> Scope.ANDROID;
      case "media" -> Scope.MEDIA;
      case STATUSES -> Scope.STATUSES;
      default -> Scope.UNKNOWN;
    };
  }

  private String directoryName(Uri uri) throws IOException {
    try (Cursor cursor = resolver.query(uri, DIRECTORY_COLUMNS, null, null, null)) {
      if (cursor != null
          && cursor.moveToFirst()
          && DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))
          && cursor.getString(1) != null) {
        return cursor.getString(1).toLowerCase(Locale.ROOT);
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
              name.toLowerCase(Locale.ROOT),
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
    return directories(parent).get(name);
  }

  private void scanPackage(Uri folder) {
    if (folder == null) return;
    scanApp(child(folder, appName));
    if (!appName.equals("whatsapp")) scanApp(child(folder, "whatsapp"));
    scanApp(folder);
  }

  private void scanApp(Uri folder) {
    if (folder == null) return;
    scanStatusChild(folder);
    scanMedia(child(folder, "media"));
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
      Uri media = child(account, "media");
      if (media != null) scanStatusChild(media);
    }
  }

  private void scanStatusChild(Uri parent) {
    Uri found = child(parent, STATUSES);
    if (found != null) {
      matches.add(found);
      return;
    }
    if (!STORAGE.equals(parent.getAuthority())) return;
    // Some picker implementations hide dot directories in listings. The same tree grant
    // can address a known descendant by its ID when the storage provider exposes it.
    Uri hidden =
        DocumentsContract.buildDocumentUriUsingTree(
            parent, DocumentsContract.getDocumentId(parent) + "/.Statuses");
    try {
      if (directoryName(hidden).equals(STATUSES)) matches.add(hidden);
    } catch (IOException | SecurityException | IllegalArgumentException ignored) {
      // A status folder may not exist until the first status has been opened.
    }
  }
}
