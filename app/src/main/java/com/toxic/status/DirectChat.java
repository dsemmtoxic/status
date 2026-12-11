package com.toxic.status;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Opens WhatsApp's compose screen using an explicit destination and an optional draft. */
final class DirectChat {
  private static final String[] PACKAGES = {"com.whatsapp", "com.whatsapp.w4b"};

  private DirectChat() {}

  static void show(Activity activity) {
    Ui.Palette colors = Ui.colors(activity);
    LinearLayout content = Ui.column(activity);
    content.setFocusableInTouchMode(true);
    content.addView(Ui.heading(activity, R.string.new_chat, 23));
    Ui.gap(content, 8);
    TextView intro = Ui.text(activity, activity.getString(R.string.chat_intro), 14, colors.muted(), false);
    content.addView(intro);
    Ui.gap(content, 18);

    Locale device = Resources.getSystem().getConfiguration().getLocales().get(0);
    Locale display = activity.getResources().getConfiguration().getLocales().get(0);
    boolean brazil = "BR".equals(device.getCountry())
        || (device.getCountry().isEmpty() && "pt".equals(display.getLanguage()));
    EditText phone = field(content, R.string.chat_phone, R.string.chat_phone_hint, false);
    TextView guide = Ui.text(activity, activity.getString(brazil
        ? R.string.chat_phone_brazil : R.string.chat_phone_international), 12, colors.muted(), false);
    guide.setPaddingRelative(Ui.dp(activity, 3), Ui.dp(activity, 6), Ui.dp(activity, 3), 0);
    content.addView(guide);
    Ui.gap(content, 14);
    EditText message = field(content, R.string.chat_message, R.string.chat_message_hint, true);
    Ui.gap(content, 18);

    Dialog dialog = Ui.sheet(activity, content);
    TextView launch = Ui.button(activity, activity.getString(R.string.chat_open), true);
    launch.setOnClickListener(view -> {
      String number = internationalNumber(phone.getText().toString(), brazil);
      if (number == null) {
        phone.requestFocus();
        phone.setError(activity.getString(R.string.chat_number_invalid));
        return;
      }
      if (open(activity, number, message.getText().toString())) {
        dialog.dismiss();
      } else {
        Toast.makeText(activity, R.string.chat_unavailable, Toast.LENGTH_LONG).show();
      }
    });
    content.addView(launch, Ui.lp(activity, -1, -2));
    Ui.gap(content, 6);
    TextView cancel = Ui.button(activity, activity.getString(R.string.cancel), false);
    Ui.ripple(cancel, Color.TRANSPARENT, 14);
    cancel.setOnClickListener(view -> dialog.dismiss());
    content.addView(cancel, Ui.lp(activity, -1, -2));
    if (dialog.getWindow() != null) {
      dialog.getWindow().setSoftInputMode(
          WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
              | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }
    content.requestFocus();
    dialog.show();
  }

  private static EditText field(LinearLayout parent, int labelId, int hint, boolean multiline) {
    Activity activity = (Activity) parent.getContext();
    Ui.Palette colors = Ui.colors(activity);
    EditText field = new EditText(activity);
    field.setId(multiline ? R.id.chat_message : R.id.chat_phone);
    field.setSaveEnabled(false);
    // Neither the recipient nor the draft belongs in the app's preferences.
    if (Build.VERSION.SDK_INT >= 26) field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    field.setTextSize(15);
    field.setTextColor(colors.text());
    field.setHintTextColor(colors.muted());
    field.setHint(hint);
    int padding = Ui.dp(activity, 13);
    field.setPaddingRelative(padding, padding, padding, padding);
    field.setInputType(multiline
        ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE
        : InputType.TYPE_CLASS_PHONE);
    int imeOptions = multiline ? EditorInfo.IME_ACTION_NONE : EditorInfo.IME_ACTION_NEXT;
    if (Build.VERSION.SDK_INT >= 26) imeOptions |= EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
    field.setImeOptions(imeOptions);
    field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(multiline ? 4000 : 38)});
    if (multiline) {
      field.setMinLines(2);
      field.setMaxLines(5);
      field.setGravity(Gravity.TOP | Gravity.START);
    } else {
      field.setSingleLine(true);
      field.setTextDirection(View.TEXT_DIRECTION_LTR);
      field.setNextFocusForwardId(R.id.chat_message);
    }
    StateListDrawable background = new StateListDrawable();
    background.addState(new int[] {android.R.attr.state_focused},
        Ui.outline(colors.surface(), colors.accent(), 13, activity));
    background.addState(new int[0], Ui.outline(colors.card(), colors.border(), 13, activity));
    field.setBackground(background);

    TextView label = Ui.text(activity, activity.getString(labelId), 14, colors.text(), true);
    label.setLabelFor(field.getId());
    parent.addView(label);
    Ui.gap(parent, 7);
    parent.addView(field, Ui.lp(activity, -1, -2));
    return field;
  }

  static String internationalNumber(String input, boolean brazil) {
    String value = input.trim();
    boolean international = value.startsWith("+");
    StringBuilder digits = new StringBuilder();
    for (int i = international ? 1 : 0; i < value.length(); i++) {
      char character = value.charAt(i);
      int digit = Character.digit(character, 10);
      if (digit >= 0) digits.append(digit);
      else if (!Character.isWhitespace(character) && !Character.isSpaceChar(character)
          && "()-.".indexOf(character) == -1) return null;
    }
    if (!international && digits.length() >= 2 && digits.substring(0, 2).equals("00")) {
      digits.delete(0, 2);
      international = true;
    }
    if (digits.length() == 0 || digits.charAt(0) == '0') return null;
    if (brazil && !international && (digits.length() == 10 || digits.length() == 11)) {
      digits.insert(0, "55");
    }
    return digits.length() >= 7 && digits.length() <= 15 ? digits.toString() : null;
  }

  static Uri chatUri(String number, String draft) {
    return withDraft(new Uri.Builder().scheme("https").authority("wa.me").appendPath(number), draft);
  }

  private static Uri withDraft(Uri.Builder uri, String draft) {
    if (!draft.trim().isEmpty()) uri.appendQueryParameter("text", draft);
    return uri.build();
  }

  private static boolean open(Activity activity, String number, String draft) {
    Uri[] destinations = {
        withDraft(new Uri.Builder().scheme("whatsapp").authority("send")
            .appendQueryParameter("phone", number), draft),
        chatUri(number, draft),
        withDraft(new Uri.Builder().scheme("https").authority("api.whatsapp.com").appendPath("send")
            .appendQueryParameter("phone", number), draft)
    };
    PackageManager manager = activity.getPackageManager();
    List<Intent> apps = new ArrayList<>(PACKAGES.length);
    for (String target : PACKAGES) {
      for (Uri uri : destinations) {
        Intent intent = new Intent(Intent.ACTION_VIEW, uri).setPackage(target);
        if (intent.resolveActivity(manager) != null) {
          apps.add(intent);
          break;
        }
      }
    }

    if (apps.isEmpty()) return false;
    Intent launch = apps.get(0);
    if (apps.size() > 1) {
      launch = Intent.createChooser(launch, activity.getString(R.string.chat_choose_app));
      launch.putExtra(Intent.EXTRA_ALTERNATE_INTENTS, new Intent[] {apps.get(1)});
    }
    try {
      activity.startActivity(launch);
      return true;
    } catch (ActivityNotFoundException | SecurityException unavailable) {
      return false;
    }
  }
}
