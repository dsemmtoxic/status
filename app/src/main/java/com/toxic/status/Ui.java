package com.toxic.status;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class Ui {
  static final int CLASSIC_GREEN = 0xff008476;

  record Palette(
      int background,
      int surface,
      int card,
      int text,
      int muted,
      int accent,
      int onAccent,
      int tonal,
      int border,
      int danger) {}

  private static final Palette LIGHT =
      new Palette(
          Color.WHITE,
          Color.WHITE,
          0xffedf0ef,
          0xff202725,
          0xff747d79,
          CLASSIC_GREEN,
          0xffffffff,
          0xffdbefe5,
          0xffd8e5de,
          0xffa52d28);
  private static final Palette DARK =
      new Palette(
          0xff101815,
          0xff19241f,
          0xff23322b,
          0xffedf5ef,
          0xffacbfb3,
          0xff80e2b7,
          0xff103325,
          0xff213f33,
          0xff32453b,
          0xffffb4ab);

  static Palette colors(Context context) {
    return AppAppearance.isDark(context) ? DARK : LIGHT;
  }

  static int dp(Context c, float value) {
    return Math.round(value * c.getResources().getDisplayMetrics().density);
  }

  static GradientDrawable bg(int color, float radius, Context c) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(c, radius));
    return d;
  }

  static GradientDrawable outline(int color, int stroke, float radius, Context c) {
    GradientDrawable d = bg(color, radius, c);
    d.setStroke(dp(c, 1), stroke);
    return d;
  }

  static void ripple(View view, int color, int radius) {
    Context context = view.getContext();
    if (Color.alpha(color) == 0) {
      view.setBackground(
          new RippleDrawable(rippleTint(context), null, bg(Color.WHITE, radius, context)));
    } else {
      ripple(view, bg(color, radius, context));
    }
  }

  static void ripple(View view, GradientDrawable background) {
    view.setBackground(new RippleDrawable(rippleTint(view.getContext()), background, null));
  }

  private static ColorStateList rippleTint(Context context) {
    return ColorStateList.valueOf(AppAppearance.isDark(context) ? 0x24ffffff : 0x26006b50);
  }

  static TextView text(Context c, String value, float size, int color, boolean bold) {
    TextView t = new TextView(c);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setFontFeatureSettings("kern");
    t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    t.setIncludeFontPadding(false);
    return t;
  }

  static LinearLayout column(Context c) {
    LinearLayout l = new LinearLayout(c);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  static LinearLayout row(Context c) {
    LinearLayout l = new LinearLayout(c);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  static LinearLayout.LayoutParams lp(Context c, int w, int h) {
    return new LinearLayout.LayoutParams(w < 0 ? w : dp(c, w), h < 0 ? h : dp(c, h));
  }

  static ImageView icon(Context c, String icon, int tint) {
    ImageView image = new ImageView(c);
    image.setImageDrawable(new Icons(icon, tint));
    image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    return image;
  }

  static ImageView iconButton(Context c, String icon, String description, int tint, int surface) {
    ImageView button = new ImageView(c);
    button.setAccessibilityDelegate(
        new View.AccessibilityDelegate() {
          @Override
          public void onInitializeAccessibilityNodeInfo(
              View host, android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(android.widget.ImageButton.class.getName());
          }
        });
    button.setImageDrawable(new Icons(icon, tint));
    int inset = dp(c, 12);
    button.setPadding(inset, inset, inset, inset);
    button.setScaleType(ImageView.ScaleType.FIT_CENTER);
    button.setContentDescription(description);
    ripple(button, surface, 16);
    button.setFocusable(true);
    return button;
  }

  static TextView button(Context c, String label, boolean primary) {
    Palette colors = colors(c);
    TextView t = text(c, label, 15, primary ? colors.onAccent() : colors.accent(), true);
    t.setGravity(Gravity.CENTER);
    t.setMinHeight(dp(c, 48));
    t.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
    ripple(t, primary ? colors.accent() : colors.tonal(), 15);
    t.setFocusable(true);
    return t;
  }

  static Dialog sheet(Activity activity, LinearLayout content) {
    Dialog dialog = new Dialog(activity);
    ScrollView scroll = new ScrollView(activity);
    scroll.setClipToPadding(false);
    scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
    dialog.setContentView(scroll);
    Window w = dialog.getWindow();
    if (w != null) {
      GradientDrawable surface = bg(colors(activity).surface(), 0, activity);
      float radius = dp(activity, 27);
      surface.setCornerRadii(new float[] {radius, radius, radius, radius, 0, 0, 0, 0});
      w.setBackgroundDrawable(surface);
      w.setDimAmount(.54f);
      w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
      w.setGravity(Gravity.BOTTOM);
      w.setLayout(-1, -2);
      w.setWindowAnimations(R.style.StatusSheetAnimation);
    }
    content.setPadding(dp(activity, 24), dp(activity, 24), dp(activity, 24), dp(activity, 24));
    return dialog;
  }

  static void gap(LinearLayout parent, int height) {
    parent.addView(new View(parent.getContext()), lp(parent.getContext(), 1, height));
  }

  static boolean animationsEnabled() {
    return Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
  }

  static void reveal(View view, float translationY) {
    view.animate().cancel();
    view.setVisibility(View.VISIBLE);
    if (!animationsEnabled()) {
      view.setAlpha(1);
      view.setTranslationY(0);
      return;
    }
    view.setAlpha(0);
    view.setTranslationY(translationY);
    view.animate()
        .alpha(1)
        .translationY(0)
        .setDuration(190)
        .setInterpolator(new DecelerateInterpolator())
        .start();
  }

  static void slideIn(View view, float x, float y) {
    view.animate().cancel();
    boolean animate = (x != 0 || y != 0) && animationsEnabled();
    view.setTranslationX(animate ? x : 0);
    view.setTranslationY(animate ? y : 0);
    if (animate) {
      view.animate()
          .translationX(0)
          .translationY(0)
          .setDuration(210)
          .setInterpolator(new DecelerateInterpolator())
          .start();
    }
  }

  static void systemBackground(View root, int body, int statusBar) {
    root.setBackground(
        new Drawable() {
          private final Paint paint = new Paint();

          @Override
          public void draw(Canvas canvas) {
            canvas.drawColor(body);
            paint.setColor(statusBar);
            canvas.drawRect(0, 0, getBounds().right, root.getPaddingTop(), paint);
          }

          @Override
          public void setAlpha(int alpha) {}

          @Override
          public void setColorFilter(ColorFilter filter) {}

          @Override
          public int getOpacity() {
            return PixelFormat.OPAQUE;
          }
        });
  }

  static void edgeToEdge(
      Activity activity, View root, boolean lightStatus, boolean lightNavigation) {
    Window window = activity.getWindow();
    if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false);
    else
      window
          .getDecorView()
          .setSystemUiVisibility(
              View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                  | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                  | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    window.setStatusBarColor(Color.TRANSPARENT);
    window.setNavigationBarColor(
        lightNavigation && Build.VERSION.SDK_INT < 26 ? Color.BLACK : Color.TRANSPARENT);
    if (Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
    if (Build.VERSION.SDK_INT >= 30) {
      android.view.WindowInsetsController controller = window.getInsetsController();
      int status = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
      int navigation = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
      if (controller != null) {
        controller.setSystemBarsAppearance(
            (lightStatus ? status : 0) | (lightNavigation ? navigation : 0), status | navigation);
      }
    } else {
      int appearance = lightStatus ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0;
      if (Build.VERSION.SDK_INT >= 26 && lightNavigation) {
        appearance |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
      }
      View decor = window.getDecorView();
      decor.setSystemUiVisibility(decor.getSystemUiVisibility() | appearance);
    }
    root.setOnApplyWindowInsetsListener(
        (view, insets) -> {
          if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets bars =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
          } else {
            view.setPadding(
                insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
          }
          return insets;
        });
    root.requestApplyInsets();
  }

  static String time(long durationMs) {
    long seconds = Math.max(0, durationMs / 1000);
    return seconds < 3600
        ? String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
        : String.format(
            java.util.Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
  }
}
