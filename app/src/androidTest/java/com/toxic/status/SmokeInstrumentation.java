package com.toxic.status;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.format.DateFormat;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inspector.WindowInspector;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.viewpager2.widget.ViewPager2;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Integration checks run in an emulator; no testing hooks ship in the application. */
public final class SmokeInstrumentation extends Instrumentation {
  private final StringBuilder report = new StringBuilder();
  private SaverApp app;
  private ViewerActivity viewer;
  private Bundle options;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    options = args == null ? new Bundle() : args;
    start();
  }

  private void check(boolean okay, String message) {
    if (!okay) throw new AssertionError(message);
    report.append("PASS ").append(message).append('\n');
  }

  private void pause(long ms) {
    SystemClock.sleep(ms);
  }

  private <T> T ui(Callable<T> call) throws Exception {
    Object[] result = new Object[2];
    runOnMainSync(
        () -> {
          try {
            result[0] = call.call();
          } catch (Throwable e) {
            result[1] = e;
          }
        });
    if (result[1] != null) throw new RuntimeException((Throwable) result[1]);
    return (T) result[0];
  }

  private Object field(Object target, String name) throws Exception {
    Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(target);
  }

  private void waitFor(Callable<Boolean> condition, String message) throws Exception {
    for (int i = 0; i < 600; i++) {
      if (condition.call()) {
        check(true, message);
        return;
      }
      pause(100);
    }
    check(false, message);
  }

  private void event(GestureStage stage, long down, long now, int action, float x, float y)
      throws Exception {
    ui(
        () -> {
          MotionEvent e = MotionEvent.obtain(down, now, action, x, y, 0);
          stage.dispatchTouchEvent(e);
          e.recycle();
          return null;
        });
  }

  private void doubleTap(GestureStage stage, float x, float y) throws Exception {
    long t = SystemClock.uptimeMillis();
    event(stage, t, t, MotionEvent.ACTION_DOWN, x, y);
    event(stage, t, t + 35, MotionEvent.ACTION_UP, x, y);
    event(stage, t + 110, t + 110, MotionEvent.ACTION_DOWN, x, y);
    event(stage, t + 110, t + 145, MotionEvent.ACTION_UP, x, y);
    pause(400);
  }

  private void swipe(GestureStage stage, float x, float y, float toX, float toY) throws Exception {
    long t = SystemClock.uptimeMillis();
    event(stage, t, t, MotionEvent.ACTION_DOWN, x, y);
    for (int i = 1; i <= 8; i++)
      event(
          stage,
          t,
          t + i * 35,
          MotionEvent.ACTION_MOVE,
          x + (toX - x) * i / 8,
          y + (toY - y) * i / 8);
    event(stage, t, t + 300, MotionEvent.ACTION_UP, toX, toY);
    pause(450);
  }

  private void pinchThenDrag(GestureStage stage) throws Exception {
    boolean followedFinger =
        ui(
            () -> {
              long start = SystemClock.uptimeMillis();
              float x = stage.getWidth() / 2f, y = stage.getHeight() / 2f;
              MotionEvent.PointerProperties[] fingers = {
                new MotionEvent.PointerProperties(), new MotionEvent.PointerProperties()
              };
              MotionEvent.PointerCoords[] coordinates = {
                new MotionEvent.PointerCoords(), new MotionEvent.PointerCoords()
              };
              for (int i = 0; i < 2; i++) {
                fingers[i].id = 4 + i;
                fingers[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                coordinates[i].pressure = coordinates[i].size = 1;
                coordinates[i].y = y;
              }
              coordinates[0].x = x - 40;
              coordinates[1].x = x + 40;
              sendPointers(stage, start, 0, MotionEvent.ACTION_DOWN, 1, fingers, coordinates);
              sendPointers(
                  stage,
                  start,
                  25,
                  MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                  2,
                  fingers,
                  coordinates);
              for (int step = 1; step <= 8; step++) {
                coordinates[0].x = x - 40 - step * x / 24;
                coordinates[1].x = x + 40 + step * x / 24;
                sendPointers(
                    stage, start, 25 + step * 18, MotionEvent.ACTION_MOVE, 2, fingers, coordinates);
              }
              float beforeX = stage.media.getTranslationX(),
                  beforeY = stage.media.getTranslationY();
              sendPointers(
                  stage, start, 195, MotionEvent.ACTION_POINTER_UP, 2, fingers, coordinates);
              fingers[0] = fingers[1];
              coordinates[0] = coordinates[1];
              coordinates[0].x -= x / 5;
              coordinates[0].y += y / 5;
              sendPointers(stage, start, 225, MotionEvent.ACTION_MOVE, 1, fingers, coordinates);
              sendPointers(stage, start, 250, MotionEvent.ACTION_UP, 1, fingers, coordinates);
              return stage.media.getTranslationX() < beforeX - 2
                  && stage.media.getTranslationY() > beforeY + 2;
            });
    check(followedFinger, "pan continues in both axes with the remaining finger after pinch");
  }

  private void sendPointers(
      GestureStage stage,
      long start,
      int delay,
      int action,
      int count,
      MotionEvent.PointerProperties[] fingers,
      MotionEvent.PointerCoords[] coordinates) {
    MotionEvent event =
        MotionEvent.obtain(
            start,
            start + delay,
            action,
            count,
            fingers,
            coordinates,
            0,
            0,
            1,
            1,
            0,
            0,
            android.view.InputDevice.SOURCE_TOUCHSCREEN,
            0);
    stage.dispatchTouchEvent(event);
    event.recycle();
  }

  private void panToImageEdges(GestureStage stage, float aspect) throws Exception {
    float width = stage.getWidth(), height = stage.getHeight();
    float fittedWidth = Math.min(width, height * aspect), fittedHeight = fittedWidth / aspect;
    float zoom = ui(stage::zoom);
    float limitX = (fittedWidth * zoom - width) / 2;
    float limitY = (fittedHeight * zoom - height) / 2;
    check(limitX > 0 && limitY > 0, "photo is larger than the viewer on both axes");
    for (int i = 0; i < 4; i++) {
      swipe(stage, width * .12f, height * .18f, width * .88f, height * .82f);
    }
    check(
        ui(
            () ->
                Math.abs(stage.media.getTranslationX() - limitX) < 2
                    && Math.abs(stage.media.getTranslationY() - limitY) < 2),
        "top and left edges of enlarged photo are reachable");
    for (int i = 0; i < 6; i++) {
      swipe(stage, width * .88f, height * .82f, width * .12f, height * .18f);
    }
    check(
        ui(
            () ->
                Math.abs(stage.media.getTranslationX() + limitX) < 2
                    && Math.abs(stage.media.getTranslationY() + limitY) < 2),
        "bottom and right edges of enlarged photo are reachable");
  }

  @Override
  public void onStart() {
    waitForIdleSync();
    if ("interface".equals(options.getString("suite"))) {
      new InterfaceChecks(this).run();
      return;
    }
    if ("media-ui".equals(options.getString("suite"))) {
      new InterfaceChecks(this).runMediaUi();
      return;
    }
    if ("refresh-theme".equals(options.getString("suite"))) {
      refreshAndThemeChecks();
      return;
    }
    Bundle result = new Bundle();
    if ("storage".equals(options.getString("suite"))) {
      storageChecks(result);
      return;
    }
    List<MediaItem> cleanup = new ArrayList<>();
    int oldVolume = -1;
    try {
      app = (SaverApp) getTargetContext().getApplicationContext();
      File folder = new File(app.getCacheDir(), "shared");
      folder.mkdirs();
      File picture = new File(folder, "qa-image.jpg"), movie = new File(folder, "qa-video.mp4");
      Bitmap bitmap = Bitmap.createBitmap(640, 960, Bitmap.Config.ARGB_8888);
      Canvas canvas = new Canvas(bitmap);
      canvas.drawColor(Color.rgb(34, 91, 67));
      try (FileOutputStream out = new FileOutputStream(picture)) {
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out);
      }
      bitmap.recycle();
      ExifInterface exif = new ExifInterface(picture);
      exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2024:01:07 16:25:00");
      exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "-03:00");
      exif.saveAttributes();
      try (InputStream in = getContext().getAssets().open("qa-video.mp4");
          FileOutputStream out = new FileOutputStream(movie)) {
        StatusRepository.copy(in, out);
      }
      MediaItem photo =
          new MediaItem(
              FileProvider.getUriForFile(app, app.getPackageName() + ".files", picture),
              picture.getName(),
              "image/jpeg",
              System.currentTimeMillis(),
              picture.length(),
              "qa_image_0000000000000000",
              false);
      MediaItem video =
          new MediaItem(
              FileProvider.getUriForFile(app, app.getPackageName() + ".files", movie),
              movie.getName(),
              "video/mp4",
              System.currentTimeMillis(),
              movie.length(),
              "qa_video_0000000000000000",
              false);
      MediaItem savedPhoto = app.repository.save(photo),
          savedAgain = app.repository.save(photo),
          savedVideo = app.repository.save(video);
      cleanup.add(savedPhoto);
      cleanup.add(savedVideo);
      check(
          savedPhoto.uri.equals(savedAgain.uri), "duplicate save reuses the existing gallery file");
      check(app.repository.saved().size() >= 2, "image and video persisted in Saved database");
      check(
          app.repository.saved().stream()
              .anyMatch(
                  item ->
                      item.key.equals(photo.key)
                          && item.mediaTimestamp == photo.modified
                          && item.modified >= item.mediaTimestamp),
          "saved index preserves the original media timestamp");
      if (Build.VERSION.SDK_INT >= 30) {
        verifyTrashCycle(photo, savedPhoto);
        verifyTrashCycle(video, savedVideo);
      }
      try (InputStream in = app.getContentResolver().openInputStream(savedPhoto.uri)) {
        check(in != null && in.read() != -1, "exported media is readable");
      }
      try (InputStream in =
          app.getContentResolver().openInputStream(app.repository.shareUri(photo))) {
        check(in != null && in.read() != -1, "share content URI is readable");
      }
      String session = app.repository.writeSession(Arrays.asList(photo, video));
      check(
          app.repository.readSession(session).size() == 2,
          "viewer session survives reconstruction");
      Intent intent =
          new Intent(app, ViewerActivity.class)
              .putExtra("session", session)
              .putExtra("index", 0)
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      viewer = (ViewerActivity) startActivitySync(intent);
      ImageView viewerImage = (ImageView) field(viewer, "image");
      waitFor(
          () ->
              ui(
                  () ->
                      viewerImage.isShown()
                          && viewerImage.getWidth() > 0
                          && viewerImage.getAlpha() == 1
                          && viewerImage.getDrawable() instanceof BitmapDrawable),
          "full image is visible in internal viewer");
      GestureStage stage = (GestureStage) field(viewer, "stage");
      Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
      utc.clear();
      utc.set(2024, Calendar.JANUARY, 7, 19, 25);
      Date captureDate = utc.getTime();
      String shownCapture =
          viewer.getString(
              R.string.viewer_media_date,
              DateFormat.getDateFormat(viewer).format(captureDate),
              DateFormat.getTimeFormat(viewer).format(captureDate));
      TextView dateLabel = (TextView) field(viewer, "mediaDate");
      waitFor(
          () -> ui(() -> dateLabel.isShown() && shownCapture.contentEquals(dateLabel.getText())),
          "viewer shows the embedded photo date and time with its timezone");
      LinearLayout bottom = (LinearLayout) field(viewer, "bottom");
      check(
          ui(
              () ->
                  ((LinearLayout) bottom.getChildAt(bottom.getChildCount() - 1)).getChildCount()
                      == 2),
          "viewer action row has share and save controls");
      check(
          ui(
              () -> {
                Bitmap rendered =
                    Bitmap.createBitmap(
                        stage.getWidth(), stage.getHeight(), Bitmap.Config.ARGB_8888);
                stage.draw(new Canvas(rendered));
                int pixel = rendered.getPixel(rendered.getWidth() / 2, rendered.getHeight() / 2);
                rendered.recycle();
                return Math.abs(Color.red(pixel) - 34) <= 5
                    && Math.abs(Color.green(pixel) - 91) <= 5
                    && Math.abs(Color.blue(pixel) - 67) <= 5;
              }),
          "viewer paints the decoded photo on screen");
      ui(
          () -> {
            android.view.WindowManager.LayoutParams attributes = viewer.getWindow().getAttributes();
            attributes.screenBrightness = .3f;
            viewer.getWindow().setAttributes(attributes);
            return null;
          });
      swipe(
          stage,
          stage.getWidth() * .25f,
          stage.getHeight() * .65f,
          stage.getWidth() * .25f,
          stage.getHeight() * .35f);
      float imageBrightness = ui(() -> viewer.getWindow().getAttributes().screenBrightness);
      check(imageBrightness > .3f, "left vertical image gesture increases brightness");
      swipe(
          stage,
          stage.getWidth() * .25f,
          stage.getHeight() * .35f,
          stage.getWidth() * .25f,
          stage.getHeight() * .65f);
      check(
          ui(() -> viewer.getWindow().getAttributes().screenBrightness < imageBrightness),
          "left vertical image gesture decreases brightness");
      doubleTap(stage, stage.getWidth() / 2f, stage.getHeight() / 2f);
      check(ui(() -> stage.zoom() > 2), "image double tap zooms");
      float smallDrag = ViewConfiguration.get(stage.getContext()).getScaledTouchSlop() * .65f;
      float startX = stage.getWidth() / 2f, startY = stage.getHeight() / 2f;
      long panStart = SystemClock.uptimeMillis();
      event(stage, panStart, panStart, MotionEvent.ACTION_DOWN, startX, startY);
      event(stage, panStart, panStart + 35, MotionEvent.ACTION_MOVE, startX + smallDrag, startY);
      event(stage, panStart, panStart + 70, MotionEvent.ACTION_UP, startX + smallDrag, startY);
      check(
          ui(() -> stage.media.getTranslationX() > smallDrag),
          "a short drag pans the zoomed image with higher sensitivity");
      pause(350);
      doubleTap(stage, stage.getWidth() / 2f, stage.getHeight() / 2f);
      check(ui(() -> stage.zoom() == 1), "image double tap restores fit");
      pinchThenDrag(stage);
      check(
          ui(() -> stage.zoom() > 1.5f),
          "two pointer pinch zooms the media (scale=" + ui(stage::zoom) + ")");
      Bitmap displayed = ui(() -> ((BitmapDrawable) viewerImage.getDrawable()).getBitmap());
      panToImageEdges(stage, displayed.getWidth() / (float) displayed.getHeight());
      ui(
          () -> {
            stage.reset();
            return null;
          });
      verifyEdgeResistance(stage, 1, 0);
      verifyPageTracking(stage);
      verifyViewerControls(stage);
      swipe(
          stage,
          stage.getWidth() * .8f,
          stage.getHeight() / 2f,
          stage.getWidth() * .15f,
          stage.getHeight() / 2f);
      waitFor(
          () ->
              ui(
                  () ->
                      field(viewer, "player") != null
                          && ((ExoPlayer) field(viewer, "player")).getPlaybackState()
                              == Player.STATE_READY),
          "horizontal swipe navigates and video prepares");
      ExoPlayer player = (ExoPlayer) field(viewer, "player");
      check(ui(() -> player.getDuration() > 15000), "video duration is available");
      TextureView videoView = (TextureView) field(viewer, "texture");
      waitFor(
          () ->
              ui(() -> videoView.isShown() && videoView.isAvailable() && videoView.getAlpha() == 1),
          "video render surface is visible");
      check(
          ui(() -> player.getRepeatMode() == Player.REPEAT_MODE_ONE),
          "video is configured to repeat automatically");
      verifyEdgeResistance(stage, -1, 1);
      View detailsBar = (View) field(viewer, "top"), actionsBar = (View) field(viewer, "bottom");
      long tap = SystemClock.uptimeMillis();
      float middleX = stage.getWidth() / 2f, middleY = stage.getHeight() / 2f;
      event(stage, tap, tap, MotionEvent.ACTION_DOWN, middleX, middleY);
      event(stage, tap, tap + 55, MotionEvent.ACTION_UP, middleX, middleY);
      waitFor(() -> ui(() -> detailsBar.isShown() && actionsBar.isShown()),
          "a single tap reveals the media details and actions again");
      verifyTransport(player);
      AtomicBoolean repeated = new AtomicBoolean();
      Player.Listener loopCheck =
          new Player.Listener() {
            @Override
            public void onMediaItemTransition(androidx.media3.common.MediaItem item, int reason) {
              if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) repeated.set(true);
            }
          };
      ui(
          () -> {
            player.addListener(loopCheck);
            player.seekTo(player.getDuration() - 500);
            player.play();
            return null;
          });
      waitFor(repeated::get, "video loops back to the beginning at the end");
      waitFor(
          () -> ui(() -> videoView.getAlpha() == 1 && videoView.getTranslationX() == 0),
          "swiped video settles fully visible after the sliding transition");
      ui(
          () -> {
            player.removeListener(loopCheck);
            return null;
          });
      ui(
          () -> {
            player.pause();
            player.seekTo(10000);
            return null;
          });
      pause(500);
      doubleTap(stage, stage.getWidth() * .12f, stage.getHeight() * .45f);
      check(
          ui(() -> Math.abs(player.getCurrentPosition() - 5000) < 500),
          "left video edge double tap seeks back 5s");
      doubleTap(stage, stage.getWidth() * .88f, stage.getHeight() * .45f);
      check(
          ui(() -> Math.abs(player.getCurrentPosition() - 10000) < 500),
          "right video edge double tap seeks forward 5s");
      doubleTap(stage, stage.getWidth() / 2f, stage.getHeight() / 2f);
      check(ui(() -> stage.zoom() > 2), "video center double tap zooms TextureView");
      doubleTap(stage, stage.getWidth() * .12f, stage.getHeight() * .45f);
      check(
          ui(() -> stage.zoom() > 2 && Math.abs(player.getCurrentPosition() - 5000) < 500),
          "left video edge seeks 5s while zoomed");
      doubleTap(stage, stage.getWidth() * .88f, stage.getHeight() * .45f);
      check(
          ui(() -> stage.zoom() > 2 && Math.abs(player.getCurrentPosition() - 10000) < 500),
          "right video edge seeks 5s while zoomed");
      ui(
          () -> {
            stage.reset();
            return null;
          });
      ui(
          () -> {
            android.view.WindowManager.LayoutParams a = viewer.getWindow().getAttributes();
            a.screenBrightness = .4f;
            viewer.getWindow().setAttributes(a);
            return null;
          });
      swipe(
          stage,
          stage.getWidth() * .2f,
          stage.getHeight() * .7f,
          stage.getWidth() * .2f,
          stage.getHeight() * .4f);
      check(
          ui(() -> viewer.getWindow().getAttributes().screenBrightness > .7f),
          "left vertical gesture increases window brightness");
      AudioManager audio =
          (AudioManager) app.getSystemService(android.content.Context.AUDIO_SERVICE);
      oldVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
      int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
      audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(1, max / 3), 0);
      int before = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
      swipe(
          stage,
          stage.getWidth() * .8f,
          stage.getHeight() * .7f,
          stage.getWidth() * .8f,
          stage.getHeight() * .4f);
      check(
          audio.getStreamVolume(AudioManager.STREAM_MUSIC) > before,
          "right vertical gesture increases media volume");
      ui(
          () -> {
            player.play();
            return null;
          });
      pause(300);
      ui(
          () -> {
            viewer.onPause();
            return null;
          });
      check(
          ui(() -> !player.getPlayWhenReady()), "video pauses when the activity loses foreground");
      ui(
          () -> {
            viewer.onResume();
            return null;
          });
      ui(
          () -> {
            viewer.finish();
            return null;
          });
      pause(300);
      viewer = null;
      if (Build.VERSION.SDK_INT >= 30) verifyViewerTrash(savedPhoto);
      for (MediaItem item : cleanup) app.repository.deleteSaved(item);
      cleanup.clear();
      check(picture.isFile() && movie.isFile(), "deleting a saved copy preserves source media");
      check(
          app.repository.saved().stream().noneMatch(i -> i.key.startsWith("qa_")),
          "deleted downloads are removed from Saved");
      result.putString("stream", report.toString());
      finish(Activity.RESULT_OK, result);
    } catch (Throwable e) {
      result.putString("stream", report + "FAIL " + android.util.Log.getStackTraceString(e));
      finish(Activity.RESULT_CANCELED, result);
    } finally {
      if (viewer != null)
        try {
          runOnMainSync(viewer::finish);
        } catch (Exception ignored) {
        }
      if (app != null) {
        for (MediaItem item : cleanup)
          try {
            app.repository.deleteSaved(item);
          } catch (Exception ignored) {
          }
        if (oldVolume >= 0)
          ((AudioManager) app.getSystemService(android.content.Context.AUDIO_SERVICE))
              .setStreamVolume(AudioManager.STREAM_MUSIC, oldVolume, 0);
      }
    }
  }

  private void refreshAndThemeChecks() {
    Bundle result = new Bundle();
    Activity screen = null;
    Activity changed = null;
    SharedPreferences prefs = getTargetContext().getSharedPreferences("appearance", 0);
    boolean hadTheme = prefs.contains("theme");
    int original = prefs.getInt("theme", 0);
    try {
      prefs.edit().putInt("theme", 1).commit();
      MainActivity activity =
          (MainActivity)
              startActivitySync(
                  new Intent(getTargetContext(), MainActivity.class)
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      screen = activity;
      waitFor(() -> ui(() -> !(boolean) field(activity, "loading")), "initial refresh completes");
      LinearLayout root = (LinearLayout) field(activity, "root");
      LinearLayout toolbar = (LinearLayout) root.getChildAt(0);
      check(
          ui(
              () ->
                  ((ColorDrawable) toolbar.getBackground()).getColor() == 0xff008476
                      && Ui.colors(activity).background() == Color.WHITE
                      && toolbar.getChildCount() == 3),
          "toolbar has the classic green, the light gallery is white, and header actions are"
              + " compact");
      TextView appTitle = (TextView) toolbar.getChildAt(0);
      waitFor(() -> ui(() -> appTitle.getLayout() != null
              && appTitle.getLayout().getLineCount() == 1
              && appTitle.getLayout().getEllipsisCount(0) == 0),
          "the full app name fits beside both header controls");
      TextView[] tabs = (TextView[]) field(activity, "tabs");
      waitFor(
          () ->
              ui(
                  () -> {
                    for (TextView label : tabs) {
                      if (label.getLayout() == null || label.getLayout().getLineCount() != 1)
                        return false;
                      for (int line = 0; line < label.getLayout().getLineCount(); line++) {
                        if (label.getLayout().getEllipsisCount(line) != 0) return false;
                      }
                    }
                    return true;
                  }),
          "all tab labels fit at the emulator phone width");
      ViewPager2 pager = (ViewPager2) field(activity, "pager");
      View highlight = (View) field(activity, "tabIndicator");
      LinearLayout[] buttons = (LinearLayout[]) field(activity, "tabButtons");
      runOnMainSync(() -> pager.setCurrentItem(1, true));
      waitFor(
          () ->
              ui(
                  () -> {
                    View row = (View) buttons[1].getParent();
                    return pager.getScrollState() == ViewPager2.SCROLL_STATE_IDLE
                        && Math.abs(highlight.getX() - (row.getLeft() + buttons[1].getLeft())) < 2;
                  }),
          "sliding selection settles under the active tab");
      runOnMainSync(() -> pager.setCurrentItem(0, false));
      Object firstPage = ((Object[]) field(activity, "pages"))[0];
      SwipeRefreshLayout pull = (SwipeRefreshLayout) field(firstPage, "pullRefresh");
      waitFor(
          () -> ui(() -> {
            int[] pageLocation = new int[2], pagerLocation = new int[2];
            pull.getLocationOnScreen(pageLocation);
            pager.getLocationOnScreen(pagerLocation);
            return pull.isShown() && pull.getHeight() > 0 && pull.isEnabled()
                && !pull.canChildScrollUp() && pageLocation[0] == pagerLocation[0];
          }),
          "pull gesture has a visible gallery at the top");
      int generation = ui(() -> (int) field(activity, "generation"));
      float[] pullPath = ui(() -> {
        int[] location = new int[2];
        pull.getLocationOnScreen(location);
        return new float[] {location[0] + pull.getWidth() / 2f,
            location[1] + pull.getHeight() * .08f, pull.getHeight() * .70f};
      });
      long start = SystemClock.uptimeMillis();
      for (int i = 0; i <= 12; i++) {
        int action = i == 0 ? MotionEvent.ACTION_DOWN
            : i == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
        MotionEvent motion = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
            pullPath[0], pullPath[1] + pullPath[2] * i / 12, 0);
        motion.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        sendPointerSync(motion);
        motion.recycle();
        pause(28);
      }
      waitFor(
          () -> ui(() -> (int) field(activity, "generation") > generation),
          "pulling down and releasing triggers a new gallery refresh");
      waitFor(
          () -> ui(() -> !pull.isRefreshing() && !(boolean) field(activity, "loading")),
          "refresh indicator retracts when loading completes");
      if (Build.VERSION.SDK_INT >= 29) verifyDirectChat(activity);

      View theme = activity.findViewById(R.id.theme_button);
      check(
          ui(
              () ->
                  activity
                      .getString(R.string.enable_dark_mode)
                      .contentEquals(theme.getContentDescription())),
          "header moon offers dark mode");
      android.app.Instrumentation.ActivityMonitor monitor =
          addMonitor(MainActivity.class.getName(), null, false);
      runOnMainSync(theme::performClick);
      changed = waitForMonitorWithTimeout(monitor, 12000);
      Activity darkActivity = changed;
      check(
          darkActivity != null
              && ui(
                  () ->
                      AppAppearance.isDark(darkActivity)
                          && darkActivity
                              .getString(R.string.enable_light_mode)
                              .contentEquals(
                                  darkActivity
                                      .findViewById(R.id.theme_button)
                                      .getContentDescription())),
          "header toggle applies dark mode and offers the sun control");

      result.putString("stream", report.toString());
      finish(Activity.RESULT_OK, result);
    } catch (Throwable e) {
      result.putString("stream", report + "FAIL " + android.util.Log.getStackTraceString(e));
      finish(Activity.RESULT_CANCELED, result);
    } finally {
      SharedPreferences.Editor edit = prefs.edit();
      if (hadTheme) edit.putInt("theme", original);
      else edit.remove("theme");
      edit.commit();
      Activity last = changed == null ? screen : changed;
      if (last != null) runOnMainSync(last::finish);
    }
  }

  @androidx.annotation.RequiresApi(29)
  private void verifyDirectChat(MainActivity activity) throws Exception {
    check("5511912340000".equals(DirectChat.internationalNumber("(11) 91234-0000", true))
            && "12025550162".equals(DirectChat.internationalNumber("00 1 (202) 555-0162", true))
            && DirectChat.internationalNumber("123abc", false) == null
            && DirectChat.internationalNumber("1234567890123456", false) == null,
        "direct chat normalizes local Brazilian and explicit international numbers");
    check(DirectChat.chatUri("12025550162", " ").getQueryParameter("text") == null,
        "a message can be left blank");

    AtomicReference<Intent> opened = new AtomicReference<>();
    ActivityMonitor monitor = new ActivityMonitor() {
      @Override
      public ActivityResult onStartActivity(Intent intent) {
        if (!Intent.ACTION_VIEW.equals(intent.getAction())
            && !Intent.ACTION_CHOOSER.equals(intent.getAction())) return null;
        opened.set(intent);
        return new ActivityResult(Activity.RESULT_CANCELED, null);
      }
    };
    addMonitor(monitor);
    try {
      View newChat = (View) field(activity, "newChat");
      runOnMainSync(newChat::performClick);
      View decor = ui(() -> WindowInspector.getGlobalWindowViews().stream()
          .filter(window -> window.findViewById(R.id.chat_phone) != null).findFirst().orElse(null));
      check(decor != null, "the gallery button opens a composer with phone and message fields");
      EditText phone = decor.findViewById(R.id.chat_phone);
      EditText message = decor.findViewById(R.id.chat_message);
      String action = activity.getString(R.string.chat_open);
      pressLabel(decor, action);
      check(ui(() -> phone.getError() != null) && opened.get() == null,
          "invalid input stays in the composer");
      String draft = "Olá & tudo bem?\nAté já!";
      runOnMainSync(() -> {
        phone.setText("+1 (202) 555-0162");
        message.setText(draft);
      });
      pressLabel(decor, action);
      Intent intent = opened.get();
      String targets = options.getString("chatTargets", "");
      if ("both".equals(targets)) {
        check(intent != null && Intent.ACTION_CHOOSER.equals(intent.getAction()),
            "two WhatsApp installations open the Android app chooser");
      } else if ("business".equals(targets)) {
        check(intent != null && Intent.ACTION_VIEW.equals(intent.getAction())
            && "com.whatsapp.w4b".equals(intent.getPackage()),
            "WhatsApp Business opens directly when it is the only handler");
      } else if ("none".equals(targets)) {
        check(intent == null, "no unrelated app opens when neither messenger can handle the draft");
      }
      if (intent != null && Intent.ACTION_CHOOSER.equals(intent.getAction())) {
        checkChatTarget(intent.getParcelableExtra(Intent.EXTRA_INTENT), "com.whatsapp", draft);
        android.os.Parcelable[] alternate = intent.getParcelableArrayExtra(Intent.EXTRA_ALTERNATE_INTENTS);
        check(alternate != null && alternate.length == 1 && alternate[0] instanceof Intent,
            "the chooser offers a second messenger");
        checkChatTarget((Intent) alternate[0], "com.whatsapp.w4b", draft);
      } else if (intent != null) {
        String target = intent.getPackage();
        check("com.whatsapp".equals(target) || "com.whatsapp.w4b".equals(target),
            "the conversation only opens in a WhatsApp package");
        checkChatTarget(intent, target, draft);
      }
    } finally {
      removeMonitor(monitor);
    }
  }

  private void checkChatTarget(Intent target, String packageName, String draft) {
    Uri link = target == null ? null : target.getData();
    String number = link == null ? null : link.getQueryParameter("phone");
    if (link != null && "wa.me".equals(link.getHost())) number = link.getLastPathSegment();
    check(link != null && packageName.equals(target.getPackage())
            && "12025550162".equals(number) && draft.equals(link.getQueryParameter("text")),
        "the chosen messenger receives the number and unchanged draft: " + packageName);
  }

  @androidx.annotation.RequiresApi(30)
  private void verifyViewerTrash(MediaItem copy) throws Exception {
    String savedSession = app.repository.writeSession(Collections.singletonList(copy));
    viewer =
        (ViewerActivity)
            startActivitySync(
                new Intent(app, ViewerActivity.class)
                    .putExtra("session", savedSession)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    ImageView trash = (ImageView) field(viewer, "trashButton");
    waitFor(() -> ui(trash::isShown), "trash control is available for a saved copy");
    runOnMainSync(trash::performClick);
    try {
      Dialog first = (Dialog) field(viewer, "removalDialog");
      check(first != null && ui(first::isShowing) && app.repository.savedKeys().contains(copy.key),
          "the trash control shows an app confirmation before removing anything");
      pressLabel(first.getWindow().getDecorView(), viewer.getString(R.string.cancel));
      check(app.repository.savedKeys().contains(copy.key) && !ui(viewer::isFinishing),
          "cancel keeps the saved copy and its viewer open");
      runOnMainSync(trash::performClick);
      Dialog confirmation = (Dialog) field(viewer, "removalDialog");
      pressLabel(confirmation.getWindow().getDecorView(), viewer.getString(R.string.move_to_trash));
      waitFor(
          () -> !app.repository.savedKeys().contains(copy.key),
          "app confirmation moves the saved copy to trash without a second prompt");
      waitFor(
          () -> ui(viewer::isFinishing), "viewer closes when its only saved item moves to trash");
    } finally {
      toggleTrash(app, copy, false);
      runOnMainSync(viewer::finish);
      viewer = null;
    }
  }

  void pressLabel(View root, String label) throws Exception {
    check(
        ui(() -> {
          ArrayList<View> matches = new ArrayList<>();
          root.findViewsWithText(matches, label,
              View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
          for (View v : matches) {
            if (v.isClickable() && v.isShown() && v.performClick()) return true;
          }
          return false;
        }),
        "visible control responds to " + label);
  }

  private void verifyTransport(ExoPlayer player) throws Exception {
    ImageView play = (ImageView) field(viewer, "play");
    check(ui(() -> {
      RippleDrawable button = (RippleDrawable) play.getBackground();
      GradientDrawable circle = (GradientDrawable) button.getDrawable(0);
      int accent = Ui.colors(AppAppearance.wrap(viewer.getApplicationContext())).accent();
      return circle.getColor().getDefaultColor() == accent;
    }), "playback button uses the selected app theme accent");
    ImageView volume = (ImageView) field(viewer, "volume");
    runOnMainSync(volume::performClick);
    check(ui(() -> player.getVolume() == 0), "volume button mutes this player");
    runOnMainSync(volume::performClick);
    check(ui(() -> player.getVolume() == 1), "volume button restores video sound");
    LinearLayout timeline = (LinearLayout) field(viewer, "timeline");
    check(ui(() -> ((LinearLayout) timeline.getChildAt(2)).getChildCount() == 3),
        "the transport row has only speed, playback, and sound controls");
  }

  private void verifyEdgeResistance(GestureStage stage, int sign, int expectedIndex) throws Exception {
    float x = ui(() -> stage.getWidth() * .5f), y = ui(() -> stage.getHeight() * .46f);
    float dx = x * .65f * sign;
    long t = SystemClock.uptimeMillis();
    event(stage, t, t, MotionEvent.ACTION_DOWN, x, y);
    event(stage, t, t + 75, MotionEvent.ACTION_MOVE, x + dx, y);
    check(ui(() -> {
      float moved = stage.media.getTranslationX() * sign;
      return moved > 0 && moved < Math.abs(dx)
          && !stage.previousPreview.isShown() && !stage.nextPreview.isShown();
    }), "dragging past edge " + expectedIndex + " resists the pull");
    event(stage, t, t + 95, MotionEvent.ACTION_UP, x + dx, y);
    waitFor(() -> ui(() -> stage.media.getTranslationX() == 0
        && (int) field(viewer, "index") == expectedIndex),
        "edge " + expectedIndex + " returns to the same media");
  }

  private void verifyViewerControls(GestureStage stage) throws Exception {
    View details = (View) field(viewer, "top"), actions = (View) field(viewer, "bottom");
    float[] position = ui(() -> {
      if ((boolean) field(viewer, "controls")) stage.performClick();
      stage.performClick();
      int[] origin = new int[2];
      stage.getLocationInWindow(origin);
      return new float[] {origin[0] + stage.getWidth() * .82f,
          origin[0] + stage.getWidth() * .15f, origin[1] + stage.getHeight() * .5f};
    });
    long down = SystemClock.uptimeMillis();
    viewerTouch(down, MotionEvent.ACTION_DOWN, position[0], position[2]);
    viewerTouch(down, MotionEvent.ACTION_MOVE, position[1], position[2]);
    check(ui(() -> Math.abs(stage.media.getTranslationX()) > 10),
        "the activity dispatches the swipe to the viewer");
    pause(4250);
    check(ui(() -> details.isShown() && actions.isShown()),
        "open controls stay visible while a swipe is held beyond the timeout");
    viewerTouch(down, MotionEvent.ACTION_UP, position[1], position[2]);
    waitFor(() -> ui(() -> (int) field(viewer, "index") == 1),
        "the open-controls swipe advances from the photo to the video");
    check(ui(() -> details.isShown() && actions.isShown()),
        "open controls stay visible after the swipe changes media");
    waitFor(() -> ui(() -> details.getVisibility() == View.GONE && actions.getVisibility() == View.GONE),
        "the video controls hide after inactivity");

    swipe(stage, stage.getWidth() * .18f, stage.getHeight() * .5f,
        stage.getWidth() * .85f, stage.getHeight() * .5f);
    waitFor(() -> ui(() -> (int) field(viewer, "index") == 0),
        "the hidden-controls swipe returns to the photo");
    check(ui(() -> details.getVisibility() == View.GONE && actions.getVisibility() == View.GONE),
        "hidden controls stay hidden after the swipe changes media");
    long tap = SystemClock.uptimeMillis();
    float center = (position[0] + position[1]) / 2;
    viewerTouch(tap, MotionEvent.ACTION_DOWN, center, position[2]);
    viewerTouch(tap, MotionEvent.ACTION_UP, center, position[2]);
    waitFor(() -> ui(() -> details.isShown() && actions.isShown()),
        "tapping the photo shows both control bars");
    waitFor(() -> ui(() -> details.getVisibility() == View.GONE && actions.getVisibility() == View.GONE),
        "the photo controls also hide after inactivity");
  }

  private void viewerTouch(long down, int action, float x, float y) throws Exception {
    ui(() -> {
      MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
      event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      try {
        viewer.dispatchTouchEvent(event);
      } finally {
        event.recycle();
      }
      return null;
    });
  }

  private void verifyPageTracking(GestureStage stage) throws Exception {
    waitFor(() -> ui(() -> stage.nextPreview.getDrawable() instanceof BitmapDrawable),
        "neighboring video has a preloaded preview");
    float x = ui(() -> stage.getWidth() * .7f), y = ui(() -> stage.getHeight() * .46f);
    float dx = -x * .55f;
    long t = SystemClock.uptimeMillis();
    event(stage, t, t, MotionEvent.ACTION_DOWN, x, y);
    event(stage, t, t + 70, MotionEvent.ACTION_MOVE, x + dx, y);
    check(ui(() -> stage.nextPreview.isShown()
        && Math.abs(stage.media.getTranslationX() - dx) < 2
        && Math.abs(stage.nextPreview.getTranslationX() - stage.media.getTranslationX()
            - stage.getWidth() - Ui.dp(stage.getContext(), 10)) < 2
        && (int) field(viewer, "index") == 0),
        "photo and video preview follow the finger with a 10dp gap before release");
    event(stage, t, t + 90, MotionEvent.ACTION_CANCEL, x + dx, y);
    waitFor(() -> ui(() -> stage.media.getTranslationX() == 0 && !stage.nextPreview.isShown()),
        "canceling a swipe returns to the current item");
  }

  @androidx.annotation.RequiresApi(30)
  private void verifyTrashCycle(MediaItem original, MediaItem copy) throws Exception {
    toggleTrash(app, copy, true);
    try {
      check(
          app.repository.saved().stream().noneMatch(item -> copy.key.equals(item.key)),
          "trashed " + copy.mime + " is hidden in Saved");
      check(
          !app.repository.savedKeys().contains(copy.key), "trashed media has no saved border key");
      toggleTrash(app, copy, false);
      check(
          app.repository.saved().stream()
              .anyMatch(item -> copy.uri.equals(item.uri) && copy.key.equals(item.key)),
          "restore returns the same indexed media URI");
      check(app.repository.savedKeys().contains(copy.key), "restore returns the saved border key");
      toggleTrash(app, copy, true);
      check(
          copy.uri.equals(app.repository.save(original).uri),
          "saving again restores a trashed copy without duplication");
    } finally {
      toggleTrash(app, copy, false);
    }
  }

  @androidx.annotation.RequiresApi(30)
  static void toggleTrash(SaverApp app, MediaItem item, boolean trashed) {
    ContentValues values = new ContentValues();
    values.put(MediaStore.MediaColumns.IS_TRASHED, trashed ? 1 : 0);
    Bundle args = new Bundle();
    args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
    if (app.getContentResolver().update(item.uri, values, args) != 1) {
      throw new AssertionError("Test could not change the MediaStore trash flag");
    }
  }

  private void storageChecks(Bundle result) {
    try {
      app = (SaverApp) getTargetContext().getApplicationContext();
      int source = Integer.parseInt(options.getString("source", "0"));
      int expectedImages = Integer.parseInt(options.getString("images", "6"));
      int expectedVideos = Integer.parseInt(options.getString("videos", "2"));
      check(app.repository.connected(source), "real Android folder grant is persisted");
      Uri tree = app.repository.tree(source);
      String root = options.getString("root");
      if (root != null) {
        check(DocumentsContract.getTreeDocumentId(tree).equals("primary:" + root),
            "the actual Android tree is " + root);
      }
      List<MediaItem> statuses = app.repository.statuses(source);
      if (WhatsAppFolders.isSharedRoot(tree)) {
        check(app.repository.connected(1 - source),
            "the shared tree is accepted for the other WhatsApp variant");
        String packageName = source == 0 ? "com.whatsapp" : "com.whatsapp.w4b";
        check(statuses.stream().allMatch(item -> DocumentsContract.getDocumentId(item.uri)
                .contains("Android/media/" + packageName + "/")),
            "the shared tree only returns statuses from " + packageName);
      } else {
        try {
          app.repository.connect(1 - source, tree);
          check(false, "scope rejects WhatsApp folders belonging to the other variant");
        } catch (java.io.IOException expected) {
          check(true, "scope rejects WhatsApp folders belonging to the other variant");
        }
      }
      long images = statuses.stream().filter(i -> !i.video).count();
      long videos = statuses.stream().filter(i -> i.video).count();
      check(
          images == expectedImages && videos == expectedVideos,
          "all expected images and videos are discovered: " + images + "/" + videos);
      if (source == 0) {
        for (String account : new String[] {"1002", "1007"}) {
          boolean found = false;
          for (MediaItem item : statuses) {
            if (android.provider.DocumentsContract.getDocumentId(item.uri)
                .contains("/accounts/" + account + "/Media/.Statuses/")) found = true;
          }
          check(
              found,
              "statuses from account " + account + " are readable without choosing that account");
        }
        check(
            statuses.stream().anyMatch(i -> i.name.equals("status1.jpg")),
            "legacy Media/.Statuses remains readable beside account folders");
      }
      for (MediaItem item : statuses) {
        try (InputStream in = app.getContentResolver().openInputStream(item.uri)) {
          check(in != null && in.read() >= 0, "discovered status is readable: " + item.name);
        }
      }
      for (int i = 1; i < statuses.size(); i++)
        check(
            statuses.get(i - 1).modified >= statuses.get(i).modified,
            "statuses are ordered newest first");
      result.putString("stream", report.toString());
      finish(Activity.RESULT_OK, result);
    } catch (Throwable e) {
      result.putString("stream", report + "FAIL " + android.util.Log.getStackTraceString(e));
      finish(Activity.RESULT_CANCELED, result);
    }
  }
}
