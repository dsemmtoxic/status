package com.toxic.status;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;
import androidx.exifinterface.media.ExifInterface;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;

final class ThumbnailLoader {
  interface Callback {
    void loaded(Bitmap bitmap, long duration);
  }

  private final Context context;
  private final ExecutorService workers = Executors.newFixedThreadPool(3);
  private final Handler main = new Handler(Looper.getMainLooper());
  private final LruCache<String, Result> cache =
      new LruCache<String, Result>(
          (int) Math.min(32 * 1024 * 1024L, Runtime.getRuntime().maxMemory() / 8)) {
        @Override
        protected int sizeOf(String key, Result result) {
          return result.bitmap == null ? 1 : result.bitmap.getAllocationByteCount();
        }
      };

  private static final class Result {
    final Bitmap bitmap;
    final long duration;

    Result(Bitmap bitmap, long duration) {
      this.bitmap = bitmap;
      this.duration = duration;
    }
  }

  ThumbnailLoader(Context context) {
    this.context = context;
  }

  void clear() {
    cache.evictAll();
  }

  void load(MediaItem item, ImageView view, Callback callback) {
    load(item, view, false, callback);
  }

  void loadPreview(MediaItem item, ImageView view) {
    load(item, view, true, null);
  }

  Bitmap cachedPreview(MediaItem item) {
    Result result = cache.get(keyFor(item));
    return result == null ? null : result.bitmap;
  }

  private String keyFor(MediaItem item) {
    return item.uri + "|" + item.modified + "|" + item.size;
  }

  private void load(MediaItem item, ImageView view, boolean fit, Callback callback) {
    String key = keyFor(item);
    Object request = new Object();
    view.setTag(request);
    Result hit = cache.get(key);
    if (hit != null) {
      showResult(view, hit, fit, callback);
      return;
    }
    if (fit) {
      view.setImageDrawable(null);
    } else {
      view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
      Context context = view.getContext();
      view.setImageDrawable(new Icons(item.video ? "video" : "photos",
          Ui.colors(context).muted(), Ui.dp(context, 31)));
    }
    workers.execute(
        () -> {
          Result result;
          try {
            result = item.video ? videoThumbnail(item) : new Result(image(item, 600), 0);
          } catch (Exception | OutOfMemoryError e) {
            result = new Result(null, 0);
          }
          if (result.bitmap != null) cache.put(key, result);
          Result loaded = result;
          main.post(
              () -> {
                if (view.getTag() == request) showResult(view, loaded, fit, callback);
              });
        });
  }

  private void showResult(ImageView view, Result result, boolean fit, Callback callback) {
    if (result.bitmap != null) {
      view.setScaleType(fit ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
      view.setImageBitmap(result.bitmap);
    }
    if (callback != null) callback.loaded(result.bitmap, result.duration);
  }

  private Result videoThumbnail(MediaItem item) {
    Bitmap bitmap = null;
    long duration = 0;
    MediaMetadataRetriever reader = new MediaMetadataRetriever();
    try {
      reader.setDataSource(context, item.uri);
      String value = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
      if (value != null) {
        try {
          duration = Long.parseLong(value);
        } catch (NumberFormatException ignored) {
        }
      }
      if (Build.VERSION.SDK_INT >= 27) {
        bitmap =
            reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 600);
      } else {
        bitmap = reader.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
      }
    } catch (RuntimeException ignored) {
      // Some decoders can produce a thumbnail through the system provider only.
    } finally {
      try {
        reader.release();
      } catch (IOException | RuntimeException ignored) {
      }
    }
    if (bitmap == null && Build.VERSION.SDK_INT >= 29) {
      try {
        bitmap = context.getContentResolver().loadThumbnail(item.uri, new Size(480, 600), null);
      } catch (IOException | RuntimeException ignored) {
      }
    }
    if (bitmap != null && Math.max(bitmap.getWidth(), bitmap.getHeight()) > 900) {
      float factor = 600f / Math.max(bitmap.getWidth(), bitmap.getHeight());
      Bitmap smaller =
          Bitmap.createScaledBitmap(
              bitmap,
              Math.max(1, Math.round(bitmap.getWidth() * factor)),
              Math.max(1, Math.round(bitmap.getHeight() * factor)),
              true);
      if (smaller != bitmap) bitmap.recycle();
      bitmap = smaller;
    }
    return new Result(bitmap, duration);
  }

  void loadEmbeddedDate(MediaItem item, LongConsumer callback) {
    workers.execute(
        () -> {
          long timestamp = MediaDates.embeddedDate(context, item);
          if (timestamp > 0) main.post(() -> callback.accept(timestamp));
        });
  }

  Bitmap image(MediaItem item, int maximum) throws Exception {
    if (Build.VERSION.SDK_INT >= 28) {
      try {
        return ImageDecoder.decodeBitmap(
            ImageDecoder.createSource(context.getContentResolver(), item.uri),
            (decoder, info, source) -> {
              decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
              Size size = info.getSize();
              int largest = Math.max(size.getWidth(), size.getHeight());
              if (largest > maximum) {
                float factor = (float) maximum / largest;
                decoder.setTargetSize(
                    Math.max(1, Math.round(size.getWidth() * factor)),
                    Math.max(1, Math.round(size.getHeight() * factor)));
              }
            });
      } catch (IOException | IllegalArgumentException ignored) {
        // Try the stream decoder when the provider cannot open an ImageDecoder source.
      }
    }
    BitmapFactory.Options options = new BitmapFactory.Options();
    options.inJustDecodeBounds = true;
    try (InputStream input = context.getContentResolver().openInputStream(item.uri)) {
      if (input == null) return null;
      BitmapFactory.decodeStream(new BufferedInputStream(input), null, options);
    }
    if (options.outWidth <= 0 || options.outHeight <= 0) return null;
    options.inSampleSize = 1;
    while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > maximum * 1.5f)
      options.inSampleSize *= 2;
    options.inJustDecodeBounds = false;
    Bitmap bitmap;
    try (InputStream input = context.getContentResolver().openInputStream(item.uri)) {
      bitmap =
          input == null
              ? null
              : BitmapFactory.decodeStream(new BufferedInputStream(input), null, options);
    }
    if (bitmap == null) return null;
    try (InputStream input = context.getContentResolver().openInputStream(item.uri)) {
      ExifInterface exif = new ExifInterface(input);
      int orientation =
          exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
      Matrix m = new Matrix();
      switch (orientation) {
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
          m.setRotate(270);
          m.postScale(-1, 1);
          break;
        case ExifInterface.ORIENTATION_ROTATE_270:
          m.setRotate(270);
          break;
      }
      if (!m.isIdentity()) {
        Bitmap rotated =
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), m, true);
        if (rotated != bitmap) bitmap.recycle();
        bitmap = rotated;
      }
    } catch (Exception ignored) {
    }
    return bitmap;
  }
}
