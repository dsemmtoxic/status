package com.toxic.status;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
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
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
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
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

public final class MainActivity extends Activity {
  private static final int SAVED_TAB = 2;
  private static final int PICK_FOLDER = 101;
  private static final int BATCH_STORAGE = 102;
  private static final int BATCH_TRASH = 103;
  private static final int MAX_TRASH_REQUEST = 2000;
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
  private static final String[] TAB_ICONS = {"photos", "video", "saved"};
  private static final int[] SOURCES = {R.string.source_whatsapp, R.string.source_business};
  private final MediaPage[] pages = new MediaPage[3];
  private LinearLayout root, normalHeader, selectionHeader;
  private ImageView newChat, closeSelection;
  private GridAppearance gridAppearance;
  private Ui.Palette colors;
  private TextView sourceTitle, sourceState, selectionCount, batchAction;
  private View tabIndicator;
  private float tabIndicatorPosition;
  private ContentObserver mediaChanges;
  private final Runnable refreshAfterMediaChange = this::refreshSavedItems;
  private ViewPager2 pager;
  private ProgressBar progress;
  private StatusTutorial tutorial;
  private int restoredTutorialStep = -1, restoredTutorialSource = -1;
  private boolean foreground, tutorialChecked;
  private Dialog batchRemovalDialog;
  private RemovalWork removalWork;
  private int removalTotal, removedCount, trashRequestSize;
  private final ArrayList<Uri> trashQueue = new ArrayList<>();

  private record RemovalWork(int total, CompletableFuture<StatusRepository.RemovalResult> result) {}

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
    gridAppearance = GridAppearance.read(this);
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
      restoredTutorialStep = state.getInt("tutorial_step", -1);
      restoredTutorialSource = state.getInt("tutorial_source", -1);
      selecting = state.getBoolean("selecting");
      ArrayList<String> selection = state.getStringArrayList("selection");
      if (selecting && selection != null) selectedKeys.addAll(selection);
      for (int i = 0; i < 3; i++) positions[i] = state.getParcelable("scroll" + i);
      removalTotal = state.getInt("removal_total");
      removedCount = state.getInt("removed_count");
      trashRequestSize = state.getInt("trash_request_size");
      ArrayList<Uri> pending = state.getParcelableArrayList("trash_queue");
      if (pending != null) trashQueue.addAll(pending);
    }
    if (getLastNonConfigurationInstance() instanceof RemovalWork work) removalWork = work;
    build();
    if (removalWork != null) observeRemoval();
    else if (removalTotal > 0 && trashRequestSize == 0) finishBatchRemoval(false);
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
    foreground = true;
    if (root != null) {
      GridAppearance current = GridAppearance.read(this);
      if (!current.equals(gridAppearance)) {
        gridAppearance = current;
        for (MediaPage page : pages) page.applyGridAppearance();
      }
      requestRefresh();
      maybeShowTutorial();
    }
  }

  @Override
  protected void onPause() {
    foreground = false;
    for (MediaPage page : pages) if (page != null) page.dragSelection.stop();
    super.onPause();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putInt("tab", tab);
    state.putInt("pickerSource", pickerSource);
    if (tutorial != null || restoredTutorialStep >= 0) {
      state.putInt("tutorial_step", tutorial == null ? restoredTutorialStep : tutorial.step());
      state.putInt("tutorial_source", tutorial == null ? restoredTutorialSource : tutorial.folderChoice());
    }
    state.putBoolean("selecting", selecting);
    if (selecting) state.putStringArrayList("selection", new ArrayList<>(selectedKeys));
    for (int i = 0; i < 3; i++) {
      positions[i] = pages[i].grid.getLayoutManager().onSaveInstanceState();
      state.putParcelable("scroll" + i, positions[i]);
    }
    state.putInt("removal_total", removalTotal);
    state.putInt("removed_count", removedCount);
    state.putInt("trash_request_size", trashRequestSize);
    if (!trashQueue.isEmpty()) state.putParcelableArrayList("trash_queue", new ArrayList<>(trashQueue));
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return removalWork;
  }

  private int d(float value) {
    return Ui.dp(this, value);
  }

  private String sourceName() {
    return getString(SOURCES[source]);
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
    TextView title = Ui.text(this, getString(R.string.app_name), 19, Color.WHITE, true);
    title.setMaxLines(1);
    title.setGravity(Gravity.CENTER_VERTICAL);
    title.setEllipsize(android.text.TextUtils.TruncateAt.END);
    if (Build.VERSION.SDK_INT >= 26) {
      title.setAutoSizeTextTypeUniformWithConfiguration(15, 21, 1, TypedValue.COMPLEX_UNIT_SP);
    }
    header.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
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
    menu.setOnClickListener(view -> showMenu());
    header.addView(menu, Ui.lp(this, 48, 48));
    root.addView(header, Ui.lp(this, -1, 60));
    buildSelectionHeader();

    LinearLayout sourceCard = Ui.row(this);
    sourceCard.setPaddingRelative(d(16), d(10), d(14), d(10));
    sourceCard.setMinimumHeight(d(56));
    Ui.ripple(sourceCard, Ui.outline(colors.surface(), colors.border(), 20, this));
    sourceCard.setFocusable(true);
    sourceCard.setOnClickListener(v -> chooseSource());
    LinearLayout sourceLabels = Ui.column(this);
    sourceLabels.setPaddingRelative(0, 0, d(8), 0);
    sourceTitle = Ui.text(this, "", 15, colors.text(), true);
    sourceState = Ui.text(this, "", 12, colors.muted(), false);
    sourceTitle.setSingleLine(true);
    sourceTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
    sourceLabels.addView(sourceTitle);
    Ui.gap(sourceLabels, 4);
    sourceLabels.addView(sourceState);
    sourceCard.addView(sourceLabels, new LinearLayout.LayoutParams(0, -2, 1));
    ImageView sourceArrow = Ui.icon(this, "chevron", colors.accent());
    sourceArrow.setBackground(Ui.bg(colors.tonal(), 12, this));
    sourceArrow.setPadding(d(5), d(5), d(5), d(5));
    sourceCard.addView(sourceArrow, Ui.lp(this, 34, 34));
    LinearLayout.LayoutParams sourceLp = Ui.lp(this, -1, -2);
    sourceLp.setMargins(d(16), d(7), d(16), d(14));
    root.addView(sourceCard, sourceLp);

    FrameLayout tabPills = new FrameLayout(this);
    tabPills.setPadding(d(4), d(4), d(4), d(4));
    tabPills.setBackground(Ui.bg(colors.card(), 19, this));
    tabIndicator = new View(this);
    tabIndicator.setBackground(Ui.bg(colors.tonal(), 15, this));
    tabPills.addView(tabIndicator, new FrameLayout.LayoutParams(0, -1));
    tabIndicator.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> alignTabIndicator());
    LinearLayout tabRow = Ui.row(this);
    tabPills.addView(tabRow, new FrameLayout.LayoutParams(-1, -1));
    tabIndicatorPosition = tab;
    tabRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> alignTabIndicator());
    int[] labels = {R.string.tab_images, R.string.tab_videos, R.string.tab_saved};
    int screenWidth = d(getResources().getConfiguration().screenWidthDp);
    int labelRoom = (screenWidth - d(40)) / 3 - d(34);
    boolean iconsAboveLabels = false;
    for (int i = 0; i < labels.length; i++) {
      tabs[i] = Ui.text(this, getString(labels[i]), 13, inactiveTabColor(), true);
      iconsAboveLabels |= tabs[i].getPaint().measureText(tabs[i].getText().toString()) > labelRoom;
    }
    for (int i = 0; i < 3; i++) {
      int next = i;
      LinearLayout slot = Ui.row(this);
      if (iconsAboveLabels) slot.setOrientation(LinearLayout.VERTICAL);
      slot.setGravity(Gravity.CENTER);
      slot.setPadding(d(3), 0, d(3), 0);
      ImageView icon = Ui.icon(this, TAB_ICONS[i], inactiveTabColor());
      slot.addView(icon, Ui.lp(this, 24, 24));
      TextView text = tabs[i];
      text.setMaxLines(1);
      text.setPaddingRelative(iconsAboveLabels ? 0 : d(4), iconsAboveLabels ? d(3) : 0, 0, 0);
      text.setEllipsize(android.text.TextUtils.TruncateAt.END);
      text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      slot.addView(text, Ui.lp(this, -2, -2));
      slot.setContentDescription(getString(labels[i]));
      slot.setFocusable(true);
      Ui.ripple(slot, Color.TRANSPARENT, 15);
      slot.setOnClickListener(v -> {
        if (batchBusy()) return;
        pager.setCurrentItem(next, Ui.animationsEnabled());
      });
      tabButtons[i] = slot;
      tabIcons[i] = icon;
      tabRow.addView(slot, new LinearLayout.LayoutParams(0, -1, 1));
    }
    LinearLayout.LayoutParams tabLp = Ui.lp(this, -1, iconsAboveLabels ? 59 : 52);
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
            boolean crossedSaved = (tab == SAVED_TAB) != (position == SAVED_TAB);
            tab = position;
            if (crossedSaved) clearSelection();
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
    newChat = Ui.iconButton(
        this, "new_message", getString(R.string.new_chat), colors.onAccent(), colors.accent());
    int fabInset = d(14);
    newChat.setPadding(fabInset, fabInset, fabInset, fabInset);
    newChat.setElevation(d(6));
    Ui.ripple(newChat, colors.accent(), 29);
    newChat.setOnClickListener(view -> DirectChat.show(this));
    FrameLayout.LayoutParams fab =
        new FrameLayout.LayoutParams(d(58), d(58), Gravity.BOTTOM | Gravity.END);
    fab.setMarginEnd(d(16));
    fab.bottomMargin = d(16);
    content.addView(newChat, fab);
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
    batchAction = Ui.button(this, getString(R.string.viewer_save), true);
    batchAction.setTextColor(0xff075146);
    batchAction.setPaddingRelative(d(16), d(8), d(16), d(8));
    batchAction.setMinHeight(d(44));
    Ui.ripple(batchAction, Color.WHITE, 22);
    batchAction.setOnClickListener(v -> {
      if (tab == SAVED_TAB) confirmBatchRemoval();
      else saveSelection();
    });
    selectionHeader.addView(batchAction, Ui.lp(this, -2, -2));
    selectionHeader.setVisibility(View.GONE);
    root.addView(selectionHeader, Ui.lp(this, -1, 60));
  }

  private void updateSelectionHeader() {
    selectionCount.setText(getString(R.string.selected_count, selectedKeys.size()));
    boolean busy = batchBusy();
    boolean deleting = tab == SAVED_TAB;
    int label = deleting ? (busy ? R.string.batch_removing : R.string.batch_remove_action)
        : (busy ? R.string.saving : R.string.viewer_save);
    String action = getString(label);
    if (!action.contentEquals(batchAction.getText())) {
      batchAction.setText(action);
      int tint = deleting ? 0xff9a322b : 0xff075146;
      batchAction.setTextColor(tint);
      Icons icon = deleting ? new Icons("trash", tint) : null;
      if (icon != null) icon.setBounds(0, 0, d(20), d(20));
      batchAction.setCompoundDrawablesRelative(icon, null, null, null);
      batchAction.setCompoundDrawablePadding(d(5));
    }
    batchAction.setEnabled(!selectedKeys.isEmpty() && !busy);
    batchAction.setAlpha(batchAction.isEnabled() || busy ? 1 : .5f);
    closeSelection.setEnabled(!busy);
    closeSelection.setAlpha(busy ? .5f : 1);
  }

  private boolean batchBusy() {
    return batchSaving || removalWork != null || removalTotal > 0;
  }

  private void updateSelectionMode() {
    normalHeader.setVisibility(selecting ? View.GONE : View.VISIBLE);
    selectionHeader.setVisibility(selecting ? View.VISIBLE : View.GONE);
    newChat.setVisibility(selecting ? View.GONE : View.VISIBLE);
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
    if (tutorial != null) tutorial.dispose();
    if (batchRemovalDialog != null) batchRemovalDialog.dismiss();
    super.onDestroy();
  }

  private void enterSelection() {
    if (selecting) return;
    selecting = true;
    updateSelectionMode();
  }

  private void clearSelection() {
    if (!selecting || batchBusy()) return;
    selecting = false;
    Set<String> previous = new HashSet<>(selectedKeys);
    selectedKeys.clear();
    for (MediaPage page : pages) {
      page.dragSelection.stop();
      page.refreshSelection(previous);
    }
    updateSelectionMode();
  }

  private void setSelection(MediaPage page, int first, int last, Predicate<String> selected) {
    if (!selecting || batchBusy() || tab != page.index) return;
    boolean changed = false;
    for (int position = Math.max(0, first); position <= Math.min(last, page.items.size() - 1); position++) {
      MediaItem item = page.items.get(position);
      if (!page.canSelect(item)) continue;
      if (selected.test(item.key) ? selectedKeys.add(item.key) : selectedKeys.remove(item.key)) {
        page.adapter.notifyItemChanged(position, MediaAdapter.CARD_SELECTION);
        changed = true;
      }
    }
    if (changed) updateSelectionHeader();
  }

  private void saveSelection() {
    if (!selecting || tab == SAVED_TAB || selectedKeys.isEmpty() || batchBusy()) return;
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

  private void confirmBatchRemoval() {
    if (!selecting || tab != SAVED_TAB || batchBusy() || batchRemovalDialog != null) return;
    List<MediaItem> requested = new ArrayList<>();
    int trashable = 0;
    for (MediaItem item : saved) {
      if (!selectedKeys.contains(item.key)) continue;
      requested.add(item);
      if (StatusRepository.supportsTrash(item)) trashable++;
    }
    if (requested.isEmpty()) return;

    boolean allTrashable = trashable == requested.size();
    int title = allTrashable ? R.string.trash_title : R.string.batch_delete_title;
    int description = allTrashable ? R.string.batch_trash_body
        : trashable == 0 ? R.string.batch_delete_body : R.string.batch_mixed_body;
    String summary = requested.size() == 1
        ? getString(allTrashable ? R.string.trash_body : R.string.delete_body)
        : getString(description, requested.size());

    LinearLayout content = Ui.column(this);
    content.addView(Ui.iconTile(this, "trash", 0xff9a322b, 0xfff9e5e2, 14, 25), Ui.lp(this, 48, 48));
    Ui.gap(content, 12);
    content.addView(Ui.heading(this, title, 22));
    Ui.gap(content, 9);
    TextView details = Ui.text(this, summary, 15, colors.muted(), false);
    details.setLineSpacing(d(3), 1);
    content.addView(details);
    Ui.gap(content, 18);
    Dialog dialog = Ui.sheet(this, content);
    batchRemovalDialog = dialog;
    dialog.setOnDismissListener(view -> batchRemovalDialog = null);
    TextView remove = Ui.button(this,
        getString(allTrashable ? R.string.move_to_trash : R.string.batch_remove_action), true);
    Ui.ripple(remove, 0xffa43b33, 16);
    remove.setTextColor(Color.WHITE);
    remove.setOnClickListener(view -> {
      dialog.dismiss();
      removalWork = new RemovalWork(requested.size(), CompletableFuture.supplyAsync(
          () -> app.repository.removeSavedBatch(requested), app.io));
      updateSelectionHeader();
      observeRemoval();
    });
    content.addView(remove, Ui.lp(this, -1, -2));
    Ui.gap(content, 6);
    TextView cancel = Ui.button(this, getString(R.string.cancel), false);
    Ui.ripple(cancel, Color.TRANSPARENT, 16);
    cancel.setOnClickListener(view -> dialog.dismiss());
    content.addView(cancel, Ui.lp(this, -1, -2));
    dialog.show();
  }

  private void observeRemoval() {
    RemovalWork work = removalWork;
    work.result().whenComplete((result, error) -> app.main.post(() -> {
      if (isFinishing() || isDestroyed() || removalWork != work) return;
      removalWork = null;
      removalTotal = work.total();
      if (result != null) {
        removedCount = result.removed();
        trashQueue.addAll(result.needsConsent());
      }
      if (!trashQueue.isEmpty() && Build.VERSION.SDK_INT >= 30) requestBatchTrash();
      else finishBatchRemoval(false);
    }));
  }

  @androidx.annotation.RequiresApi(30)
  private void requestBatchTrash() {
    trashRequestSize = Math.min(MAX_TRASH_REQUEST, trashQueue.size());
    try {
      PendingIntent request = MediaStore.createTrashRequest(
          getContentResolver(), trashQueue.subList(0, trashRequestSize), true);
      startIntentSenderForResult(request.getIntentSender(), BATCH_TRASH, null, 0, 0, 0);
    } catch (IntentSender.SendIntentException | RuntimeException error) {
      finishBatchRemoval(false);
    }
  }

  private void onBatchTrashResult(int result) {
    if (trashRequestSize <= 0 || trashRequestSize > trashQueue.size()) return;
    if (result == RESULT_OK) {
      removedCount += trashRequestSize;
      trashQueue.subList(0, trashRequestSize).clear();
      if (!trashQueue.isEmpty() && Build.VERSION.SDK_INT >= 30) {
        requestBatchTrash();
        return;
      }
    }
    finishBatchRemoval(result != RESULT_OK);
  }

  private void finishBatchRemoval(boolean cancelled) {
    trashRequestSize = 0;
    trashQueue.clear();
    int total = removalTotal, completed = removedCount;
    app.io.execute(() -> {
      List<MediaItem> downloads;
      try {
        downloads = app.repository.saved();
      } catch (RuntimeException error) {
        downloads = null;
      }
      List<MediaItem> available = downloads;
      app.main.post(() -> {
        if (isFinishing() || isDestroyed()) return;
        removalTotal = removedCount = 0;
        if (available != null) {
          setSavedItems(available);
          selectedKeys.retainAll(savedKeys);
        }
        if (selectedKeys.isEmpty() || completed == total) clearSelection();
        showContent();
        if (available == null) refreshSavedItems();
        if (completed > 0) toast(getString(R.string.batch_removed, completed, total));
        else if (!cancelled) toast(getString(R.string.batch_remove_error));
      });
    });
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
    if (isFinishing() || isDestroyed() || batchBusy()) return;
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
                maybeShowTutorial();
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
      int textColor = selected
          ? (AppAppearance.isDark(this) ? colors.accent() : 0xff07574a) : inactiveTabColor();
      tabs[i].setTextColor(textColor);
      tabs[i].setSelected(selected);
      tabButtons[i].setSelected(selected);
      tabIcons[i].setImageDrawable(new Icons(TAB_ICONS[i], textColor));
    }
  }

  private int inactiveTabColor() {
    return AppAppearance.isDark(this) ? colors.muted() : 0xff53635e;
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
    if (selecting && hasLoaded && !batchBusy()) {
      if (tab == SAVED_TAB) selectedKeys.retainAll(savedKeys);
      else if (loadError == null) {
        Set<String> selectable = new HashSet<>();
        for (MediaItem item : statuses) if (!savedKeys.contains(item.key)) selectable.add(item.key);
        selectedKeys.retainAll(selectable);
      }
    }
    sourceTitle.setText(sourceName());
    int state =
        checkingFolder || !hasLoaded
            ? R.string.source_checking
            : !sourceConnected || loadError != null
                ? R.string.source_access_pending
                : R.string.source_connected;
    sourceState.setText(state);
    sourceState.setTextColor(state == R.string.source_connected ? colors.accent() : inactiveTabColor());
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

  private void showMenu() {
    LinearLayout content = Ui.column(this);
    content.addView(Ui.heading(this, R.string.more_options, 22));
    Ui.gap(content, 10);
    Dialog dialog = Ui.sheet(this, content);
    addMenuAction(content, dialog, "sliders", R.string.customize, R.string.customize_detail,
        () -> startActivity(new Intent(this, GridSettingsActivity.class)));
    addMenuAction(content, dialog, "folder", R.string.folder_access, 0, this::pickFolder);
    addMenuAction(content, dialog, "globe", R.string.language, 0, () -> AppLanguages.show(this));
    addMenuAction(content, dialog, "help", R.string.help, 0, () -> showTutorial(0));
    addMenuAction(content, dialog, "info", R.string.about, 0, this::showAbout);
    dialog.show();
  }

  private void addMenuAction(LinearLayout content, Dialog dialog, String icon, int label, int detail,
                             Runnable action) {
    Ui.menuRow(content, icon, getString(label), detail == 0 ? null : getString(detail),
        false, false, () -> {
          dialog.dismiss();
          action.run();
        });
  }

  private void showAbout() {
    LinearLayout content = Ui.column(this);
    content.addView(Ui.heading(this, R.string.app_name, 22));
    Ui.gap(content, 13);
    TextView detail = Ui.text(this, getString(R.string.about_body, BuildConfig.VERSION_NAME),
        14, colors.text(), false);
    detail.setLineSpacing(d(3), 1);
    content.addView(detail);
    Dialog dialog = Ui.sheet(this, content);
    Ui.gap(content, 20);
    TextView done = Ui.button(this, getString(R.string.close), true);
    done.setOnClickListener(view -> dialog.dismiss());
    content.addView(done, Ui.lp(this, -1, -2));
    dialog.show();
  }

  private void chooseSource() {
    if (batchBusy()) return;
    LinearLayout content = Ui.column(this);
    content.addView(Ui.heading(this, R.string.source_title, 22));
    Ui.gap(content, 10);
    Dialog dialog = Ui.sheet(this, content);
    for (int i = 0; i < SOURCES.length; i++) {
      int choice = i;
      boolean hasFolder = app.repository.connected(choice);
      Ui.menuRow(content, null, getString(SOURCES[i]),
          getString(hasFolder ? R.string.source_connected : R.string.source_access_pending),
          true, choice == source, () -> {
            dialog.dismiss();
            if (source != choice) switchSource(choice);
            else if (!sourceConnected || loadError != null) pickFolder();
          });
    }
    Ui.gap(content, 12);
    TextView cancel = Ui.button(this, getString(R.string.cancel), false);
    Ui.ripple(cancel, Color.TRANSPARENT, 14);
    cancel.setOnClickListener(view -> dialog.dismiss());
    content.addView(cancel, Ui.lp(this, -1, -2));
    dialog.show();
  }

  void switchSource(int choice) {
    clearSelection();
    source = choice;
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
  }

  int statusSource() {
    return source;
  }

  boolean hasUsableSourceFolder() {
    return loadError == null && app.repository.connected(source);
  }

  private void maybeShowTutorial() {
    if (!foreground || tutorial != null || selecting || checkingFolder
        || isFinishing() || isDestroyed()) return;
    if (restoredTutorialStep >= 0) {
      int step = restoredTutorialStep;
      restoredTutorialStep = -1;
      showTutorial(step, restoredTutorialSource);
      restoredTutorialSource = -1;
    } else if (hasLoaded && !tutorialChecked) {
      tutorialChecked = true;
      if (!getPreferences(0).getBoolean("tutorial_seen", false)) {
        if (sourceConnected) markTutorialSeen();
        else showTutorial(0);
      }
    }
  }

  private void showTutorial(int step) {
    showTutorial(step, -1);
  }

  private void showTutorial(int step, int folderChoice) {
    if (tutorial != null) return;
    tutorialChecked = true;
    tutorial = new StatusTutorial(this, step, folderChoice, () -> {
          tutorial = null;
          markTutorialSeen();
        });
    tutorial.show();
  }

  private void markTutorialSeen() {
    getPreferences(0).edit().putBoolean("tutorial_seen", true).apply();
  }

  void pickFolder() {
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
    if (request == BATCH_TRASH) {
      onBatchTrashResult(result);
      return;
    }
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
                  if (selected == source) {
                    if (tutorial != null) tutorial.folderConnected();
                    else if (restoredTutorialStep == 1 && restoredTutorialSource == selected) {
                      restoredTutorialStep = 2;
                    }
                  }
                  requestRefresh();
                }
              });
        });
  }

  void openWhatsApp() {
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
      grid.setLayoutManager(new GridLayoutManager(MainActivity.this, gridAppearance.columns()));
      grid.setPadding(d(3), d(3), d(3), d(83));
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
      dragSelection = new GridDragSelection(grid);
      grid.addOnItemTouchListener(dragSelection);
      content.addView(grid, new FrameLayout.LayoutParams(-1, -1));
      emptyScroll = new ScrollView(MainActivity.this);
      emptyScroll.setFillViewport(true);
      empty = Ui.column(MainActivity.this);
      empty.setGravity(Gravity.CENTER);
      empty.setPadding(d(32), d(16), d(32), d(88));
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

    boolean canSelect(MediaItem item) {
      return index == SAVED_TAB || !keys.contains(item.key);
    }

    void applyGridAppearance() {
      dragSelection.stop();
      ((GridLayoutManager) grid.getLayoutManager()).setSpanCount(gridAppearance.columns());
      adapter.notifyItemRangeChanged(0, items.size(), MediaAdapter.CARD_APPEARANCE);
    }

    void show(List<MediaItem> after) {
      List<MediaItem> before = items;
      Set<String> beforeKeys = keys;
      items = after;
      keys = savedKeys;
      DiffUtil.DiffResult changes = DiffUtil.calculateDiff(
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
              });
      if (dragSelection.inProgress()) {
        boolean positionsChanged = before.size() != after.size();
        for (int i = 0; !positionsChanged && i < before.size(); i++) {
          positionsChanged = changes.convertOldPositionToNew(i) != i;
        }
        if (positionsChanged) dragSelection.stop();
      }
      changes.dispatchUpdatesTo(adapter);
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
    static final Object CARD_APPEARANCE = new Object();
    final MediaPage page;

    MediaAdapter(MediaPage page) {
      this.page = page;
    }

    @Override
    public MediaHolder onCreateViewHolder(ViewGroup parent, int type) {
      return new MediaHolder(new MediaCard());
    }

    @Override
    public void onBindViewHolder(MediaHolder holder, int position) {
      MediaItem item = page.items.get(position);
      holder.applyAppearance();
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
            if (p == RecyclerView.NO_POSITION || batchBusy()) return;
            if (selecting) {
              setSelection(page, p, p, key -> !selectedKeys.contains(key));
            } else {
              open(page.items, p);
            }
          });
      holder.itemView.setOnLongClickListener(v -> {
        int p = holder.getBindingAdapterPosition();
        if (p == RecyclerView.NO_POSITION || batchBusy() || tab != page.index) return false;
        MediaItem candidate = page.items.get(p);
        if (!page.canSelect(candidate)) return false;
        enterSelection();
        boolean selected = !selectedKeys.contains(candidate.key);
        setSelection(page, p, p, key -> selected);
        Set<String> beforeDrag = new HashSet<>(selectedKeys);
        page.dragSelection.begin(v, (first, last, inRange) ->
            setSelection(page, first, last, key -> inRange ? selected : beforeDrag.contains(key)));
        return true;
      });
      ViewCompat.replaceAccessibilityAction(holder.itemView,
          androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
          getString(R.string.select_media), (view, args) -> view.performLongClick());
    }

    @Override
    public void onBindViewHolder(MediaHolder holder, int position, List<Object> payloads) {
      if (payloads.contains(CARD_APPEARANCE)) holder.applyAppearance();
      if (payloads.contains(CARD_SELECTION) || payloads.contains(CARD_APPEARANCE)) {
        updateCard(holder, page.items.get(position), position);
      } else {
        onBindViewHolder(holder, position);
      }
    }

    private void updateCard(MediaHolder holder, MediaItem item, int position) {
      boolean isSaved = item.saved || page.keys.contains(item.key);
      boolean selected = selecting && ((tab == SAVED_TAB) == (page.index == SAVED_TAB))
          && page.canSelect(item) && selectedKeys.contains(item.key);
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
        GradientDrawable border = Ui.bg(Color.TRANSPARENT, gridAppearance.radius(), MainActivity.this);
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

  private final class MediaCard extends FrameLayout {
    MediaCard() {
      super(MainActivity.this);
      setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
      setClipToOutline(true);
      setFocusable(true);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
      int width = MeasureSpec.getSize(widthSpec);
      int height = Math.max(1, Math.round(width * gridAppearance.aspectHeight()));
      super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }
  }

  private final class MediaHolder extends RecyclerView.ViewHolder {
    final ImageView preview, play, selectionMark;
    final View selectionShade;
    final TextView duration;
    private GridAppearance appliedAppearance;
    long durationMs;

    @android.annotation.SuppressLint("RtlHardcoded")
    MediaHolder(MediaCard card) {
      super(card);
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

    void applyAppearance() {
      if (gridAppearance.equals(appliedAppearance)) return;
      appliedAppearance = gridAppearance;
      itemView.setBackground(Ui.bg(colors.card(), gridAppearance.radius(), MainActivity.this));
      int size = d(switch (gridAppearance.columns()) {
        case 4 -> 36;
        case 3 -> 44;
        default -> 54;
      });
      FrameLayout.LayoutParams playParams = (FrameLayout.LayoutParams) play.getLayoutParams();
      playParams.width = playParams.height = size;
      play.setLayoutParams(playParams);
      itemView.requestLayout();
    }
  }
}
