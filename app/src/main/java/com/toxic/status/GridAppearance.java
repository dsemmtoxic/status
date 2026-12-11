package com.toxic.status;

import android.content.Context;
import android.content.SharedPreferences;

record GridAppearance(int columns, boolean rounded, boolean square) {
  static final GridAppearance DEFAULT = new GridAppearance(2, true, false);

  static GridAppearance read(Context context) {
    SharedPreferences prefs = preferences(context);
    return new GridAppearance(
        Math.max(2, Math.min(4, prefs.getInt("columns", DEFAULT.columns))),
        prefs.getBoolean("rounded", DEFAULT.rounded),
        prefs.getBoolean("square", DEFAULT.square));
  }

  void save(Context context) {
    preferences(context).edit()
        .putInt("columns", columns)
        .putBoolean("rounded", rounded)
        .putBoolean("square", square)
        .apply();
  }

  float aspectHeight() {
    return square ? 1f : 1.18f;
  }

  int radius() {
    return rounded ? 12 : 0;
  }

  private static SharedPreferences preferences(Context context) {
    return context.getSharedPreferences("grid_appearance", Context.MODE_PRIVATE);
  }
}
