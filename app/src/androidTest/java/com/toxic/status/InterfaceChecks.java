package com.toxic.status;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * Real touch events and Android resource resolution; fixtures are granted through the system
 * picker.
 */
final class InterfaceChecks {
  private final SmokeInstrumentation runner;

  InterfaceChecks(SmokeInstrumentation runner) {
    this.runner = runner;
  }

  private void runOnMainSync(Runnable action) {
    runner.runOnMainSync(action);
  }

  private Context getTargetContext() {
    return runner.getTargetContext();
  }

  private Activity startActivitySync(Intent intent) {
    return runner.startActivitySync(intent);
  }

  private void sendPointerSync(MotionEvent event) {
    runner.sendPointerSync(event);
  }

  private void finish(int code, Bundle output) {
    runner.finish(code, output);
  }

  private final StringBuilder report = new StringBuilder();
  private SaverApp app;
  private MainActivity activity;
  private MediaItem exported;
  private String originalTree;
  private SharedPreferences storage;

  private void check(boolean okay, String message) {
    if (!okay) throw new AssertionError(message);
    report.append("PASS ").append(message).append('\n');
    android.util.Log.i("StatusChecks", message);
  }

  private Object field(Object target, String name) throws Exception {
    Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(target);
  }

  private <T> T ui(Callable<T> callback) throws Exception {
    Object[] result = new Object[2];
    runOnMainSync(
        () -> {
          try {
            result[0] = callback.call();
          } catch (Throwable e) {
            result[1] = e;
          }
        });
    if (result[1] != null) throw new RuntimeException((Throwable) result[1]);
    return (T) result[0];
  }

  private void until(Callable<Boolean> condition, String message) throws Exception {
    for (int i = 0; i < 600; i++) {
      if (condition.call()) {
        check(true, message);
        return;
      }
      SystemClock.sleep(100);
    }
    check(false, message);
  }

  private Object page(int index) throws Exception {
    return ((Object[]) field(activity, "pages"))[index];
  }

  private RecyclerView grid(int index) throws Exception {
    return (RecyclerView) field(page(index), "grid");
  }

  private void refresh() throws Exception {
    ui(
        () -> {
          Method m = MainActivity.class.getDeclaredMethod("refresh");
          m.setAccessible(true);
          m.invoke(activity);
          return null;
        });
    until(() -> ui(() -> !(Boolean) field(activity, "loading")), "gallery refresh completes");
  }

  private void swipe(ViewPager2 pager, boolean left) throws Exception {
    int[] xy = new int[2];
    ui(
        () -> {
          pager.getLocationOnScreen(xy);
          return null;
        });
    float x0 = xy[0] + pager.getWidth() * (left ? .82f : .18f);
    float x1 = xy[0] + pager.getWidth() * (left ? .18f : .82f);
    float y = xy[1] + Math.min(pager.getHeight() * .5f, 360);
    long down = SystemClock.uptimeMillis();
    for (int i = 0; i <= 12; i++) {
      int action = i == 0 ? MotionEvent.ACTION_DOWN
          : i == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
      touch(down, action, x0 + (x1 - x0) * i / 12, y);
      SystemClock.sleep(28);
    }
    SystemClock.sleep(800);
  }

  void runMediaUi() {
    Bundle output = new Bundle();
    int result = Activity.RESULT_OK;
    try {
      app = (SaverApp) getTargetContext().getApplicationContext();
      activity =
          (MainActivity)
              startActivitySync(
                  new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      until(
          () -> ui(() -> thumbnailVisible(0)),
          "authorized WhatsApp photo visibly loads in the two-column grid");
      List<MediaItem> photos = (List<MediaItem>) field(page(0), "items");
      exported = app.repository.save(photos.get(0));
      refresh();
      until(() -> ui(this::firstPhotoHasBorder), "saved status gains a green border");
      if (Build.VERSION.SDK_INT >= 30) {
        int savedCount = ui(() -> grid(2).getAdapter().getItemCount());
        SmokeInstrumentation.toggleTrash(app, exported, true);
        until(
            () ->
                ui(
                    () ->
                        grid(2).getAdapter().getItemCount() == savedCount - 1
                            && !firstPhotoHasBorder()),
            "trash removes the saved row and border without opening the app again");
        SmokeInstrumentation.toggleTrash(app, exported, false);
        until(
            () ->
                ui(
                    () ->
                        grid(2).getAdapter().getItemCount() == savedCount && firstPhotoHasBorder()),
            "restore returns the saved row and border without opening the app again");
      }
      ViewPager2 pager = (ViewPager2) field(activity, "pager");
      runOnMainSync(() -> pager.setCurrentItem(1, false));
      until(
          () -> ui(() -> thumbnailVisible(1)), "authorized WhatsApp video thumbnail visibly loads");
      verifyBatchSelection(pager);
      verifyGridSettings(pager);
    } catch (Throwable e) {
      report.append("FAIL ").append(android.util.Log.getStackTraceString(e));
      result = Activity.RESULT_CANCELED;
    } finally {
      if (app != null && exported != null) {
        try {
          if (Build.VERSION.SDK_INT >= 30) SmokeInstrumentation.toggleTrash(app, exported, false);
          app.repository.deleteSaved(exported);
        } catch (Exception ignored) {
        }
      }
      if (activity != null) runOnMainSync(activity::finish);
    }
    output.putString("stream", report.toString());
    finish(result, output);
  }

  private void verifyBatchSelection(ViewPager2 pager) throws Exception {
    Set<String> initiallySaved = app.repository.savedKeys();
    View[] tabButtons = (View[]) field(activity, "tabButtons");
    TextView save = (TextView) field(activity, "batchAction");
    runOnMainSync(tabButtons[0]::performClick);
    until(() -> ui(() -> pager.getCurrentItem() == 0 && pager.getScrollState() == ViewPager2.SCROLL_STATE_IDLE
        && grid(0).findViewHolderForAdapterPosition(3) != null),
        "selection test can see two gallery rows");
    try {
      View first = ui(() -> grid(0).findViewHolderForAdapterPosition(1).itemView);
      View second = ui(() -> grid(0).findViewHolderForAdapterPosition(2).itemView);
      View sameColumn = ui(() -> grid(0).findViewHolderForAdapterPosition(3).itemView);
      float[] a = center(first), b = center(sameColumn);
      long down = SystemClock.uptimeMillis();
      touch(down, MotionEvent.ACTION_DOWN, a[0], a[1]);
      try {
        until(() -> ui(() -> (boolean) field(activity, "selecting")) && selectionCount() == 1,
            "long press starts selection and marks the held media");
        drag(down, a, b);
        until(() -> ui(() -> second.isSelected() && sameColumn.isSelected()) && selectionCount() == 3,
            "the drag to the fourth card selects both cards before it in the range");
        drag(down, b, a);
        until(() -> ui(() -> first.isSelected() && !second.isSelected() && !sameColumn.isSelected())
                && selectionCount() == 1,
            "reversing the drag deselects thumbnails beyond the current endpoint");
        drag(down, a, b);
      } finally {
        touch(down, MotionEvent.ACTION_UP, a[0], b[1]);
      }
      until(() -> ui(() -> second.isSelected() && sameColumn.isSelected()) && selectionCount() == 3,
          "the range still excludes the already saved photo");
      int count = selectionCount();
      runOnMainSync(second::performClick);
      until(() -> ui(() -> !second.isSelected()) && selectionCount() == count - 1,
          "tapping a selected card removes it from the batch");
      runOnMainSync(second::performClick);
      until(() -> selectionCount() == count, "tapping again adds the card back");
      runOnMainSync(tabButtons[1]::performClick);
      until(() -> ui(() -> pager.getCurrentItem() == 1 && grid(1).findViewHolderForAdapterPosition(0) != null),
          "selection stays active while opening Videos");
      View clip = ui(() -> grid(1).findViewHolderForAdapterPosition(0).itemView);
      runOnMainSync(clip::performClick);
      until(() -> selectionCount() == count + 1, "the same batch contains photos and a video");
      Set<String> expected = ui(() -> new HashSet<>((Set<String>) field(activity, "selectedKeys")));
      runOnMainSync(save::performClick);
      until(() -> app.repository.savedKeys().containsAll(expected)
          && ui(() -> !(boolean) field(activity, "selecting")),
          "one Save action writes the batch and closes selection");
      check(app.repository.saved().stream().filter(item -> expected.contains(item.key)).count()
          == expected.size(), "batch saving creates a single saved copy per selected item");
      verifyBatchRemoval(pager);
    } finally {
      for (MediaItem copy : app.repository.saved()) {
        if (!initiallySaved.contains(copy.key)) app.repository.deleteSaved(copy);
      }
    }
  }

  private void verifyBatchRemoval(ViewPager2 pager) throws Exception {
    ui(() -> {
      pager.setCurrentItem(2, false);
      grid(2).scrollToPosition(0);
      return null;
    });
    until(() -> ui(() -> pager.getCurrentItem() == 2
            && pager.getScrollState() == ViewPager2.SCROLL_STATE_IDLE
            && activity.hasWindowFocus() && (int) field(activity, "tab") == 2
            && grid(2).findViewHolderForAdapterPosition(3) != null),
        "Saved opens with several copies available for batch removal");
    runner.waitForIdleSync();
    SystemClock.sleep(350);
    List<MediaItem> copies = ui(() -> (List<MediaItem>) field(page(2), "items"));
    View first = ui(() -> grid(2).findViewHolderForAdapterPosition(0).itemView);
    View second = ui(() -> grid(2).findViewHolderForAdapterPosition(1).itemView);
    View third = ui(() -> grid(2).findViewHolderForAdapterPosition(2).itemView);
    View fourth = ui(() -> grid(2).findViewHolderForAdapterPosition(3).itemView);
    float[] start = center(first), nextRow = center(third), right = center(second);
    float[] withinFirst = {start[0] - ui(first::getWidth) / 4f, start[1]};
    check(ui(() -> {
      Rect visible = new Rect();
      return first.getGlobalVisibleRect(visible)
          && visible.contains(Math.round(start[0]), Math.round(start[1]));
    }), "the long press targets the visible center of the actual Saved thumbnail");
    long down = SystemClock.uptimeMillis();
    touch(down, MotionEvent.ACTION_DOWN, start[0], start[1]);
    try {
      until(() -> ui(() -> (boolean) field(activity, "selecting")
              && ((Set<?>) field(activity, "selectedKeys")).contains(copies.get(0).key))
              && selectionCount() == 1,
          "a long press on a Saved thumbnail starts removal selection");
      drag(down, start, withinFirst);
      check(selectionCount() == 1 && ui(() -> first.isSelected() && !second.isSelected()),
          "dragging within the first card leaves its neighbor unselected");
      drag(down, withinFirst, nextRow);
      until(() -> selectionCount() == 3
              && ui(() -> first.isSelected() && second.isSelected()
                  && third.isSelected() && !fourth.isSelected()),
          "the first card of the next row completes the previous row only");
      drag(down, nextRow, start);
      until(() -> selectionCount() == 1
              && ui(() -> !second.isSelected() && !third.isSelected() && !fourth.isSelected()),
          "reversing in Saved leaves the retracted copies alone");
      drag(down, start, right);
      until(() -> selectionCount() == 2, "a sweep across the first row chooses exactly two copies");
    } finally {
      touch(down, MotionEvent.ACTION_UP, right[0], right[1]);
    }

    List<MediaItem> chosen = copies.subList(0, 2);
    Set<String> originalKeys = app.repository.savedKeys();
    TextView remove = (TextView) field(activity, "batchAction");
    check(activity.getString(R.string.batch_remove_action).contentEquals(ui(remove::getText)),
        "Saved selection exposes Delete on its toolbar");
    runOnMainSync(remove::performClick);
    Dialog confirmation = (Dialog) field(activity, "batchRemovalDialog");
    check(confirmation != null && originalKeys.equals(app.repository.savedKeys()),
        "opening the batch confirmation keeps all media in place");
    runner.pressLabel(confirmation.getWindow().getDecorView(), activity.getString(R.string.cancel));
    check(selectionCount() == 2 && originalKeys.equals(app.repository.savedKeys()),
        "cancelling the batch confirmation keeps the files and selection");
    runOnMainSync(remove::performClick);
    confirmation = (Dialog) field(activity, "batchRemovalDialog");
    boolean trash = chosen.stream().allMatch(StatusRepository::supportsTrash);
    Set<String> remaining = new HashSet<>(originalKeys);
    for (MediaItem item : chosen) remaining.remove(item.key);
    try {
      runner.pressLabel(confirmation.getWindow().getDecorView(), activity.getString(trash
          ? R.string.move_to_trash : R.string.batch_remove_action));
      until(() -> remaining.equals(app.repository.savedKeys())
              && ui(() -> grid(2).getAdapter().getItemCount() == remaining.size()
                  && !(boolean) field(activity, "selecting")),
          "one confirmation removes only the selected copies and updates Saved immediately");
      Set<String> sources = new HashSet<>();
      for (MediaItem item : app.repository.statuses(0)) sources.add(item.key);
      for (MediaItem copy : chosen) check(sources.contains(copy.key), "original WhatsApp media is intact");
      if (trash && Build.VERSION.SDK_INT >= 30) {
        SmokeInstrumentation.toggleTrash(app, chosen.get(0), false);
        until(() -> app.repository.savedKeys().contains(chosen.get(0).key)
                && ui(() -> grid(2).getAdapter().getItemCount() == remaining.size() + 1),
            "restoring a batch-trashed copy puts it back in Saved");
      }
    } finally {
      if (trash && Build.VERSION.SDK_INT >= 30) {
        for (MediaItem copy : chosen) SmokeInstrumentation.toggleTrash(app, copy, false);
      }
    }
  }

  private void drag(long down, float[] from, float[] to) {
    for (int i = 1; i <= 10; i++) {
      touch(down, MotionEvent.ACTION_MOVE,
          from[0] + (to[0] - from[0]) * i / 10, from[1] + (to[1] - from[1]) * i / 10);
      SystemClock.sleep(25);
    }
  }

  private void verifyGridSettings(ViewPager2 pager) throws Exception {
    GridAppearance starting = GridAppearance.read(activity);
    GridSettingsActivity settings = (GridSettingsActivity) startActivitySync(
        new Intent(activity, GridSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    try {
      TextView[] columns = (TextView[]) field(settings, "columns");
      TextView[] corners = (TextView[]) field(settings, "corners");
      TextView[] crop = (TextView[]) field(settings, "crop");
      runOnMainSync(() -> {
        columns[2].performClick();
        corners[1].performClick();
        crop[1].performClick();
      });
      check(GridAppearance.read(activity).equals(new GridAppearance(4, false, true)),
          "grid settings persist all three choices");
      ViewGroup preview = (ViewGroup) field(settings, "samples");
      until(() -> ui(() -> {
        if (preview.getChildCount() != 4) return false;
        ImageView icon = (ImageView) ((ViewGroup) preview.getChildAt(0)).getChildAt(0);
        RectF pixels = new RectF(icon.getDrawable().getBounds());
        icon.getImageMatrix().mapRect(pixels);
        return pixels.width() >= Ui.dp(settings, 25);
      }), "the four-column preview keeps the icon at least 25dp wide");
      runOnMainSync(settings::finish);
      runOnMainSync(() -> pager.setCurrentItem(0, false));
      until(() -> ui(() -> {
        for (int i = 0; i < 3; i++) {
          if (((GridLayoutManager) grid(i).getLayoutManager()).getSpanCount() != 4) return false;
        }
        RecyclerView.ViewHolder holder = grid(0).findViewHolderForAdapterPosition(0);
        if (holder == null) return false;
        View card = holder.itemView;
        return card.getWidth() > 0 && card.getWidth() == card.getHeight()
            && ((GradientDrawable) card.getBackground()).getCornerRadius() == 0;
      }), "all tabs use four columns and gallery thumbnails are square with sharp corners");
    } finally {
      starting.save(activity);
      runOnMainSync(settings::finish);
    }
  }

  private int selectionCount() throws Exception {
    return ui(() -> ((Set<?>) field(activity, "selectedKeys")).size());
  }

  private float[] center(View card) throws Exception {
    return ui(() -> {
      int[] xy = new int[2];
      card.getLocationOnScreen(xy);
      return new float[] {xy[0] + card.getWidth() / 2f, xy[1] + card.getHeight() / 2f};
    });
  }

  private void touch(long down, int action, float x, float y) {
    MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
    event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    sendPointerSync(event);
    event.recycle();
  }

  private boolean thumbnailVisible(int pageIndex) throws Exception {
    RecyclerView.ViewHolder holder = grid(pageIndex).findViewHolderForAdapterPosition(0);
    if (holder == null) return false;
    ImageView preview = (ImageView) field(holder, "preview");
    return preview.isShown()
        && preview.getWidth() > 0
        && preview.getAlpha() == 1
        && preview.getDrawable() instanceof BitmapDrawable;
  }

  private boolean firstPhotoHasBorder() throws Exception {
    RecyclerView.ViewHolder holder = grid(0).findViewHolderForAdapterPosition(0);
    return holder != null && holder.itemView.getForeground() != null;
  }

  void run() {
    runner.waitForIdleSync();
    Bundle output = new Bundle();
    int result = Activity.RESULT_OK;
    try {
      app = (SaverApp) getTargetContext().getApplicationContext();
      storage = app.getSharedPreferences("storage", Context.MODE_PRIVATE);
      originalTree = storage.getString("tree0", null);
      check(
          originalTree != null && app.repository.connected(0),
          "real WhatsApp parent permission is present");
      check(
          AppLanguages.selected(app).isEmpty(),
          "fresh install follows device language without a language prompt");
      String[] codes = {"en", "pt", "fr", "de", "it", "es", "ar", "zh", "ru", "tr", "hi", "id"};
      String[] images = {
        "Images",
        "Imagens",
        "Images",
        "Bilder",
        "Immagini",
        "Imágenes",
        "الصور",
        "图片",
        "Фото",
        "Görseller",
        "तस्वीरें",
        "Gambar"
      };
      String[] updates = {
        "Updates", "Atualizações", "Actus", "Aktuelles", "Aggiornamenti", "Novedades",
        "التحديثات", "更新", "Актуальное", "Güncellemeler", "अपडेट", "Pembaruan"
      };
      String[] addStatus = {
        "Add status", "Adicionar status", "Ajouter un statut", "Status hinzufügen", "Aggiungi stato",
        "Añadir estado", "إضافة حالة", "添加动态", "Добавить статус", "Durum ekle", "स्टेटस जोड़ें",
        "Tambah status"
      };
      for (int i = 0; i < codes.length; i++) {
        Configuration config = new Configuration(app.getResources().getConfiguration());
        config.setLocales(LocaleList.forLanguageTags(codes[i]));
        Context localized = app.createConfigurationContext(config);
        check(
            images[i].equals(localized.getString(R.string.tab_images)),
            "Android resolves the " + codes[i] + " translation");
        check(updates[i].equals(localized.getString(R.string.tutorial_updates))
                && addStatus[i].equals(localized.getString(R.string.tutorial_add_status)),
            "Android resolves both labels in the status illustration for " + codes[i]);
        if (codes[i].equals("pt")) {
          check("Retrato".equals(localized.getString(R.string.grid_portrait)),
              "the Portuguese portrait option has no extra qualifier");
        }
        String brightness = localized.getString(R.string.brightness_value, 55);
        check(brightness.contains("%"), "localized brightness format is valid for " + codes[i]);
      }
      activity =
          (MainActivity)
              startActivitySync(
                  new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      until(() -> ui(() -> grid(0).getAdapter().getItemCount() >= 8), "multi-row image grid loads");
      until(
          () ->
              ui(
                  () -> {
                    RecyclerView.ViewHolder first = grid(0).findViewHolderForAdapterPosition(0);
                    if (first == null) return false;
                    ImageView preview = (ImageView) field(first, "preview");
                    return preview.isShown()
                        && preview.getWidth() > 0
                        && preview.getAlpha() == 1
                        && preview.getDrawable() instanceof BitmapDrawable;
                  }),
          "image thumbnail draws in the classic grid");
      check(
          ui(() -> activity.getResources().getConfiguration().getLocales().get(0).getLanguage())
              .equals(
                  android.content.res.Resources.getSystem()
                      .getConfiguration()
                      .getLocales()
                      .get(0)
                      .getLanguage()),
          "first screen uses the actual device language");
      ViewPager2 pager = (ViewPager2) field(activity, "pager");
      swipe(pager, true);
      until(() -> ui(() -> pager.getCurrentItem() == 1), "left swipe opens Videos");
      until(() -> ui(() -> grid(1).getChildCount() > 0), "video thumbnails load");
      RecyclerView.ViewHolder videoHolder = ui(() -> grid(1).findViewHolderForAdapterPosition(0));
      ImageView videoPreview = (ImageView) field(videoHolder, "preview");
      until(
          () ->
              ui(
                  () ->
                      videoPreview.isShown()
                          && videoPreview.getAlpha() == 1
                          && videoPreview.getDrawable() instanceof BitmapDrawable),
          "video thumbnail draws in the grid");
      TextView duration = (TextView) field(videoHolder, "duration");
      until(() -> ui(() -> duration.getVisibility() == View.VISIBLE), "video duration is visible");
      List<MediaItem> videos = (List<MediaItem>) field(page(1), "items");
      MediaMetadataRetriever reader = new MediaMetadataRetriever();
      reader.setDataSource(app, videos.get(0).uri);
      String expected =
          Ui.time(
              Long.parseLong(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
      reader.release();
      check(
          expected.equals(ui(() -> duration.getText().toString())),
          "thumbnail duration matches the real media metadata");
      check(
          ui(
              () ->
                  duration.getRight() > videoHolder.itemView.getWidth() * .7f
                      && duration.getBottom() > videoHolder.itemView.getHeight() * .8f),
          "duration sits in the lower right corner");
      swipe(pager, true);
      until(() -> ui(() -> pager.getCurrentItem() == 2), "second left swipe opens Saved");
      swipe(pager, false);
      until(() -> ui(() -> pager.getCurrentItem() == 1), "right swipe returns to Videos");
      swipe(pager, false);
      until(() -> ui(() -> pager.getCurrentItem() == 0), "right swipe returns to Images");
      ui(
          () -> {
            grid(0).scrollToPosition(8);
            return null;
          });
      SystemClock.sleep(500);
      int first =
          ui(
              () ->
                  ((LinearLayoutManager) grid(0).getLayoutManager())
                      .findFirstVisibleItemPosition());
      swipe(pager, true);
      swipe(pager, false);
      check(
          first
              == ui(
                  () ->
                      ((LinearLayoutManager) grid(0).getLayoutManager())
                          .findFirstVisibleItemPosition()),
          "each tab keeps its vertical scroll position");
      ui(
          () -> {
            grid(0).scrollToPosition(0);
            return null;
          });
      SystemClock.sleep(500);
      List<MediaItem> photos = (List<MediaItem>) field(page(0), "items");
      exported = app.repository.save(photos.get(0));
      refresh();
      until(
          () -> ui(() -> grid(0).findViewHolderForAdapterPosition(0) != null),
          "saved image remains in its original grid position");
      RecyclerView.ViewHolder photoHolder = ui(() -> grid(0).findViewHolderForAdapterPosition(0));
      check(
          ui(() -> photoHolder.itemView.getForeground() != null),
          "saved status has a green border");
      check(
          ui(() -> ((View) field(photoHolder, "selectionMark")).getVisibility() != View.VISIBLE),
          "saved status adds no badge, checkmark or label");
      if (Build.VERSION.SDK_INT >= 30) {
        int countBeforeTrash = ui(() -> grid(2).getAdapter().getItemCount());
        SmokeInstrumentation.toggleTrash(app, exported, true);
        until(
            () ->
                ui(
                    () ->
                        grid(2).getAdapter().getItemCount() == countBeforeTrash - 1
                            && grid(0).findViewHolderForAdapterPosition(0).itemView.getForeground()
                                == null),
            "external trash hides the saved row and its image border automatically");
        SmokeInstrumentation.toggleTrash(app, exported, false);
        until(
            () ->
                ui(
                    () ->
                        grid(2).getAdapter().getItemCount() == countBeforeTrash
                            && grid(0).findViewHolderForAdapterPosition(0).itemView.getForeground()
                                != null),
            "external restore brings back the saved row and border automatically");
      }
      app.repository.deleteSaved(exported);
      exported = null;
      refresh();
      check(
          ui(() -> grid(0).findViewHolderForAdapterPosition(0).itemView.getForeground() == null),
          "border disappears when the saved copy is deleted");
      storage.edit().remove("tree0").commit();
      refresh();
      swipe(pager, true);
      until(
          () -> ui(() -> pager.getCurrentItem() == 1),
          "swiping also works on the empty access screen");
      swipe(pager, true);
      until(
          () -> ui(() -> pager.getCurrentItem() == 2),
          "empty tabs remain connected by swipe navigation");
      check(true, "all interface checks completed");
      output.putString("stream", report.toString());
    } catch (Throwable e) {
      output.putString("stream", report + "FAIL " + android.util.Log.getStackTraceString(e));
      result = Activity.RESULT_CANCELED;
    } finally {
      if (storage != null && originalTree != null)
        storage.edit().putString("tree0", originalTree).commit();
      if (app != null && exported != null)
        try {
          if (Build.VERSION.SDK_INT >= 30) SmokeInstrumentation.toggleTrash(app, exported, false);
          app.repository.deleteSaved(exported);
        } catch (Exception ignored) {
        }
      if (activity != null) runOnMainSync(activity::finish);
    }
    finish(result, output);
  }
}
