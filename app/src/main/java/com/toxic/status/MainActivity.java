package com.toxic.status;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.viewpager2.widget.ViewPager2;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class MainActivity extends Activity {
  private SaverApp app;
  private int source, tab, generation, pickerSource;
  private boolean loading,
      opening,
      checkingFolder,
      sourceConnected,
      hasLoaded,
      restoreScroll = true;
  private String loadError;
  private List<MediaItem> statuses = new ArrayList<>(), saved = new ArrayList<>();
  private Set<String> savedKeys = new HashSet<>();
  private final Set<String> selectedKeys = new HashSet<>();
  private boolean selecting, batchSaving;
  private OnBackInvokedCallback selectionBack;
  private final Parcelable[] positions = new Parcelable[3];
  private final TextView[] tabs = new TextView[3];
  private final LinearLayout[] tabButtons = new LinearLayout[3];
  private final ImageView[] tabIcons = new ImageView[3];
  private static final String[] TAB_ICONS = {"image", "video", "saved"};
  private final MediaPage[] pages = new MediaPage[3];
  private LinearLayout root, normalHeader, selectionHeader;
  private ImageView selectAction, closeSelection;
  private Ui.Palette colors;
  private TextView sourceTitle, sourceState, selectionCount, batchSave;
  private View tabIndicator;
  private float tabIndicatorPosition;
  private ContentObserver mediaChanges;
  private final Runnable refreshAfterMediaChange = this::refreshSavedItems;
  private ViewPager2 pager;
  private ProgressBar progress;
  private static final int PICK_FOLDER = 101;
  private static final int BATCH_STORAGE = 102;

  @Override
  protected void attachBaseContext(Context base) {
    super.attachBaseContext(AppAppearance.wrap(AppLanguages.wrap(base)));
  }

  @Override
  public void onCreate(Bundle state) {
    if (AppAppearance.isDark(this)) setTheme(R.style.AppThemeDark);
    else setTheme(R.style.AppThemeLight);
    super.onCreate(state);
    colors = Ui.colors(this);
    app = (SaverApp) getApplication();
    mediaChanges =
        new ContentObserver(app.main) {
          @Override
          public void onChange(boolean selfChange) {
            app.main.removeCallbacks(refreshAfterMediaChange);
            app.main.postDelayed(refreshAfterMediaChange, 180);
          }
        };
    source = getPreferences(0).getInt("source", 0);
    pickerSource = source;
    if (state != null) {
      tab = state.getInt("tab");
      pickerSource = state.getInt("pickerSource", source);
      selecting = state.getBoolean("selecting") && tab != 2;
      ArrayList<String> selection = state.getStringArrayList("selection");
      if (selecting && selection != null) selectedKeys.addAll(selection);
      for (int i = 0; i < 3; i++) positions[i] = state.getParcelable("scroll" + i);
    }
    build();
  }

  @Override
  protected void onStart() {
    super.onStart();
    getContentResolver()
        .registerContentObserver(
            Uri.parse("content://" + MediaStore.AUTHORITY), true, mediaChanges);
  }

  @Override
  protected void onStop() {
    getContentResolver().unregisterContentObserver(mediaChanges);
    app.main.removeCallbacks(refreshAfterMediaChange);
    super.onStop();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (root != null) requestRefresh();
  }

  @Override
  protected void onPause() {
    for (MediaPage page : pages) if (page != null) page.dragSelection.stop();
    super.onPause();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putInt("tab", tab);
    state.putInt("pickerSource", pickerSource);
    state.putBoolean("selecting", selecting);
    if (selecting) state.putStringArrayList("selection", new ArrayList<>(selectedKeys));
    for (int i = 0; i < 3; i++) {
      positions[i] = pages[i].grid.getLayoutManager().onSaveInstanceState();
      state.putParcelable("scroll" + i, positions[i]);
    }
  }

  private int d(float value) {
    return Ui.dp(this, value);
  }

  private String sourceName() {
    return getString(source == 0 ? R.string.source_whatsapp : R.string.source_business);
  }

  private void build() {
    root = Ui.column(this);
    boolean dark = AppAppearance.isDark(this);
    Ui.systemBackground(root, colors.background(), Ui.CLASSIC_GREEN);
    setContentView(root);
    Ui.edgeToEdge(this, root, false, !dark);

    LinearLayout header = normalHeader = Ui.row(this);
    header.setBackgroundColor(Ui.CLASSIC_GREEN);
    header.setPaddingRelative(d(20), d(4), d(8), d(4));
    TextView title = Ui.text(this, getString(R.string.app_name), 21, Color.WHITE, true);
    title.setSingleLine(true);
    title.setEllipsize(android.text.TextUtils.TruncateAt.END);
    header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    selectAction = Ui.iconButton(
        this, "select", getString(R.string.select_media), Color.WHITE, Color.TRANSPARENT);
    selectAction.setVisibility(View.GONE);
    selectAction.setOnClickListener(v -> enterSelection());
    header.addView(selectAction, Ui.lp(this, 48, 48));
    ImageView theme =
        Ui.iconButton(
            this,
            dark ? "sun" : "moon",
            getString(dark ? R.string.enable_light_mode : R.string.enable_dark_mode),
            Color.WHITE,
            Color.TRANSPARENT);
    theme.setId(R.id.theme_button);
    theme.setOnClickListener(
        v -> {
          if (!Ui.animationsEnabled()) {
            AppAppearance.toggle(this);
            return;
          }
          theme.setEnabled(false);
          theme
              .animate()
              .rotationBy(18)
              .scaleX(.91f)
              .scaleY(.91f)
              .setDuration(115)
              .withEndAction(
                  () -> {
                    if (!isFinishing() && !isDestroyed()) AppAppearance.toggle(this);
                  })
              .start();
        });
    header.addView(theme, Ui.lp(this, 48, 48));
    ImageView menu =
        Ui.iconButton(
            this, "more", getString(R.string.more_options), Color.WHITE, Color.TRANSPARENT);
    menu.setOnClickListener(this::showMenu);
    header.addView(menu, Ui.lp(this, 48, 48));
    root.addView(header, Ui.lp(this, -1, 60));
    buildSelectionHeader();

    LinearLayout sourceCard = Ui.row(this);
    sourceCard.setPaddingRelative(d(10), d(9), d(14), d(9));
    Ui.ripple(sourceCard, Ui.outline(colors.surface(), colors.border(), 20, this));
    sourceCard.setFocusable(true);
    sourceCard.setOnClickListener(v -> chooseSource());
    ImageView chat = Ui.icon(this, "chat", colors.accent());
    chat.setBackground(Ui.bg(colors.tonal(), 12, this));
    chat.setPadding(d(10), d(10), d(10), d(10));
    sourceCard.addView(chat, Ui.lp(this, 42, 42));
    LinearLayout sourceLabels = Ui.column(this);
    sourceLabels.setPaddingRelative(d(12), 0, d(8), 0);
    sourceTitle = Ui.text(this, "", 15, colors.text(), true);
    sourceState = Ui.text(this, "", 12, colors.muted(), false);
    sourceTitle.setSingleLine(true);
    sourceTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
    sourceLabels.addView(sourceTitle);
    Ui.gap(sourceLabels, 4);
    sourceLabels.addView(sourceState);
    sourceCard.addView(sourceLabels, new LinearLayout.LayoutParams(0, -2, 1));
    sourceCard.addView(Ui.icon(this, "chevron", colors.muted()), Ui.lp(this, 20, 20));
    LinearLayout.LayoutParams sourceLp = Ui.lp(this, -1, -2);
    sourceLp.setMargins(d(16), d(7), d(16), d(14));
    root.addView(sourceCard, sourceLp);

    FrameLayout tabPills = new FrameLayout(this);
    tabPills.setPadding(d(4), d(4), d(4), d(4));
    tabPills.setBackground(Ui.bg(colors.card(), 19, this));
    tabIndicator = new View(this);
    tabIndicator.setBackground(Ui.bg(colors.surface(), 15, this));
    tabPills.addView(tabIndicator, new FrameLayout.LayoutParams(0, -1));
    tabIndicator.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> alignTabIndicator());
    LinearLayout tabRow = Ui.row(this);
    tabPills.addView(tabRow, new FrameLayout.LayoutParams(-1, -1));
    tabIndicatorPosition = tab;
    tabRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> alignTabIndicator());
    int[] labels = {R.string.tab_images, R.string.tab_videos, R.string.tab_saved};
    for (int i = 0; i < 3; i++) {
      int next = i;
      LinearLayout slot = Ui.row(this);
      slot.setGravity(Gravity.CENTER);
      slot.setPadding(d(4), 0, d(4), 0);
      ImageView icon = Ui.icon(this, TAB_ICONS[i], colors.muted());
      slot.addView(icon, Ui.lp(this, 18, 18));
      TextView text = Ui.text(this, getString(labels[i]), 13, colors.muted(), true);
      text.setMaxLines(2);
      text.setPaddingRelative(d(6), 0, 0, 0);
      text.setEllipsize(android.text.TextUtils.TruncateAt.END);
      text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      slot.addView(text, Ui.lp(this, -2, -2));
      slot.setContentDescription(getString(labels[i]));
      slot.setFocusable(true);
      Ui.ripple(slot, Color.TRANSPARENT, 15);
      slot.setOnClickListener(v -> {
        if (batchSaving && next == 2) return;
        pager.setCurrentItem(next, Ui.animationsEnabled());
      });
      tabs[i] = text;
      tabButtons[i] = slot;
      tabIcons[i] = icon;
      tabRow.addView(slot, new LinearLayout.LayoutParams(0, -1, 1));
    }
    LinearLayout.LayoutParams tabLp = Ui.lp(this, -1, 52);
    tabLp.setMargins(d(16), 0, d(16), d(4));
    root.addView(tabPills, tabLp);

    FrameLayout content = new FrameLayout(this);
    root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
    for (int i = 0; i < 3; i++) pages[i] = new MediaPage(i);
    pager = new ViewPager2(this);
    pager.setId(R.id.media_pager);
    pager.setOffscreenPageLimit(2);
    pager.setAdapter(
        new RecyclerView.Adapter<PagerHolder>() {
          @Override
          public PagerHolder onCreateViewHolder(ViewGroup parent, int type) {
            FrameLayout frame = new FrameLayout(MainActivity.this);
            frame.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));
            return new PagerHolder(frame);
          }

          @Override
          public void onBindViewHolder(PagerHolder holder, int position) {
            FrameLayout frame = (FrameLayout) holder.itemView;
            frame.removeAllViews();
            View page = pages[position].pullRefresh;
            if (page.getParent() != null) ((ViewGroup) page.getParent()).removeView(page);
            frame.addView(page, new FrameLayout.LayoutParams(-1, -1));
          }

          @Override
          public void onViewRecycled(PagerHolder holder) {
            ((FrameLayout) holder.itemView).removeAllViews();
          }

          @Override
          public int getItemCount() {
            return 3;
          }
        });
    pager.setCurrentItem(tab, false);
    pager.registerOnPageChangeCallback(
        new ViewPager2.OnPageChangeCallback() {
          @Override
          public void onPageSelected(int position) {
            tab = position;
            if (position == 2) clearSelection();
            updateTabs();
            updateSelectionHeader();
          }

          @Override
          public void onPageScrolled(int position, float offset, int offsetPixels) {
            tabIndicatorPosition = position + offset;
            alignTabIndicator();
          }
        });
    content.addView(pager, new FrameLayout.LayoutParams(-1, -1));
    progress = new ProgressBar(this);
    progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(colors.accent()));
    FrameLayout.LayoutParams spin =
        new FrameLayout.LayoutParams(d(24), d(24), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    spin.topMargin = d(12);
    content.addView(progress, spin);
    progress.setVisibility(View.GONE);
    showContent();
    updateSelectionMode();
  }

  private void buildSelectionHeader() {
    selectionHeader = Ui.row(this);
    selectionHeader.setBackgroundColor(Ui.CLASSIC_GREEN);
    selectionHeader.setPaddingRelative(d(6), d(4), d(14), d(4));
    closeSelection = Ui.iconButton(
        this, "close", getString(R.string.cancel), Color.WHITE, Color.TRANSPARENT);
    closeSelection.setOnClickListener(v -> clearSelection());
    selectionHeader.addView(closeSelection, Ui.lp(this, 48, 48));
    selectionCount = Ui.text(this, "", 17, Color.WHITE, true);
    selectionCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    selectionCount.setSingleLine(true);
    selectionCount.setEllipsize(android.text.TextUtils.TruncateAt.END);
    selectionHeader.addView(selectionCount, new LinearLayout.LayoutParams(0, -2, 1));
    batchSave = Ui.button(this, getString(R.string.viewer_save), true);
    batchSave.setTextColor(0xff075146);
    batchSave.setPaddingRelative(d(16), d(8), d(16), d(8));
    batchSave.setMinHeight(d(44));
    Ui.ripple(batchSave, Color.WHITE, 22);
    batchSave.setOnClickListener(v -> saveSelection());
    selectionHeader.addView(batchSave, Ui.lp(this, -2, -2));
    selectionHeader.setVisibility(View.GONE);
    root.addView(selectionHeader, Ui.lp(this, -1, 60));
  }

  private void updateSelectionHeader() {
    selectAction.setVisibility(
        tab == 2 || pages[tab].items.isEmpty() ? View.GONE : View.VISIBLE);
    selectionCount.setText(getString(R.string.selected_count, selectedKeys.size()));
    String action = getString(batchSaving ? R.string.saving : R.string.viewer_save);
    if (!action.contentEquals(batchSave.getText())) batchSave.setText(action);
    batchSave.setEnabled(!selectedKeys.isEmpty() && !batchSaving);
    batchSave.setAlpha(batchSave.isEnabled() || batchSaving ? 1 : .5f);
    closeSelection.setEnabled(!batchSaving);
    closeSelection.setAlpha(batchSaving ? .5f : 1);
  }

  private void updateSelectionMode() {
    normalHeader.setVisibility(selecting ? View.GONE : View.VISIBLE);
    selectionHeader.setVisibility(selecting ? View.VISIBLE : View.GONE);
    pager.setUserInputEnabled(!selecting);
    for (MediaPage page : pages) {
      if (page.pullRefresh.isEnabled() == selecting) page.pullRefresh.setEnabled(!selecting);
    }
    if (Build.VERSION.SDK_INT >= 33) {
      if (selecting && selectionBack == null) {
        selectionBack = this::clearSelection;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT, selectionBack);
      } else if (!selecting && selectionBack != null) {
        unregisterSelectionBack();
      }
    }
    updateSelectionHeader();
  }

  @androidx.annotation.RequiresApi(33)
  private void unregisterSelectionBack() {
    if (selectionBack == null) return;
    getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(selectionBack);
    selectionBack = null;
  }

  @Override
  @android.annotation.SuppressLint("GestureBackNavigation") // Android 13+ uses selectionBack.
  public void onBackPressed() {
    if (selecting) clearSelection();
    else super.onBackPressed();
  }

  @Override
  protected void onDestroy() {
    if (Build.VERSION.SDK_INT >= 33) unregisterSelectionBack();
    super.onDestroy();
  }

  private void enterSelection() {
    if (selecting || tab == 2) return;
    selecting = true;
    updateSelectionMode();
  }

  private void clearSelection() {
    if (!selecting || batchSaving) return;
    selecting = false;
    Set<String> previous = new HashSet<>(selectedKeys);
    selectedKeys.clear();
    for (MediaPage page : pages) {
      page.dragSelection.stop();
      page.refreshSelection(previous);
    }
    updateSelectionMode();
  }

  private void setSelection(MediaPage page, int position, boolean selected) {
    if (!selecting || batchSaving || tab != page.index || page.index == 2
        || position < 0 || position >= page.items.size()) return;
    MediaItem item = page.items.get(position);
    if (page.keys.contains(item.key)) return;
    boolean changed = selected ? selectedKeys.add(item.key) : selectedKeys.remove(item.key);
    if (changed) {
      page.adapter.notifyItemChanged(position, MediaAdapter.CARD_SELECTION);
      updateSelectionHeader();
    }
  }

  private void saveSelection() {
    if (!selecting || selectedKeys.isEmpty() || batchSaving) return;
    if (Build.VERSION.SDK_INT <= 28
        && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.WRITE_EXTERNAL_STORAGE}, BATCH_STORAGE);
      return;
    }
    List<MediaItem> requested = new ArrayList<>();
    for (MediaItem item : statuses) {
      if (selectedKeys.contains(item.key) && !savedKeys.contains(item.key)) requested.add(item);
    }
    if (requested.isEmpty()) {
      clearSelection();
      if (loadError != null) toast(getString(R.string.error_save));
      return;
    }
    batchSaving = true;
    updateSelectionHeader();
    app.io.execute(() -> {
      List<MediaItem> completed = new ArrayList<>();
      for (MediaItem item : requested) {
        try {
          completed.add(app.repository.save(item));
        } catch (Exception ignored) {
          // The remainder of the selection can still be saved.
        }
      }
      List<MediaItem> result;
      try {
        result = app.repository.saved();
      } catch (RuntimeException error) {
        result = null;
      }
      List<MediaItem> downloads = result;
      app.main.post(() -> finishBatchSave(requested.size(), completed, downloads));
    });
  }

  private void finishBatchSave(int requested, List<MediaItem> completed, List<MediaItem> downloads) {
    if (isFinishing() || isDestroyed()) return;
    batchSaving = false;
    if (downloads == null) {
      List<MediaItem> updated = new ArrayList<>(saved);
      Set<String> completedKeys = new HashSet<>();
      for (MediaItem item : completed) completedKeys.add(item.key);
      updated.removeIf(item -> completedKeys.contains(item.key));
      updated.addAll(0, completed);
      setSavedItems(updated);
    } else {
      setSavedItems(downloads);
    }
    showContent();
    if (selectedKeys.isEmpty()) clearSelection();
    toast(completed.isEmpty() ? getString(R.string.error_save)
        : getString(R.string.batch_saved, completed.size(), requested));
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request != BATCH_STORAGE) return;
    if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) saveSelection();
    else toast(getString(R.string.permission_storage));
  }

  private static final class PagerHolder extends RecyclerView.ViewHolder {
    PagerHolder(FrameLayout item) {
      super(item);
    }
  }

  private void requestRefresh() {
    generation++;
    if (!loading) refresh();
  }

  private void refreshSavedItems() {
    if (isFinishing() || isDestroyed() || batchSaving) return;
    app.io.execute(
        () -> {
          try {
            List<MediaItem> result = app.repository.saved();
            app.main.post(
                () -> {
                  if (isFinishing() || isDestroyed()) return;
                  setSavedItems(result);
                  showContent();
                });
          } catch (RuntimeException e) {
            app.main.post(
                () -> {
                  if (!isFinishing() && !isDestroyed() && tab == 2) {
                    toast(getString(R.string.error_saved_read));
                  }
                });
          }
        });
  }

  private void setSavedItems(List<MediaItem> items) {
    saved = items;
    savedKeys = new HashSet<>();
    for (MediaItem item : saved) savedKeys.add(item.key);
  }

  private void refresh() {
    loading = true;
    int request = generation, requestedSource = source;
    boolean pulled = false;
    for (MediaPage page : pages) pulled |= page.pullRefresh.isRefreshing();
    progress.setVisibility(pulled ? View.GONE : View.VISIBLE);
    app.io.execute(
        () -> {
          List<MediaItem> media = new ArrayList<>();
          String error = null;
          boolean connected = false;
          try {
            connected = app.repository.connected(requestedSource);
            media = app.repository.statuses(requestedSource);
          } catch (Exception e) {
            error =
                getString(
                    e instanceof SecurityException
                        ? R.string.error_access_expired
                        : R.string.error_status_read);
          }
          List<MediaItem> downloads;
          try {
            downloads = app.repository.saved();
          } catch (RuntimeException exception) {
            downloads = null;
          }
          List<MediaItem> result = media, savedResult = downloads;
          String message = error;
          boolean hasAccess = connected;
          app.main.post(
              () -> {
                if (isFinishing() || isDestroyed()) return;
                loading = false;
                if (request != generation) {
                  refresh();
                  return;
                }
                statuses = result;
                if (savedResult != null) {
                  setSavedItems(savedResult);
                } else if (tab == 2) {
                  toast(getString(R.string.error_saved_read));
                }
                sourceConnected = hasAccess;
                hasLoaded = true;
                loadError = message;
                if (!checkingFolder) finishRefresh();
                showContent();
                if (restoreScroll) {
                  restoreScroll = false;
                  for (int i = 0; i < 3; i++) {
                    if (positions[i] != null)
                      pages[i].grid.getLayoutManager().onRestoreInstanceState(positions[i]);
                  }
                }
              });
        });
  }

  private void finishRefresh() {
    progress.setVisibility(View.GONE);
    for (MediaPage page : pages) page.pullRefresh.setRefreshing(false);
  }

  private void updateTabs() {
    for (int i = 0; i < 3; i++) {
      boolean selected = i == tab;
      if (tabButtons[i].getBackground() != null && tabButtons[i].isSelected() == selected) continue;
      int textColor = selected ? colors.accent() : colors.muted();
      tabs[i].setTextColor(textColor);
      tabs[i].setSelected(selected);
      tabButtons[i].setSelected(selected);
      tabIcons[i].setImageDrawable(new Icons(TAB_ICONS[i], textColor));
    }
  }

  private void alignTabIndicator() {
    int start = Math.max(0, Math.min(tabButtons.length - 1, (int) tabIndicatorPosition));
    View first = tabButtons[start];
    View last = tabButtons[Math.min(start + 1, tabButtons.length - 1)];
    if (first.getWidth() == 0) return;
    float fraction = tabIndicatorPosition - start;
    int width = Math.round(first.getWidth() + (last.getWidth() - first.getWidth()) * fraction);
    if (tabIndicator.getLayoutParams().width != width) {
      ViewGroup.LayoutParams params = tabIndicator.getLayoutParams();
      params.width = width;
      tabIndicator.setLayoutParams(params);
    }
    View row = (View) first.getParent();
    float x = row.getLeft() + first.getLeft() + (last.getLeft() - first.getLeft()) * fraction;
    tabIndicator.setX(x);
  }

  private void showContent() {
    updateTabs();
    if (selecting && hasLoaded && loadError == null && !batchSaving) {
      Set<String> selectable = new HashSet<>();
      for (MediaItem item : statuses) if (!savedKeys.contains(item.key)) selectable.add(item.key);
      selectedKeys.retainAll(selectable);
    }
    sourceTitle.setText(sourceName());
    int state =
        checkingFolder || !hasLoaded
            ? R.string.source_checking
            : !sourceConnected || loadError != null
                ? R.string.source_access_pending
                : R.string.source_connected;
    sourceState.setText(state);
    sourceState.setTextColor(state == R.string.source_connected ? colors.accent() : colors.muted());
    for (int i = 0; i < 3; i++) {
      List<MediaItem> items = new ArrayList<>();
      if (i == 2) items.addAll(saved);
      else for (MediaItem item : statuses) if (item.video == (i == 1)) items.add(item);
      pages[i].show(items);
    }
    updateSelectionHeader();
  }

  private void buildEmpty(LinearLayout empty, int page) {
    empty.removeAllViews();
    boolean needsAccess = page != 2 && (!sourceConnected || loadError != null);
    int heading =
        page == 2
            ? R.string.empty_saved_title
            : needsAccess
                ? R.string.access_title
                : page == 0 ? R.string.empty_images_title : R.string.empty_videos_title;
    String detail =
        page == 2
            ? getString(R.string.empty_saved_body)
            : needsAccess
                ? loadError == null ? getString(R.string.access_body) : loadError
                : getString(R.string.empty_status_body);
    ImageView illustration =
        Ui.icon(this, needsAccess ? "folder" : TAB_ICONS[page], colors.accent());
    illustration.setBackground(Ui.bg(colors.tonal(), 25, this));
    illustration.setPadding(d(16), d(16), d(16), d(16));
    empty.addView(illustration, Ui.lp(this, 70, 70));
    Ui.gap(empty, 20);
    TextView title = Ui.text(this, getString(heading), 23, colors.text(), true);
    title.setGravity(Gravity.CENTER);
    androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
    empty.addView(title, Ui.lp(this, -1, -2));
    Ui.gap(empty, 10);
    TextView message = Ui.text(this, detail, 15, colors.muted(), false);
    message.setGravity(Gravity.CENTER);
    message.setMaxWidth(d(320));
    message.setLineSpacing(d(4), 1);
    empty.addView(message);
    if (page == 2) return;
    Ui.gap(empty, 22);
    TextView action =
        Ui.button(
            this, getString(needsAccess ? R.string.allow_access : R.string.open_whatsapp), true);
    action.setOnClickListener(
        v -> {
          if (needsAccess) pickFolder();
          else openWhatsApp();
        });
    empty.addView(action, Ui.lp(this, -2, -2));
    if (!needsAccess) {
      Ui.gap(empty, 6);
      TextView access = Ui.text(this, getString(R.string.update_access), 13, colors.accent(), true);
      access.setGravity(Gravity.CENTER);
      access.setPadding(d(12), d(12), d(12), d(12));
      access.setMinHeight(d(48));
      access.setFocusable(true);
      Ui.ripple(access, Color.TRANSPARENT, 15);
      access.setOnClickListener(v -> pickFolder());
      empty.addView(access);
    }
  }

  private void showMenu(View anchor) {
    PopupMenu menu = new PopupMenu(this, anchor);
    menu.getMenu().add(0, 1, 1, R.string.folder_access);
    menu.getMenu().add(0, 2, 2, getString(R.string.source_label, sourceName()));
    menu.getMenu().add(0, 3, 3, R.string.language);
    menu.getMenu().add(0, 4, 4, R.string.help);
    menu.getMenu().add(0, 5, 5, R.string.about);
    menu.setOnMenuItemClickListener(
        item -> {
          switch (item.getItemId()) {
            case 1:
              pickFolder();
              break;
            case 2:
              chooseSource();
              break;
            case 3:
              AppLanguages.show(this);
              break;
            case 4:
              help();
              break;
            case 5:
              new AlertDialog.Builder(this)
                  .setTitle(R.string.app_name)
                  .setMessage(getString(R.string.about_body, BuildConfig.VERSION_NAME))
                  .setPositiveButton(R.string.close, null)
                  .show();
              break;
          }
          return true;
        });
    menu.show();
  }

  private void chooseSource() {
    if (batchSaving) return;
    new AlertDialog.Builder(this)
        .setTitle(R.string.source_title)
        .setSingleChoiceItems(
            new String[] {getString(R.string.source_whatsapp), getString(R.string.source_business)},
            source,
            (dialog, which) -> {
              dialog.dismiss();
              if (source == which) {
                if (!sourceConnected || loadError != null) pickFolder();
                return;
              }
              clearSelection();
              source = which;
              getPreferences(0).edit().putInt("source", source).apply();
              statuses = new ArrayList<>();
              sourceConnected = false;
              hasLoaded = false;
              loadError = null;
              positions[0] = positions[1] = null;
              pages[0].grid.scrollToPosition(0);
              pages[1].grid.scrollToPosition(0);
              showContent();
              requestRefresh();
            })
        .setNegativeButton(R.string.cancel, null)
        .show();
  }

  private void help() {
    new AlertDialog.Builder(this)
        .setTitle(R.string.help_title)
        .setMessage(R.string.help_body)
        .setPositiveButton(R.string.done, null)
        .show();
  }

  private void pickFolder() {
    if (checkingFolder) return;
    pickerSource = source;
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
    intent.addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
    intent.putExtra("android.content.extra.SHOW_ADVANCED", true);
    if (Build.VERSION.SDK_INT >= 26)
      intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, WhatsAppFolders.initialFolder(source));
    try {
      startActivityForResult(intent, PICK_FOLDER);
    } catch (ActivityNotFoundException e) {
      toast(getString(R.string.error_picker_unavailable));
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != PICK_FOLDER || result != RESULT_OK || data == null || data.getData() == null)
      return;
    Uri tree = data.getData();
    int selected = pickerSource;
    boolean held = false;
    for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions())
      if (p.getUri().equals(tree) && p.isReadPermission()) held = true;
    try {
      getContentResolver()
          .takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
    } catch (SecurityException e) {
      toast(getString(R.string.error_persist_permission));
      return;
    }
    checkingFolder = true;
    progress.setVisibility(View.VISIBLE);
    showContent();
    final boolean releaseOnFailure = !held;
    app.io.execute(
        () -> {
          String error = null;
          try {
            app.repository.connect(selected, tree);
          } catch (Exception e) {
            error =
                getString(
                    R.string.error_folder_choice,
                    getString(selected == 0 ? R.string.source_whatsapp : R.string.source_business));
            if (releaseOnFailure)
              try {
                getContentResolver()
                    .releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
              } catch (Exception ignored) {
              }
          }
          String message = error;
          app.main.post(
              () -> {
                if (isDestroyed()) return;
                checkingFolder = false;
                if (message != null) {
                  if (!loading) finishRefresh();
                  showContent();
                  toast(message);
                } else {
                  requestRefresh();
                }
              });
        });
  }

  private void openWhatsApp() {
    Intent launch =
        getPackageManager()
            .getLaunchIntentForPackage(source == 0 ? "com.whatsapp" : "com.whatsapp.w4b");
    if (launch == null) toast(getString(R.string.error_whatsapp_missing));
    else {
      try {
        startActivity(launch);
      } catch (ActivityNotFoundException e) {
        toast(getString(R.string.error_whatsapp_missing));
      }
    }
  }

  private void open(List<MediaItem> items, int index) {
    if (opening || index < 0 || index >= items.size()) return;
    opening = true;
    List<MediaItem> snapshot = new ArrayList<>(items);
    app.io.execute(
        () -> {
          try {
            String session = app.repository.writeSession(snapshot);
            app.main.post(
                () -> {
                  opening = false;
                  if (isFinishing() || isDestroyed()) return;
                  startActivity(
                      new Intent(this, ViewerActivity.class)
                          .putExtra("session", session)
                          .putExtra("index", index));
                  if (Build.VERSION.SDK_INT < 34) {
                    overridePendingTransition(R.anim.viewer_enter, 0);
                  }
                });
          } catch (Exception e) {
            app.main.post(
                () -> {
                  opening = false;
                  if (!isDestroyed()) toast(getString(R.string.error_open_file));
                });
          }
        });
  }

  private void toast(String message) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
  }

  private final class MediaPage {
    final int index;
    final SwipeRefreshLayout pullRefresh;
    final RecyclerView grid;
    final GridDragSelection dragSelection;
    final ScrollView emptyScroll;
    final LinearLayout empty;
    String emptyKey;
    final MediaAdapter adapter;
    List<MediaItem> items = new ArrayList<>();
    Set<String> keys = new HashSet<>();

    MediaPage(int index) {
      this.index = index;
      FrameLayout content = new FrameLayout(MainActivity.this);
      grid = new RecyclerView(MainActivity.this);
      grid.setLayoutManager(new GridLayoutManager(MainActivity.this, 2));
      grid.setPadding(d(3), d(3), d(3), d(3));
      grid.setClipToPadding(false);
      grid.setItemAnimator(null);
      grid.addItemDecoration(
          new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(
                android.graphics.Rect out,
                View view,
                RecyclerView parent,
                RecyclerView.State state) {
              out.set(d(3), d(3), d(3), d(3));
            }
          });
      adapter = new MediaAdapter(this);
      grid.setAdapter(adapter);
      dragSelection = new GridDragSelection(grid, (position, selected) ->
          setSelection(this, position, selected));
      grid.addOnItemTouchListener(dragSelection);
      content.addView(grid, new FrameLayout.LayoutParams(-1, -1));
      emptyScroll = new ScrollView(MainActivity.this);
      emptyScroll.setFillViewport(true);
      empty = Ui.column(MainActivity.this);
      empty.setGravity(Gravity.CENTER);
      empty.setPadding(d(32), d(28), d(32), d(28));
      emptyScroll.setVerticalScrollBarEnabled(false);
      emptyScroll.addView(empty, new ScrollView.LayoutParams(-1, -1));
      content.addView(emptyScroll, new FrameLayout.LayoutParams(-1, -1));
      emptyScroll.setVisibility(View.GONE);
      grid.setVisibility(View.GONE);

      pullRefresh = new SwipeRefreshLayout(MainActivity.this);
      pullRefresh.setColorSchemeColors(colors.accent());
      pullRefresh.setProgressBackgroundColorSchemeColor(colors.surface());
      pullRefresh.setDistanceToTriggerSync(d(64));
      pullRefresh.setSlingshotDistance(d(76));
      pullRefresh.addView(content, new ViewGroup.LayoutParams(-1, -1));
      pullRefresh.setOnChildScrollUpCallback(
          (layout, child) ->
              grid.getVisibility() == View.VISIBLE
                  ? grid.canScrollVertically(-1)
                  : emptyScroll.canScrollVertically(-1));
      pullRefresh.setOnRefreshListener(this::reload);
      ViewCompat.addAccessibilityAction(
          grid, getString(R.string.refresh), (view, args) -> accessibleReload());
      ViewCompat.addAccessibilityAction(
          emptyScroll, getString(R.string.refresh), (view, args) -> accessibleReload());
    }

    private void reload() {
      progress.setVisibility(View.GONE);
      requestRefresh();
    }

    private boolean accessibleReload() {
      if (!selecting && !pullRefresh.isRefreshing()) {
        pullRefresh.setRefreshing(true);
        reload();
      }
      return true;
    }

    void refreshSelection(Set<String> changed) {
      if (changed.isEmpty()) return;
      for (int i = 0; i < items.size(); i++) {
        if (changed.contains(items.get(i).key)) adapter.notifyItemChanged(i, MediaAdapter.CARD_SELECTION);
      }
    }

    void show(List<MediaItem> after) {
      List<MediaItem> before = items;
      Set<String> beforeKeys = keys;
      items = after;
      keys = savedKeys;
      DiffUtil.calculateDiff(
              new DiffUtil.Callback() {
                @Override
                public int getOldListSize() {
                  return before.size();
                }

                @Override
                public int getNewListSize() {
                  return after.size();
                }

                @Override
                public boolean areItemsTheSame(int oldPos, int newPos) {
                  return before.get(oldPos).uri.equals(after.get(newPos).uri);
                }

                @Override
                public boolean areContentsTheSame(int oldPos, int newPos) {
                  MediaItem old = before.get(oldPos), next = after.get(newPos);
                  return old.modified == next.modified
                      && old.size == next.size
                      && old.saved == next.saved
                      && beforeKeys.contains(old.key) == keys.contains(next.key);
                }
              })
          .dispatchUpdatesTo(adapter);
      boolean populated = !items.isEmpty();
      if (populated && grid.getVisibility() != View.VISIBLE) {
        grid.setVisibility(View.VISIBLE);
        Ui.slideIn(grid, 0, d(7));
      } else if (!populated) {
        grid.setVisibility(View.GONE);
      }
      if (!populated && hasLoaded) {
        String state = index == 2 ? "saved" : source + "|" + sourceConnected + "|" + loadError;
        if (!state.equals(emptyKey)) {
          emptyKey = state;
          buildEmpty(empty, index);
        }
        if (emptyScroll.getVisibility() != View.VISIBLE) {
          emptyScroll.setVisibility(View.VISIBLE);
          Ui.slideIn(emptyScroll, 0, d(7));
        }
      } else {
        emptyScroll.setVisibility(View.GONE);
      }
    }
  }

  private final class MediaAdapter extends RecyclerView.Adapter<MediaHolder> {
    static final Object CARD_SELECTION = new Object();
    final MediaPage page;

    MediaAdapter(MediaPage page) {
      this.page = page;
    }

    @Override
    public MediaHolder onCreateViewHolder(ViewGroup parent, int type) {
      return new MediaHolder(new FrameLayout(MainActivity.this), parent.getWidth());
    }

    @Override
    public void onBindViewHolder(MediaHolder holder, int position) {
      MediaItem item = page.items.get(position);
      holder.play.setVisibility(item.video ? View.VISIBLE : View.GONE);
      holder.durationMs = 0;
      holder.duration.setVisibility(View.GONE);
      updateCard(holder, item, position);
      app.thumbnails.load(
          item,
          holder.preview,
          (bitmap, duration) -> {
            if (item.video && duration > 0) {
              holder.durationMs = duration;
              holder.duration.setText(Ui.time(duration));
              holder.duration.setVisibility(View.VISIBLE);
              int p = holder.getBindingAdapterPosition();
              if (p != RecyclerView.NO_POSITION) updateCard(holder, page.items.get(p), p);
            }
          });
      holder.itemView.setOnClickListener(
          v -> {
            int p = holder.getBindingAdapterPosition();
            if (p == RecyclerView.NO_POSITION || batchSaving) return;
            if (selecting && page.index != 2) {
              setSelection(page, p, !selectedKeys.contains(page.items.get(p).key));
            } else {
              open(page.items, p);
            }
          });
      if (page.index != 2) {
        holder.itemView.setOnLongClickListener(v -> {
          int p = holder.getBindingAdapterPosition();
          if (p == RecyclerView.NO_POSITION || batchSaving || tab != page.index) return false;
          MediaItem candidate = page.items.get(p);
          if (page.keys.contains(candidate.key)) return false;
          enterSelection();
          boolean selected = !selectedKeys.contains(candidate.key);
          setSelection(page, p, selected);
          page.dragSelection.begin(v, selected);
          return true;
        });
      }
    }

    @Override
    public void onBindViewHolder(MediaHolder holder, int position, List<Object> payloads) {
      if (payloads.contains(CARD_SELECTION)) updateCard(holder, page.items.get(position), position);
      else onBindViewHolder(holder, position);
    }

    private void updateCard(MediaHolder holder, MediaItem item, int position) {
      boolean isSaved = item.saved || page.keys.contains(item.key);
      boolean selected = selecting && !isSaved && selectedKeys.contains(item.key);
      holder.itemView.setSelected(selected);
      holder.selectionShade.setVisibility(selected ? View.VISIBLE : View.GONE);
      holder.selectionMark.setVisibility(selected ? View.VISIBLE : View.GONE);
      String description = getString(item.video ? R.string.video_item : R.string.image_item, position + 1);
      if (holder.durationMs > 0) {
        description += ", " + getString(R.string.duration_description, Ui.time(holder.durationMs));
      }
      if (isSaved) description += ", " + getString(R.string.already_saved);
      holder.itemView.setContentDescription(description);
      if (selected || (isSaved && page.index != 2)) {
        GradientDrawable border = Ui.bg(Color.TRANSPARENT, 12, MainActivity.this);
        border.setStroke(d(selected ? 3 : 1.5f), colors.accent());
        holder.itemView.setForeground(border);
      } else {
        holder.itemView.setForeground(null);
      }
    }

    @Override
    public void onViewRecycled(MediaHolder holder) {
      holder.preview.setTag(null);
      holder.preview.setImageDrawable(null);
    }

    @Override
    public int getItemCount() {
      return page.items.size();
    }
  }

  private final class MediaHolder extends RecyclerView.ViewHolder {
    final ImageView preview, play, selectionMark;
    final View selectionShade;
    final TextView duration;
    long durationMs;

    @android.annotation.SuppressLint("RtlHardcoded")
    MediaHolder(FrameLayout card, int gridWidth) {
      super(card);
      int available = gridWidth > 0 ? gridWidth : getResources().getDisplayMetrics().widthPixels;
      int width = (available - d(18)) / 2;
      card.setLayoutParams(new RecyclerView.LayoutParams(-1, Math.round(width * 1.18f)));
      card.setBackground(Ui.bg(colors.card(), 12, MainActivity.this));
      card.setClipToOutline(true);
      card.setFocusable(true);
      preview = new ImageView(MainActivity.this);
      preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
      card.addView(preview, new FrameLayout.LayoutParams(-1, -1));
      play = new ImageView(MainActivity.this);
      play.setImageDrawable(new Icons("play", Color.WHITE));
      play.setPadding(d(8), d(8), d(8), d(8));
      play.setBackground(Ui.bg(0x28000000, 28, MainActivity.this));
      play.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      card.addView(play, new FrameLayout.LayoutParams(d(54), d(54), Gravity.CENTER));
      duration = Ui.text(MainActivity.this, "", 11, Color.WHITE, true);
      duration.setTextDirection(View.TEXT_DIRECTION_LTR);
      duration.setPadding(d(5), d(3), d(5), d(3));
      duration.setBackground(Ui.bg(0xb3000000, 4, MainActivity.this));
      duration.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      // Duration stays in the physical lower-right corner in every language.
      FrameLayout.LayoutParams timeLp =
          new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
      timeLp.setMargins(d(7), d(7), d(7), d(7));
      card.addView(duration, timeLp);
      selectionShade = new View(MainActivity.this);
      selectionShade.setBackgroundColor(0x46002e27);
      selectionShade.setVisibility(View.GONE);
      card.addView(selectionShade, new FrameLayout.LayoutParams(-1, -1));
      selectionMark = Ui.icon(MainActivity.this, "check", colors.onAccent());
      selectionMark.setBackground(Ui.bg(colors.accent(), 20, MainActivity.this));
      selectionMark.setPadding(d(6), d(6), d(6), d(6));
      selectionMark.setVisibility(View.GONE);
      FrameLayout.LayoutParams selectedLp = new FrameLayout.LayoutParams(d(31), d(31), Gravity.TOP | Gravity.END);
      selectedLp.topMargin = d(9);
      selectedLp.setMarginEnd(d(9));
      card.addView(selectionMark, selectedLp);
    }
  }
}
