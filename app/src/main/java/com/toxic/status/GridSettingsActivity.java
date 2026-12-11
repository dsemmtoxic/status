package com.toxic.status;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** Gallery preferences are saved as each choice changes. */
public final class GridSettingsActivity extends Activity {
  private GridAppearance appearance;
  private Ui.Palette colors;
  private LinearLayout samples;
  private TextView restore;
  private TextView[] columns, corners, crop;

  @Override
  protected void attachBaseContext(Context base) {
    super.attachBaseContext(AppAppearance.wrap(AppLanguages.wrap(base)));
  }

  @Override
  public void onCreate(Bundle state) {
    boolean dark = AppAppearance.isDark(this);
    setTheme(dark ? R.style.AppThemeDark : R.style.AppThemeLight);
    super.onCreate(state);
    colors = Ui.colors(this);
    appearance = GridAppearance.read(this);

    LinearLayout root = Ui.column(this);
    Ui.systemBackground(root, colors.background(), Ui.CLASSIC_GREEN);
    setContentView(root);
    Ui.edgeToEdge(this, root, false, !dark);

    LinearLayout toolbar = Ui.row(this);
    toolbar.setBackgroundColor(Ui.CLASSIC_GREEN);
    toolbar.setPaddingRelative(d(6), 0, d(16), 0);
    ImageView back = Ui.iconButton(
        this, "back", getString(R.string.back_to_grid), Color.WHITE, Color.TRANSPARENT);
    back.setOnClickListener(view -> finish());
    toolbar.addView(back, Ui.lp(this, 48, 48));
    TextView title = Ui.heading(this, R.string.customize, 20);
    title.setTextColor(Color.WHITE);
    toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    root.addView(toolbar, Ui.lp(this, -1, -2));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout body = Ui.column(this);
    body.setPaddingRelative(d(18), d(18), d(18), d(22));
    scroll.addView(body, new ScrollView.LayoutParams(-1, -2));

    LinearLayout preview = Ui.column(this);
    preview.setBackground(Ui.outline(colors.card(), colors.border(), 20, this));
    preview.setPadding(d(12), d(14), d(12), d(12));
    preview.addView(Ui.heading(this, R.string.grid_preview, 14));
    Ui.gap(preview, 10);
    samples = new LinearLayout(this);
    samples.setGravity(Gravity.TOP);
    samples.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    samples.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
      if (r - l != oldR - oldL) samples.post(this::refreshPreview);
    });
    preview.addView(samples, Ui.lp(this, -1, -2));
    body.addView(preview, Ui.lp(this, -1, -2));

    String[] counts = {
        getString(R.string.grid_column_value, 2),
        getString(R.string.grid_column_value, 3),
        getString(R.string.grid_column_value, 4)
    };
    columns = choices(body, R.string.grid_columns, counts,
        index -> setAppearance(new GridAppearance(index + 2, appearance.rounded(), appearance.square())));
    corners = choices(body, R.string.grid_corners,
        new String[] {getString(R.string.grid_rounded), getString(R.string.grid_sharp)},
        index -> setAppearance(new GridAppearance(appearance.columns(), index == 0, appearance.square())));
    crop = choices(body, R.string.grid_crop,
        new String[] {getString(R.string.grid_portrait), getString(R.string.grid_square)},
        index -> setAppearance(new GridAppearance(appearance.columns(), appearance.rounded(), index == 1)));
    Ui.gap(body, 20);
    restore = Ui.button(this, getString(R.string.grid_reset), false);
    restore.setOnClickListener(view -> setAppearance(GridAppearance.DEFAULT));
    body.addView(restore, Ui.lp(this, -1, -2));
    refresh();
  }

  private int d(float value) {
    return Ui.dp(this, value);
  }

  private TextView[] choices(LinearLayout parent, int title, String[] labels, IntConsumer select) {
    Ui.gap(parent, 18);
    parent.addView(Ui.heading(this, title, 16));
    Ui.gap(parent, 8);
    LinearLayout row = Ui.row(this);
    row.setBackground(Ui.bg(colors.card(), 15, this));
    row.setPadding(d(4), d(4), d(4), d(4));
    TextView[] buttons = new TextView[labels.length];
    for (int i = 0; i < labels.length; i++) {
      int option = i;
      TextView button = Ui.button(this, labels[i], false);
      button.setPadding(d(5), d(10), d(5), d(10));
      button.setMinHeight(d(44));
      if (title == R.string.grid_columns) {
        button.setContentDescription(getString(R.string.grid_columns_hint, i + 2));
      }
      button.setOnClickListener(view -> select.accept(option));
      row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
      buttons[i] = button;
    }
    parent.addView(row, Ui.lp(this, -1, -2));
    return buttons;
  }

  private void setAppearance(GridAppearance next) {
    if (appearance.equals(next)) return;
    appearance = next;
    appearance.save(this);
    refresh();
  }

  private void refresh() {
    mark(columns, appearance.columns() - 2);
    mark(corners, appearance.rounded() ? 0 : 1);
    mark(crop, appearance.square() ? 1 : 0);
    restore.setEnabled(!appearance.equals(GridAppearance.DEFAULT));
    restore.setAlpha(restore.isEnabled() ? 1f : .55f);
    refreshPreview();
  }

  private void mark(TextView[] buttons, int chosen) {
    for (int i = 0; i < buttons.length; i++) {
      TextView button = buttons[i];
      boolean selected = i == chosen;
      button.setSelected(selected);
      button.setTextColor(selected ? colors.accent() : colors.text());
      Ui.ripple(button, selected ? colors.surface() : Color.TRANSPARENT, 12);
    }
  }

  private void refreshPreview() {
    if (samples.getWidth() == 0) return;
    samples.removeAllViews();
    int width = (samples.getWidth() - d(6) * (appearance.columns() - 1)) / appearance.columns();
    int height = Math.round(width * appearance.aspectHeight());
    float widthDp = width / getResources().getDisplayMetrics().density;
    int symbolSize = Math.max(26, Math.min(46, Math.round(widthDp * .36f)));
    for (int i = 0; i < appearance.columns(); i++) {
      boolean photo = i % 2 == 0;
      FrameLayout sample = Ui.iconTile(this, photo ? "photos" : "video", colors.accent(),
          photo ? colors.tonal() : colors.surface(), appearance.radius(), symbolSize);
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, height, 1);
      if (i != 0) params.setMarginStart(d(6));
      samples.addView(sample, params);
    }
  }
}
