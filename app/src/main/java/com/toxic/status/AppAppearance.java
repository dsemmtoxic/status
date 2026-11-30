package com.toxic.status;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;

final class AppAppearance {
  private static final int SYSTEM = 0, LIGHT = 1, DARK = 2;

  private AppAppearance() {}

  static boolean isDark(Context context) {
    return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_YES;
  }

  private static int selected(Context context) {
    return context.getSharedPreferences("appearance", Context.MODE_PRIVATE).getInt("theme", SYSTEM);
  }

  static Context wrap(Context base) {
    return switch (selected(base)) {
      case LIGHT -> withNightMode(base, false);
      case DARK -> withNightMode(base, true);
      default -> base;
    };
  }

  static Context withNightMode(Context base, boolean dark) {
    Configuration override = new Configuration(base.getResources().getConfiguration());
    override.uiMode =
        (override.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
            | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
    return base.createConfigurationContext(override);
  }

  static void toggle(Activity activity) {
    activity
        .getSharedPreferences("appearance", Context.MODE_PRIVATE)
        .edit()
        .putInt("theme", isDark(activity) ? LIGHT : DARK)
        .apply();
    activity.recreate();
  }
}
