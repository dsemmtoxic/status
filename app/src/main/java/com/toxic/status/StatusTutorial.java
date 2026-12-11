package com.toxic.status;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

/** An illustrated walkthrough that also opens the actual Android folder picker. */
final class StatusTutorial {
  private static final int SAMPLE_BACKGROUND = 0xff14201d;
  private static final int SAMPLE_CARD = 0xff23332e;
  private static final int SAMPLE_ACCENT = 0xff71e2af;
  private static final int[] TITLES = {
    R.string.tutorial_view_title, R.string.tutorial_folder_title, R.string.tutorial_save_title
  };
  private static final int[] BODIES = {
    R.string.tutorial_view_copy, R.string.tutorial_folder_copy, R.string.tutorial_save_copy
  };

  private final MainActivity activity;
  private final Ui.Palette colors;
  private final LinearLayout panel;
  private final Dialog dialog;
  private int step, folderChoice;

  StatusTutorial(MainActivity activity, int firstStep, int folderChoice, Runnable dismissed) {
    this.activity = activity;
    step = firstStep;
    this.folderChoice = folderChoice;
    colors = Ui.colors(activity);
    panel = Ui.column(activity);
    dialog = Ui.sheet(activity, panel);
    dialog.setOnDismissListener(ignored -> dismissed.run());
    render(false);
  }

  int step() {
    return step;
  }

  int folderChoice() {
    return folderChoice;
  }

  void show() {
    dialog.show();
  }

  void dispose() {
    dialog.setOnDismissListener(null);
    dialog.dismiss();
  }

  void folderConnected() {
    if (step == 1 && folderChoice >= 0) moveTo(2);
  }

  private int d(float value) {
    return Ui.dp(activity, value);
  }

  private void moveTo(int index) {
    step = index;
    render(true);
    ((View) panel.getParent()).scrollTo(0, 0);
  }

  private void render(boolean animate) {
    panel.removeAllViews();
    LinearLayout header = Ui.row(activity);
    TextView progress = Ui.text(activity,
        activity.getString(R.string.tutorial_step, step + 1, TITLES.length), 13, colors.accent(), true);
    progress.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    header.addView(progress, new LinearLayout.LayoutParams(0, -2, 1));
    ImageView close = Ui.iconButton(activity, "close", activity.getString(R.string.close),
        colors.text(), colors.card());
    close.setOnClickListener(view -> dialog.dismiss());
    header.addView(close, Ui.lp(activity, 48, 48));
    panel.addView(header, Ui.lp(activity, -1, -2));
    LinearLayout track = Ui.row(activity);
    for (int i = 0; i < TITLES.length; i++) {
      View segment = new View(activity);
      segment.setBackground(Ui.bg(i <= step ? colors.accent() : colors.border(), 4, activity));
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, d(4), 1);
      if (i != 0) params.setMarginStart(d(5));
      track.addView(segment, params);
    }
    panel.addView(track, Ui.lp(activity, -1, -2));
    Ui.gap(panel, 18);
    panel.addView(Ui.heading(activity, TITLES[step], 24));
    Ui.gap(panel, 7);
    TextView summary = Ui.text(activity, activity.getString(BODIES[step]), 14, colors.muted(), false);
    summary.setLineSpacing(d(3), 1);
    panel.addView(summary);
    Ui.gap(panel, 15);
    LinearLayout illustration = Ui.column(activity);
    illustration.setBackground(step == 0 ? Ui.bg(SAMPLE_BACKGROUND, 17, activity)
        : Ui.outline(colors.card(), colors.border(), 17, activity));
    illustration.setPadding(d(12), d(12), d(12), d(12));
    if (step == 0) illustrateStatus(illustration);
    else if (step == 1) illustrateFolder(illustration);
    else illustrateGallery(illustration);
    panel.addView(illustration, Ui.lp(activity, -1, -2));
    Ui.gap(panel, 18);

    boolean connected = step == 1 && folderChoice >= 0 && activity.hasUsableSourceFolder();
    int action = step == 0 ? R.string.continue_action : step == 1
        ? connected ? R.string.continue_action : R.string.tutorial_pick
        : R.string.tutorial_finish;
    TextView primary = Ui.button(activity, activity.getString(action), true);
    primary.setEnabled(step != 1 || folderChoice >= 0);
    primary.setAlpha(primary.isEnabled() ? 1 : .46f);
    primary.setOnClickListener(view -> {
      if (step == 2) dialog.dismiss();
      else if (step == 1 && folderChoice < 0) return;
      else if (step == 1 && !activity.hasUsableSourceFolder()) activity.pickFolder();
      else moveTo(step + 1);
    });
    panel.addView(primary, Ui.lp(activity, -1, -2));
    TextView secondary = Ui.button(activity,
        activity.getString(step == 0 ? R.string.open_whatsapp : R.string.tutorial_back), false);
    Ui.ripple(secondary, Color.TRANSPARENT, 15);
    secondary.setOnClickListener(view -> {
      if (step == 0) activity.openWhatsApp();
      else moveTo(step - 1);
    });
    Ui.gap(panel, 4);
    panel.addView(secondary, Ui.lp(activity, -1, -2));
    if (animate) Ui.slideIn(illustration, 0, d(10));
  }

  private void illustrateStatus(LinearLayout content) {
    TextView updates = Ui.text(activity, activity.getString(R.string.tutorial_updates),
        18, Color.WHITE, true);
    content.addView(updates, Ui.lp(activity, -1, -2));
    Ui.gap(content, 9);
    LinearLayout section = Ui.row(activity);
    TextView status = Ui.text(activity, activity.getString(R.string.tutorial_status_section),
        13, Color.WHITE, true);
    section.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
    section.addView(Ui.icon(activity, "lock", SAMPLE_ACCENT), Ui.lp(activity, 17, 17));
    content.addView(section, Ui.lp(activity, -1, -2));
    Ui.gap(content, 8);

    LinearLayout cards = Ui.row(activity);
    int[] labels = {R.string.tutorial_add_status, R.string.viewer_photo, R.string.viewer_video};
    int[] covers = {0, R.drawable.tutorial_photo, R.drawable.tutorial_video};
    for (int i = 0; i < labels.length; i++) {
      LinearLayout.LayoutParams card = new LinearLayout.LayoutParams(0, d(106), 1);
      if (i != 0) card.setMarginStart(d(6));
      cards.addView(statusCard(labels[i], covers[i], i == 2), card);
    }
    content.addView(cards, Ui.lp(activity, -1, -2));
  }

  private FrameLayout statusCard(int label, int cover, boolean video) {
    FrameLayout card = new FrameLayout(activity);
    card.setBackground(Ui.bg(SAMPLE_CARD, 11, activity));
    card.setClipToOutline(true);
    if (cover == 0) {
      FrameLayout profile = Ui.iconTile(activity, "profile", 0xffc8dbd3, 0xff3b524a, 20, 23);
      FrameLayout plus = Ui.iconTile(activity, "add", SAMPLE_BACKGROUND, SAMPLE_ACCENT, 9, 12);
      profile.addView(plus, new FrameLayout.LayoutParams(d(16), d(16), Gravity.BOTTOM | Gravity.END));
      FrameLayout.LayoutParams profilePosition =
          new FrameLayout.LayoutParams(d(38), d(38), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
      profilePosition.topMargin = d(15);
      card.addView(profile, profilePosition);
    } else {
      card.addView(statusPhoto(cover), new FrameLayout.LayoutParams(-1, -1));
      View shade = new View(activity);
      shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
          new int[] {Color.TRANSPARENT, 0x10000000, 0xe0131c19}));
      card.addView(shade, new FrameLayout.LayoutParams(-1, -1));

      FrameLayout avatar = new FrameLayout(activity);
      avatar.setBackground(Ui.outline(SAMPLE_BACKGROUND, SAMPLE_ACCENT, 16, activity));
      ImageView avatarPhoto = statusPhoto(cover);
      avatarPhoto.setBackground(Ui.bg(SAMPLE_BACKGROUND, 12, activity));
      avatarPhoto.setClipToOutline(true);
      avatar.addView(avatarPhoto, new FrameLayout.LayoutParams(d(23), d(23), Gravity.CENTER));
      FrameLayout.LayoutParams avatarPosition =
          new FrameLayout.LayoutParams(d(29), d(29), Gravity.TOP | Gravity.START);
      avatarPosition.topMargin = d(7);
      avatarPosition.setMarginStart(d(7));
      card.addView(avatar, avatarPosition);
      if (video) {
        card.addView(Ui.iconTile(activity, "play", Color.WHITE, 0xad152420, 16, 17),
            new FrameLayout.LayoutParams(d(30), d(30), Gravity.CENTER));
      }
    }
    TextView caption = Ui.text(activity, activity.getString(label), 11, Color.WHITE, true);
    caption.setGravity(Gravity.CENTER);
    caption.setMaxLines(2);
    caption.setPadding(d(4), 0, d(4), d(7));
    card.addView(caption, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    return card;
  }

  private ImageView statusPhoto(int cover) {
    ImageView photo = new ImageView(activity);
    photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
    photo.setImageResource(cover);
    photo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    return photo;
  }

  private void illustrateFolder(LinearLayout content) {
    RadioGroup options = new RadioGroup(activity);
    for (int i = 0; i < 2; i++) {
      int choice = i;
      boolean selected = choice == folderChoice;
      RadioButton button = new RadioButton(activity);
      button.setId(View.generateViewId());
      button.setText(choice == 0 ? R.string.source_whatsapp : R.string.source_business);
      button.setTextSize(15);
      button.setTextColor(selected ? colors.accent() : colors.text());
      button.setPaddingRelative(d(10), d(8), d(10), d(8));
      button.setMinHeight(d(52));
      button.setButtonTintList(ColorStateList.valueOf(selected ? colors.accent() : colors.muted()));
      GradientDrawable outline = Ui.outline(selected ? colors.tonal() : colors.surface(),
          selected ? colors.accent() : colors.border(), 12, activity);
      if (selected) outline.setStroke(d(2), colors.accent());
      Ui.ripple(button, outline);
      button.setChecked(selected);
      button.setOnClickListener(view -> {
        if (folderChoice == choice) return;
        folderChoice = choice;
        if (choice != activity.statusSource()) {
          activity.switchSource(choice);
        }
        render(false);
      });
      RadioGroup.LayoutParams params = new RadioGroup.LayoutParams(-1, -2);
      if (i != 0) params.topMargin = d(8);
      options.addView(button, params);
    }
    content.addView(options, Ui.lp(activity, -1, -2));
    if (folderChoice < 0) return;
    Ui.gap(content, 12);
    LinearLayout folder = Ui.row(activity);
    ImageView icon = Ui.icon(activity, "folder", colors.accent());
    folder.addView(icon, Ui.lp(activity, 23, 23));
    String name = activity.getString(folderChoice == 0 ? R.string.source_whatsapp : R.string.source_business);
    String packageName = folderChoice == 0 ? "com.whatsapp" : "com.whatsapp.w4b";
    TextView path = Ui.text(activity, "Android / media / " + packageName + " / " + name,
        12, colors.text(), true);
    path.setTextDirection(View.TEXT_DIRECTION_LTR);
    path.setPaddingRelative(d(8), 0, 0, 0);
    folder.addView(path, new LinearLayout.LayoutParams(0, -2, 1));
    content.addView(folder, Ui.lp(activity, -1, -2));
    Ui.gap(content, 9);
    boolean connected = activity.hasUsableSourceFolder();
    String note = connected ? activity.getString(R.string.source_connected)
        : activity.getString(R.string.tutorial_folder_instruction,
            activity.getString(R.string.tutorial_use_folder));
    TextView hint = Ui.text(activity, note, 13, connected ? colors.accent() : colors.muted(), connected);
    hint.setLineSpacing(d(2), 1);
    if (connected) {
      hint.setGravity(Gravity.CENTER);
      hint.setPadding(d(5), d(8), d(5), d(8));
      hint.setBackground(Ui.bg(colors.tonal(), 10, activity));
    }
    content.addView(hint, Ui.lp(activity, -1, -2));
  }

  private void illustrateGallery(LinearLayout content) {
    LinearLayout row = Ui.row(activity);
    for (String media : new String[] {"photos", "video", "saved"}) {
      FrameLayout tile = Ui.iconTile(activity, media, colors.accent(), colors.tonal(), 12, 32);
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, d(61), 1);
      p.setMargins(d(3), 0, d(3), 0);
      row.addView(tile, p);
    }
    content.addView(row, Ui.lp(activity, -1, -2));
    Ui.gap(content, 8);
    TextView label = Ui.text(activity, activity.getString(R.string.save_to_gallery),
        13, colors.accent(), true);
    label.setGravity(Gravity.CENTER);
    content.addView(label);
  }
}
