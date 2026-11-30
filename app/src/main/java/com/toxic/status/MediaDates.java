package com.toxic.status;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import androidx.exifinterface.media.ExifInterface;
import java.io.IOException;
import java.io.InputStream;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

final class MediaDates {
  private static final String[] VIDEO_PATTERNS = {
    "yyyyMMdd'T'HHmmss.SSSXX", "yyyyMMdd'T'HHmmssXX",
    "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX"
  };

  private MediaDates() {}

  static long embeddedDate(Context context, MediaItem item) {
    try {
      if (item.video) return videoDate(context, item);
      try (InputStream stream = context.getContentResolver().openInputStream(item.uri)) {
        if (stream == null) return 0;
        ExifInterface exif = new ExifInterface(stream);
        String raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
        String offset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL);
        if (raw == null) return 0;
        TimeZone local = TimeZone.getDefault();
        String pattern =
            raw.length() > 4 && raw.charAt(4) == '-'
                ? "yyyy-MM-dd HH:mm:ss"
                : "yyyy:MM:dd HH:mm:ss";
        if (offset != null && !offset.trim().isEmpty()) {
          long captured = parse(raw.trim() + offset.trim(), pattern + "XXX", local);
          if (captured != 0) return captured;
        }
        return parse(raw, pattern, local);
      }
    } catch (IOException | RuntimeException e) {
      return 0;
    }
  }

  private static long videoDate(Context context, MediaItem item) throws IOException {
    MediaMetadataRetriever reader = new MediaMetadataRetriever();
    try {
      reader.setDataSource(context, item.uri);
      String raw = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE);
      if (raw == null || raw.length() > 40) return 0;
      for (String pattern : VIDEO_PATTERNS) {
        long date = parse(raw, pattern, TimeZone.getTimeZone("UTC"));
        if (date != 0) return date;
      }
      return 0;
    } finally {
      reader.release();
    }
  }

  private static long parse(String raw, String pattern, TimeZone timeZone) {
    String value = raw.trim();
    SimpleDateFormat formatter = new SimpleDateFormat(pattern, Locale.ROOT);
    formatter.setTimeZone(timeZone);
    formatter.setLenient(false);
    ParsePosition position = new ParsePosition(0);
    Date date = formatter.parse(value, position);
    return date != null && position.getIndex() == value.length() ? date.getTime() : 0;
  }
}
