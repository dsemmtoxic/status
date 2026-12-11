package com.toxic.status;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;

public final class ViewerActivity extends Activity implements GestureStage.Listener {
  private static final int CANVAS = 0xff0b100e;
  private static final int PLAYER_SURFACE = 0xff080808;
  private static final float[] PLAYBACK_SPEEDS = {.5f, .75f, 1, 1.25f, 1.5f, 2};
  private static final long CONTROLS_HIDE_DELAY_MS = 4000;
  private static final int TRASH_MEDIA = 202;
  private SaverApp app;
  private Ui.Palette colors, playbackColors;
  private List<MediaItem> items = new ArrayList<>();
  private Set<String> savedKeys = new java.util.HashSet<>();
  private int index, loadGeneration;
  private String session;
  private ExoPlayer player;
  private GestureStage stage;
  private FrameLayout root;
  private ImageView image, play, volume, share, saveButton, trashButton;
  private TextureView texture;
  private TextView title, itemPosition, mediaDate, time, total, speed, hud, error, saveLabel;
  private LinearLayout top, bottom, timeline;
  private View transportDivider;
  private ProgressBar loading;
  private SeekBar seek;
  private Dialog removalDialog;
  private boolean controls = true, resumed, seeking, saving, sharing, playOnResume = true;
  private boolean zoomed, controlsBeforeZoom, playbackFailed, removing, muted;
  private boolean touching, speedMenuOpen;
  private String playbackIcon;
  private long restorePosition;
  private float videoAspect = 1, startBrightness, playbackSpeed = 1;
  private int startVolume;
  private AudioManager audio;
  private final Runnable hideHud =
      () -> {
        if (hud != null) hud.setVisibility(View.GONE);
      };
  private final Runnable hideControls =
      () -> {
        if (canAutoHideControls()) setControls(false);
      };
  private final Runnable ticker =
      new Runnable() {
        @Override
        public void run() {
          updatePlayback();
          if (resumed && !isFinishing() && player != null) app.main.postDelayed(this, 250);
        }
      };

  @Override
  protected void attachBaseContext(Context base) {
    super.attachBaseContext(AppAppearance.withNightMode(AppLanguages.wrap(base), true));
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    if (Build.VERSION.SDK_INT >= 34) {
      overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.viewer_enter, 0);
      overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, R.anim.viewer_exit);
    }
    colors = Ui.colors(this);
    app = (SaverApp) getApplication();
    playbackColors = Ui.colors(AppAppearance.wrap(app));
    audio = (AudioManager) getSystemService(AUDIO_SERVICE);
    setVolumeControlStream(AudioManager.STREAM_MUSIC);
    session = getIntent().getStringExtra("session");
    index = state == null ? getIntent().getIntExtra("index", 0) : state.getInt("index");
    if (state != null) {
      restorePosition = state.getLong("position");
      playOnResume = state.getBoolean("playing", true);
      playbackSpeed = state.getFloat("speed", 1);
      muted = state.getBoolean("muted");
      controls = state.getBoolean("controls", true);
    }
    build();
    app.io.execute(
        () -> {
          try {
            List<MediaItem> result = app.repository.readSession(session);
            Set<String> keys = app.repository.savedKeys();
            app.main.post(
                () -> {
                  if (isDestroyed()) return;
                  items = result;
                  savedKeys = keys;
                  if (items.isEmpty()) {
                    finish();
                    return;
                  }
                  index = Math.max(0, Math.min(index, items.size() - 1));
                  discardUnavailableSaved();
                  if (!isFinishing()) showItem();
                });
          } catch (Exception e) {
            app.main.post(
                () -> {
                  toast(getString(R.string.error_file_gone));
                  finish();
                });
          }
        });
  }

  private int d(float n) {
    return Ui.dp(this, n);
  }

  private MediaItem current() {
    return items.isEmpty() ? null : items.get(index);
  }

  private void build() {
    root = new FrameLayout(this);
    root.setMotionEventSplittingEnabled(false);
    root.setBackgroundColor(CANVAS);
    setContentView(root);
    Ui.edgeToEdge(this, root, false, false);
    stage = new GestureStage(this);
    root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
    texture = new TextureView(this);
    stage.media.addView(texture, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    texture.setVisibility(View.GONE);
    image = new ImageView(this);
    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
    image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    stage.media.addView(image, new FrameLayout.LayoutParams(-1, -1));
    stage.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          if (texture.getVisibility() == View.VISIBLE) fitVideo();
        });
    loading = new ProgressBar(this);
    loading.setIndeterminateTintList(ColorStateList.valueOf(colors.accent()));
    root.addView(loading, new FrameLayout.LayoutParams(d(30), d(30), Gravity.CENTER));
    error = Ui.button(this, getString(R.string.viewer_unavailable), false);
    error.setVisibility(View.GONE);
    root.addView(error, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    error.setOnClickListener(v -> showItem());

    top = Ui.row(this);
    top.setPadding(d(5), d(3), d(5), d(3));
    top.setBackground(Ui.bg(colors.surface(), 20, this));
    ImageView back = control("back", R.string.back_to_grid);
    back.setOnClickListener(v -> finish());
    top.addView(back, Ui.lp(this, 48, 48));
    LinearLayout headings = Ui.column(this);
    headings.setPaddingRelative(d(6), 0, d(6), 0);
    LinearLayout titleRow = Ui.row(this);
    title = Ui.text(this, getString(R.string.status_label), 16, colors.text(), true);
    title.setSingleLine(true);
    title.setEllipsize(android.text.TextUtils.TruncateAt.END);
    titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    itemPosition = Ui.text(this, "", 12, colors.muted(), false);
    titleRow.addView(itemPosition);
    headings.addView(titleRow, Ui.lp(this, -1, -2));
    mediaDate = Ui.text(this, "", 12, colors.muted(), false);
    mediaDate.setPadding(0, d(4), 0, 0);
    mediaDate.setVisibility(View.GONE);
    headings.addView(mediaDate, Ui.lp(this, -1, -2));
    top.addView(headings, new LinearLayout.LayoutParams(0, -2, 1));
    trashButton = Ui.iconButton(
        this, "trash", getString(R.string.move_to_trash), colors.danger(), 0xff39302e);
    trashButton.setPadding(d(8), d(8), d(8), d(8));
    Ui.ripple(trashButton, 0xff39302e, 22);
    trashButton.setVisibility(View.GONE);
    trashButton.setOnClickListener(v -> confirmRemoval());
    LinearLayout.LayoutParams trashLp = Ui.lp(this, 44, 44);
    trashLp.setMarginStart(d(4));
    trashLp.setMarginEnd(d(2));
    top.addView(trashButton, trashLp);
    root.addView(top, floatingPanel(Gravity.TOP));

    bottom = Ui.column(this);
    bottom.setPadding(d(8), d(6), d(8), d(6));
    bottom.setBackground(Ui.bg(colors.surface(), 21, this));
    buildTimeline();
    bottom.addView(timeline);
    transportDivider = new View(this);
    transportDivider.setBackgroundColor(0x23ffffff);
    LinearLayout.LayoutParams divider = new LinearLayout.LayoutParams(-1, d(1));
    divider.setMargins(d(12), d(6), d(12), d(5));
    bottom.addView(transportDivider, divider);
    LinearLayout actions = Ui.row(this);
    share = control("share", R.string.share_media);
    addAction(actions, share, R.string.viewer_share, this::share);
    saveButton = control("download", R.string.save_to_gallery);
    saveLabel = addAction(actions, saveButton, R.string.viewer_save, this::save);
    bottom.addView(actions, Ui.lp(this, -1, -2));
    root.addView(bottom, floatingPanel(Gravity.BOTTOM));

    hud = Ui.text(this, "", 16, colors.text(), true);
    hud.setGravity(Gravity.CENTER);
    hud.setPadding(d(20), d(14), d(20), d(14));
    hud.setBackground(Ui.bg(colors.surface(), 16, this));
    hud.setVisibility(View.GONE);
    root.addView(hud, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
  }

  private FrameLayout.LayoutParams floatingPanel(int gravity) {
    FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, gravity);
    params.setMargins(d(12), d(8), d(12), d(8));
    return params;
  }

  private ImageView control(String name, int label) {
    return Ui.iconButton(this, name, getString(label), colors.text(), Color.TRANSPARENT);
  }

  private TextView addAction(LinearLayout row, ImageView icon, int label, Runnable action) {
    LinearLayout cell = Ui.column(this);
    cell.setGravity(Gravity.CENTER);
    cell.setPadding(d(2), 0, d(2), d(5));
    Ui.ripple(cell, Color.TRANSPARENT, 14);
    cell.setOnClickListener(
        v -> {
          if (icon.isEnabled()) action.run();
        });
    cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    icon.setOnClickListener(v -> action.run());
    icon.setPadding(d(6), d(7), d(6), d(5));
    cell.addView(icon, Ui.lp(this, 36, 36));
    TextView caption = Ui.text(this, getString(label), 12, colors.muted(), true);
    caption.setGravity(Gravity.CENTER);
    caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    cell.addView(caption, Ui.lp(this, -1, -2));
    row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
    return caption;
  }

  private void buildTimeline() {
    timeline = Ui.column(this);
    timeline.setVisibility(View.GONE);
    timeline.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
    timeline.setPadding(d(8), 0, d(8), 0);
    seek = new SeekBar(this, null, 0, R.style.StatusVideoSeek);
    seek.setMax(1000);
    seek.setContentDescription(getString(R.string.video_progress));
    seek.setPadding(d(6), 0, d(6), 0);
    styleSeekBar();
    timeline.addView(seek, Ui.lp(this, -1, 44));

    LinearLayout labels = Ui.row(this);
    labels.setPadding(d(6), 0, d(6), 0);
    time = Ui.text(this, Ui.time(0), 13, Color.WHITE, true);
    time.setFontFeatureSettings("tnum");
    time.setTextDirection(View.TEXT_DIRECTION_LTR);
    labels.addView(time, new LinearLayout.LayoutParams(0, -2, 1));
    total = Ui.text(this, Ui.time(0), 13, Color.WHITE, true);
    total.setFontFeatureSettings("tnum");
    total.setGravity(Gravity.END);
    total.setTextDirection(View.TEXT_DIRECTION_LTR);
    labels.addView(total, Ui.lp(this, -2, -2));
    timeline.addView(labels);

    LinearLayout transport = Ui.row(this);
    transport.setGravity(Gravity.CENTER);
    speed = Ui.text(this, "", 15, Color.WHITE, true);
    speed.setGravity(Gravity.CENTER);
    speed.setFocusable(true);
    Ui.ripple(speed, Color.TRANSPARENT, 24);
    speed.setOnClickListener(this::showSpeeds);
    transport.addView(speed, new LinearLayout.LayoutParams(0, d(48), 1));

    play = whiteControl("pause", getString(R.string.pause_video));
    play.setImageDrawable(new Icons("pause", playbackColors.onAccent()));
    play.setOnClickListener(v -> togglePlaying());
    play.setPadding(d(14), d(14), d(14), d(14));
    Ui.ripple(play, playbackColors.accent(), 29);
    LinearLayout.LayoutParams playLp = Ui.lp(this, 58, 58);
    playLp.setMargins(d(5), 0, d(5), 0);
    transport.addView(play, playLp);

    volume = whiteControl("volume", getString(R.string.mute_video));
    volume.setOnClickListener(v -> {
      muted = !muted;
      applyVolume();
      autoHide();
    });
    transport.addView(volume, new LinearLayout.LayoutParams(0, d(48), 1));
    timeline.addView(transport, Ui.lp(this, -1, 69));
    updateSpeedLabel();
    applyVolume();

    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          @Override
          public void onStartTrackingTouch(SeekBar bar) {
            seeking = true;
            app.main.removeCallbacks(hideControls);
          }

          @Override
          public void onStopTrackingTouch(SeekBar bar) {
            seekToProgress(bar.getProgress());
            seeking = false;
            autoHide();
          }

          @Override
          public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
            if (!fromUser || player == null || player.getDuration() <= 0) return;
            if (seeking) time.setText(Ui.time(player.getDuration() * progress / 1000));
            else seekToProgress(progress);
          }
        });
  }

  private ImageView whiteControl(String icon, String description) {
    ImageView button = Ui.iconButton(this, icon, description, Color.WHITE, Color.TRANSPARENT);
    Ui.ripple(button, Color.TRANSPARENT, 24);
    return button;
  }

  private void styleSeekBar() {
    Drawable track = Ui.bg(0x54ffffff, 10, this);
    Drawable buffer = new ClipDrawable(Ui.bg(0x38ffffff, 10, this), Gravity.START, ClipDrawable.HORIZONTAL);
    Drawable elapsed = new ClipDrawable(
        Ui.bg(playbackColors.accent(), 10, this), Gravity.START, ClipDrawable.HORIZONTAL);
    LayerDrawable layers = new LayerDrawable(new Drawable[] {track, buffer, elapsed});
    layers.setId(0, android.R.id.background);
    layers.setId(1, android.R.id.secondaryProgress);
    layers.setId(2, android.R.id.progress);
    for (int i = 0; i < layers.getNumberOfLayers(); i++) {
      layers.setLayerHeight(i, d(14));
      layers.setLayerGravity(i, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
    }
    seek.setProgressTintList(null);
    seek.setProgressBackgroundTintList(null);
    seek.setSecondaryProgressTintList(null);
    seek.setProgressDrawable(layers);
    GradientDrawable thumb = Ui.bg(playbackColors.accent(), 3, this);
    thumb.setSize(d(5), d(36));
    seek.setThumb(thumb);
    seek.setThumbTintList(null);
    seek.setSplitTrack(false);
    seek.setThumbOffset(d(2.5f));
  }

  private String seekLabel(int seconds) {
    return getString(seconds > 0 ? R.string.seek_forward : R.string.seek_backward, Math.abs(seconds));
  }

  private String speedLabel(float value) {
    return java.text.NumberFormat.getNumberInstance(getResources().getConfiguration().getLocales().get(0))
        .format(value) + "×";
  }

  private void updateSpeedLabel() {
    String label = speedLabel(playbackSpeed);
    speed.setText(label);
    speed.setContentDescription(getString(R.string.video_speed, label));
  }

  private void showSpeeds(View anchor) {
    PopupMenu menu = new PopupMenu(this, anchor);
    for (int i = 0; i < PLAYBACK_SPEEDS.length; i++) {
      float value = PLAYBACK_SPEEDS[i];
      menu.getMenu().add(1, i, i, speedLabel(value))
          .setCheckable(true).setChecked(value == playbackSpeed);
    }
    menu.getMenu().setGroupCheckable(1, true, true);
    menu.setOnMenuItemClickListener(item -> {
      playbackSpeed = PLAYBACK_SPEEDS[item.getItemId()];
      if (player != null) player.setPlaybackSpeed(playbackSpeed);
      updateSpeedLabel();
      return true;
    });
    speedMenuOpen = true;
    app.main.removeCallbacks(hideControls);
    menu.setOnDismissListener(popup -> {
      speedMenuOpen = false;
      autoHide();
    });
    menu.show();
  }

  private void applyVolume() {
    if (player != null) player.setVolume(muted ? 0 : 1);
    volume.setImageDrawable(new Icons(muted ? "muted" : "volume", Color.WHITE));
    volume.setContentDescription(getString(muted ? R.string.unmute_video : R.string.mute_video));
  }

  private void seekToProgress(int progress) {
    if (player != null && player.getDuration() > 0) {
      player.seekTo(player.getDuration() * progress / 1000);
    }
  }

  private void showItem() {
    showItem(null);
  }

  private void showItem(Drawable preview) {
    MediaItem item = current();
    if (item == null) return;
    int request = ++loadGeneration;
    releasePlayer();
    playbackFailed = false;
    seeking = false;
    error.setVisibility(View.GONE);
    stage.configure(item.video, this);
    if (preview == null) {
      Bitmap cached = app.thumbnails.cachedPreview(item);
      if (cached == null) image.setImageDrawable(null);
      else image.setImageBitmap(cached);
    } else image.setImageDrawable(preview);
    Drawable poster = image.getDrawable();
    boolean hasPoster = poster != null;
    image.setVisibility(!item.video || hasPoster ? View.VISIBLE : View.GONE);
    texture.setVisibility(item.video ? View.VISIBLE : View.GONE);
    if (hasPoster) stage.aspect(poster.getIntrinsicWidth() / (float) poster.getIntrinsicHeight());
    loading.setVisibility(hasPoster ? View.GONE : View.VISIBLE);
    prepareNeighbors();
    title.setText(item.video ? R.string.viewer_video : R.string.viewer_photo);
    updatePosition();
    showMediaDate(item, request);
    trashButton.setVisibility(item.saved ? View.VISIBLE : View.GONE);
    trashButton.setContentDescription(
        getString(
            StatusRepository.supportsTrash(item) ? R.string.move_to_trash : R.string.delete_saved));
    timeline.setVisibility(item.video ? View.VISIBLE : View.GONE);
    transportDivider.setVisibility(item.video ? View.VISIBLE : View.GONE);
    bottom.setBackground(item.video ? Ui.bg(PLAYER_SURFACE, 0, this) : Ui.bg(colors.surface(), 21, this));
    FrameLayout.LayoutParams panel = floatingPanel(Gravity.BOTTOM);
    if (item.video) panel.setMargins(0, 0, 0, 0);
    bottom.setLayoutParams(panel);
    time.setText(Ui.time(0));
    total.setText(Ui.time(0));
    seek.setProgress(0);
    seek.setSecondaryProgress(0);
    updateSaveButton();
    setControls(controls);
    if (item.video) {
      videoAspect = hasPoster ? poster.getIntrinsicWidth() / (float) poster.getIntrinsicHeight() : 9f / 16;
      fitVideo();
      player = new ExoPlayer.Builder(this).build();
      player.setRepeatMode(Player.REPEAT_MODE_ONE);
      player.setPlaybackSpeed(playbackSpeed);
      applyVolume();
      player.setVideoTextureView(texture);
      player.setAudioAttributes(
          new AudioAttributes.Builder()
              .setUsage(C.USAGE_MEDIA)
              .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
              .build(),
          true);
      player.setHandleAudioBecomingNoisy(true);
      player.addListener(
          new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
              if (request != loadGeneration) return;
              loading.setVisibility(
                  state == Player.STATE_BUFFERING && image.getDrawable() == null
                      ? View.VISIBLE : View.GONE);
              updatePlayback();
            }

            @Override
            public void onIsPlayingChanged(boolean playing) {
              if (request != loadGeneration) return;
              stage.setKeepScreenOn(playing);
              updatePlayback();
            }

            @Override
            public void onVideoSizeChanged(VideoSize size) {
              if (request == loadGeneration && size.width > 0 && size.height > 0) {
                videoAspect = size.width * size.pixelWidthHeightRatio / size.height;
                fitVideo();
              }
            }

            @Override
            public void onRenderedFirstFrame() {
              if (request != loadGeneration) return;
              loading.setVisibility(View.GONE);
              image.setVisibility(View.GONE);
              image.setImageDrawable(null);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
              if (request == loadGeneration) showError();
            }
          });
      player.setMediaItem(androidx.media3.common.MediaItem.fromUri(item.uri));
      player.prepare();
      if (restorePosition > 0) {
        player.seekTo(restorePosition);
        restorePosition = 0;
      }
      player.setPlayWhenReady(resumed && playOnResume);
      if (resumed) app.main.post(ticker);
    } else {
      app.main.removeCallbacks(ticker);
      app.io.execute(
          () -> {
            Bitmap bitmap = null;
            try {
              bitmap = app.thumbnails.image(item, 2400);
            } catch (Exception | OutOfMemoryError ignored) {
            }
            Bitmap result = bitmap;
            app.main.post(
                () -> {
                  if (isDestroyed() || request != loadGeneration) {
                    if (result != null) result.recycle();
                    return;
                  }
                  loading.setVisibility(View.GONE);
                  if (result == null) {
                    showError();
                    return;
                  }
                  image.setImageBitmap(result);
                  stage.aspect(result.getWidth() / (float) result.getHeight());
                });
          });
    }
  }

  private void prepareNeighbors() {
    boolean previous = index > 0;
    boolean next = index + 1 < items.size();
    stage.setNeighbors(previous, next);
    loadNeighbor(stage.previousPreview, previous ? items.get(index - 1) : null);
    loadNeighbor(stage.nextPreview, next ? items.get(index + 1) : null);
  }

  private void loadNeighbor(ImageView view, MediaItem item) {
    if (item != null) app.thumbnails.loadPreview(item, view);
    else {
      view.setTag(null);
      view.setImageDrawable(null);
    }
  }

  private void fitVideo() {
    if (stage.getWidth() == 0 || stage.getHeight() == 0 || videoAspect <= 0) return;
    int width = stage.getWidth(), height = Math.round(width / videoAspect);
    if (height > stage.getHeight()) {
      height = stage.getHeight();
      width = Math.round(height * videoAspect);
    }
    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) texture.getLayoutParams();
    if (lp.width != width || lp.height != height) {
      lp.width = width;
      lp.height = height;
      lp.gravity = Gravity.CENTER;
      texture.setLayoutParams(lp);
    }
    stage.aspect(videoAspect);
  }

  private void showError() {
    playbackFailed = true;
    loading.setVisibility(View.GONE);
    error.setVisibility(View.VISIBLE);
    timeline.setVisibility(View.GONE);
    stage.setKeepScreenOn(false);
  }

  private void releasePlayer() {
    if (player != null) {
      player.release();
      player = null;
    }
    stage.setKeepScreenOn(false);
    app.main.removeCallbacks(hideControls);
    app.main.removeCallbacks(ticker);
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    if (player != null) {
      player.setPlayWhenReady(playOnResume);
      app.main.removeCallbacks(ticker);
      app.main.post(ticker);
    }
    if (!items.isEmpty()) refreshSavedState();
    autoHide();
  }

  private void refreshSavedState() {
    app.io.execute(
        () -> {
          Set<String> keys;
          try {
            keys = app.repository.savedKeys();
          } catch (RuntimeException e) {
            return;
          }
          app.main.post(
              () -> {
                if (isFinishing() || isDestroyed()) return;
                savedKeys = keys;
                if (discardUnavailableSaved()) {
                  if (!isFinishing()) {
                    restorePosition = 0;
                    showItem();
                  }
                } else {
                  updateSaveButton();
                }
              });
        });
  }

  private boolean discardUnavailableSaved() {
    MediaItem selected = current();
    if (selected == null || !selected.saved) return false;
    int previousSize = items.size();
    items.removeIf(item -> item.saved && !savedKeys.contains(item.key));
    if (items.isEmpty()) {
      finish();
      return true;
    }
    int previousIndex = items.indexOf(selected);
    index = previousIndex >= 0 ? previousIndex : Math.min(index, items.size() - 1);
    updatePosition();
    if (previousIndex >= 0 && items.size() != previousSize) {
      stage.cancelPaging();
      prepareNeighbors();
    }
    return previousIndex < 0;
  }

  private void updatePosition() {
    itemPosition.setText(getString(R.string.viewer_position, index + 1, items.size()));
  }

  private void showMediaDate(MediaItem item, int request) {
    long timestamp = item.mediaTimestamp > 0 ? item.mediaTimestamp : item.modified;
    renderMediaDate(timestamp, item.saved && item.mediaTimestamp <= 0);
    app.thumbnails.loadEmbeddedDate(
        item,
        embedded -> {
          if (!isFinishing() && !isDestroyed() && request == loadGeneration) {
            renderMediaDate(embedded, false);
          }
        });
  }

  private void renderMediaDate(long timestamp, boolean savedDate) {
    mediaDate.setVisibility(timestamp > 0 ? View.VISIBLE : View.GONE);
    if (timestamp <= 0) return;
    Date date = new Date(timestamp);
    mediaDate.setText(
        getString(
            savedDate ? R.string.viewer_saved_date : R.string.viewer_media_date,
            DateFormat.getDateFormat(this).format(date),
            DateFormat.getTimeFormat(this).format(date)));
  }

  @Override
  protected void onPause() {
    super.onPause();
    resumed = false;
    touching = false;
    if (player != null) {
      playOnResume = player.getPlayWhenReady();
      player.pause();
    }
    app.main.removeCallbacks(hideControls);
    app.main.removeCallbacks(ticker);
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putInt("index", index);
    state.putLong("position", player == null ? 0 : player.getCurrentPosition());
    state.putBoolean("playing", playOnResume);
    state.putFloat("speed", playbackSpeed);
    state.putBoolean("muted", muted);
    state.putBoolean("controls", controls);
  }

  @Override
  protected void onDestroy() {
    super.onDestroy();
    loadGeneration++;
    app.main.removeCallbacks(ticker);
    app.main.removeCallbacks(hideHud);
    releasePlayer();
    if (removalDialog != null) removalDialog.dismiss();
    stage.previousPreview.setTag(null);
    stage.nextPreview.setTag(null);
    image.setImageDrawable(null);
  }

  @Override
  public void finish() {
    super.finish();
    if (Build.VERSION.SDK_INT < 34) overridePendingTransition(0, R.anim.viewer_exit);
  }

  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      touching = true;
      app.main.removeCallbacks(hideControls);
    }
    boolean handled = super.dispatchTouchEvent(event);
    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
      touching = false;
      autoHide();
    }
    return handled;
  }

  @Override
  public void navigate(int direction) {
    if (items.isEmpty() || index + direction < 0 || index + direction >= items.size()) return;
    controlsBeforeZoom = false;
    ImageView neighbor = direction > 0 ? stage.nextPreview : stage.previousPreview;
    Drawable preview = neighbor.getDrawable();
    Drawable.ConstantState state = preview == null ? null : preview.getConstantState();
    index += direction;
    restorePosition = 0;
    playOnResume = true;
    showItem(state == null ? null : state.newDrawable(getResources()));
  }

  @Override
  public void tap() {
    setControls(!controls);
  }

  private void setControls(boolean visible) {
    controls = visible;
    showPanel(top, visible, -d(10));
    showPanel(bottom, visible, d(10));
    if (visible) autoHide();
    else app.main.removeCallbacks(hideControls);
  }

  private void showPanel(View view, boolean visible, float offset) {
    if (visible) {
      if (view.getVisibility() != View.VISIBLE) Ui.reveal(view, offset);
      else {
        view.animate().cancel();
        view.animate().alpha(1).translationY(0).setDuration(165).start();
      }
    } else if (view.getVisibility() == View.VISIBLE) {
      view.animate().cancel();
      if (!Ui.animationsEnabled()) {
        view.setVisibility(View.GONE);
      } else {
        view.animate()
            .alpha(0)
            .translationY(offset)
            .setDuration(135)
            .withEndAction(
                () -> {
                  if (!controls) view.setVisibility(View.GONE);
                })
            .start();
      }
    }
  }

  private void autoHide() {
    app.main.removeCallbacks(hideControls);
    if (canAutoHideControls()) app.main.postDelayed(hideControls, CONTROLS_HIDE_DELAY_MS);
  }

  private boolean canAutoHideControls() {
    return resumed && controls && current() != null && !touching && !seeking
        && !speedMenuOpen && removalDialog == null;
  }

  @Override
  public void zoomChanged(float scale) {
    boolean isZoomed = scale > 1.01f;
    if (zoomed == isZoomed) return;
    zoomed = isZoomed;
    if (zoomed) {
      controlsBeforeZoom = controls;
      setControls(false);
    } else {
      setControls(controls || controlsBeforeZoom);
    }
  }

  @Override
  public void seek(int seconds) {
    if (player == null || player.getDuration() <= 0) return;
    long position =
        Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + seconds * 1000L));
    player.seekTo(position);
    showHud(seekLabel(seconds));
    updatePlayback();
    autoHide();
  }

  private void togglePlaying() {
    if (player == null || playbackFailed) return;
    if (player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED) {
      player.pause();
      playOnResume = false;
    } else {
      if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
      player.play();
      playOnResume = true;
    }
    updatePlayback();
    autoHide();
  }

  private void updatePlayback() {
    if (player == null || playbackFailed) return;
    boolean ended = player.getPlaybackState() == Player.STATE_ENDED;
    boolean playing = !ended && player.getPlayWhenReady();
    String icon = ended ? "replay" : playing ? "pause" : "play";
    if (!icon.equals(playbackIcon)) {
      playbackIcon = icon;
      play.setImageDrawable(new Icons(icon, playbackColors.onAccent()));
      play.setContentDescription(
          getString(
              ended
                  ? R.string.replay_video
                  : playing ? R.string.pause_video : R.string.play_video));
    }
    long duration = Math.max(0, player.getDuration()),
        position = Math.max(0, player.getCurrentPosition());
    seek.setEnabled(duration > 0);
    if (!seeking) {
      time.setText(Ui.time(position));
      seek.setProgress(duration > 0 ? (int) (position * 1000 / duration) : 0);
    }
    if (duration > 0) {
      seek.setSecondaryProgress((int) (player.getBufferedPosition() * 1000 / duration));
    }
    total.setText(Ui.time(duration));
  }

  @Override
  public void adjustmentStart() {
    float bright = getWindow().getAttributes().screenBrightness;
    if (bright < 0) {
      try {
        bright =
            Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f;
      } catch (Exception e) {
        bright = .5f;
      }
    }
    startBrightness = bright;
    startVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
  }

  @Override
  public void adjust(boolean brightness, float delta) {
    if (brightness) {
      float value = Math.max(.03f, Math.min(1, startBrightness + delta));
      WindowManager.LayoutParams attributes = getWindow().getAttributes();
      attributes.screenBrightness = value;
      getWindow().setAttributes(attributes);
      showHud(getString(R.string.brightness_value, Math.round(value * 100)));
    } else {
      int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
          value = Math.max(0, Math.min(max, startVolume + Math.round(delta * max)));
      try {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0);
      } catch (SecurityException ignored) {
      }
      if (muted) {
        muted = false;
        applyVolume();
      }
      showHud(getString(R.string.volume_value, Math.round(value * 100f / Math.max(1, max))));
    }
    app.main.removeCallbacks(hideControls);
  }

  private void showHud(String text) {
    hud.setText(text);
    hud.setVisibility(View.VISIBLE);
    app.main.removeCallbacks(hideHud);
    app.main.postDelayed(hideHud, 900);
  }

  private void updateSaveButton() {
    MediaItem item = current();
    boolean isSaved = item != null && (item.saved || savedKeys.contains(item.key));
    saveButton.setImageDrawable(new Icons(isSaved ? "check" : "download", colors.accent()));
    saveButton.setContentDescription(
        saving
            ? getString(R.string.saving)
            : isSaved ? getString(R.string.saved_to_gallery) : getString(R.string.save_to_gallery));
    saveButton.setAlpha(saving ? .6f : 1);
    saveLabel.setText(isSaved ? R.string.viewer_saved : R.string.viewer_save);
    saveLabel.setTextColor(colors.accent());
    saveButton.setEnabled(!saving && !isSaved && item != null);
  }

  private void save() {
    MediaItem item = current();
    if (item == null || saving || item.saved || savedKeys.contains(item.key)) return;
    if (Build.VERSION.SDK_INT <= 28
        && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.WRITE_EXTERNAL_STORAGE}, 201);
      return;
    }
    saving = true;
    updateSaveButton();
    app.io.execute(
        () -> {
          try {
            app.repository.save(item);
            app.main.post(
                () -> {
                  saving = false;
                  savedKeys.add(item.key);
                  if (!isDestroyed()) {
                    updateSaveButton();
                    toast(getString(R.string.saved_to_gallery));
                  }
                });
          } catch (Exception e) {
            app.main.post(
                () -> {
                  saving = false;
                  if (!isDestroyed()) {
                    updateSaveButton();
                    toast(getString(R.string.error_save));
                  }
                });
          }
        });
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == 201) {
      if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) save();
      else toast(getString(R.string.permission_storage));
    }
  }

  private void share() {
    MediaItem item = current();
    if (item == null || sharing) return;
    sharing = true;
    share.setAlpha(.5f);
    app.io.execute(
        () -> {
          try {
            Uri uri = app.repository.shareUri(item);
            app.main.post(
                () -> {
                  sharing = false;
                  if (isDestroyed()) return;
                  share.setAlpha(1);
                  Intent send =
                      new Intent(Intent.ACTION_SEND)
                          .setType(item.mime)
                          .putExtra(Intent.EXTRA_STREAM, uri)
                          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                  send.setClipData(ClipData.newRawUri(getString(R.string.status_label), uri));
                  try {
                    startActivity(Intent.createChooser(send, getString(R.string.share_media)));
                  } catch (Exception e) {
                    toast(getString(R.string.error_no_share));
                  }
                });
          } catch (Exception e) {
            app.main.post(
                () -> {
                  sharing = false;
                  if (!isDestroyed()) {
                    share.setAlpha(1);
                    toast(getString(R.string.error_share));
                  }
                });
          }
        });
  }

  private void confirmRemoval() {
    MediaItem item = current();
    if (item == null || !item.saved || removing || removalDialog != null) return;
    stage.cancelPaging();
    boolean canTrash = StatusRepository.supportsTrash(item);
    LinearLayout box = Ui.column(this);
    ImageView symbol = Ui.icon(this, "trash", colors.danger());
    symbol.setBackground(Ui.bg(0xff39302e, 24, this));
    symbol.setPadding(d(11), d(11), d(11), d(11));
    box.addView(symbol, Ui.lp(this, 48, 48));
    Ui.gap(box, 13);
    box.addView(Ui.text(this, getString(canTrash ? R.string.trash_title : R.string.delete_title),
        22, colors.text(), true));
    Ui.gap(box, 10);
    TextView text = Ui.text(this, getString(canTrash ? R.string.trash_body : R.string.delete_body),
        15, colors.muted(), false);
    text.setLineSpacing(d(4), 1);
    box.addView(text);
    Ui.gap(box, 20);
    TextView remove = Ui.button(this,
        getString(canTrash ? R.string.move_to_trash : R.string.delete_file), true);
    remove.setTextColor(0xff50201d);
    Ui.ripple(remove, colors.danger(), 20);
    box.addView(remove, Ui.lp(this, -1, -2));
    Ui.gap(box, 6);
    TextView cancel = Ui.button(this, getString(R.string.cancel), false);
    Ui.ripple(cancel, Color.TRANSPARENT, 20);
    cancel.setTextColor(colors.text());
    box.addView(cancel, Ui.lp(this, -1, -2));
    Dialog dialog = Ui.sheet(this, box);
    removalDialog = dialog;
    app.main.removeCallbacks(hideControls);
    dialog.setOnDismissListener(dismissed -> {
      removalDialog = null;
      autoHide();
    });
    cancel.setOnClickListener(v -> dialog.dismiss());
    remove.setOnClickListener(v -> {
      dialog.dismiss();
      removeSaved(item, canTrash);
    });
    dialog.show();
  }

  private void removeSaved(MediaItem item, boolean canTrash) {
    removing = true;
    trashButton.setEnabled(false);
    app.io.execute(
        () -> {
          try {
            if (canTrash && Build.VERSION.SDK_INT >= 30) app.repository.trashSaved(item);
            else app.repository.deleteSaved(item);
            app.main.post(
                () -> {
                  if (!trashActionFinished()) return;
                  savedKeys.remove(item.key);
                  if (discardUnavailableSaved() && !isFinishing()) {
                    restorePosition = 0;
                    showItem();
                  }
                  toast(getString(canTrash ? R.string.moved_to_trash : R.string.file_deleted));
                });
          } catch (SecurityException e) {
            app.main.post(
                () -> {
                  if (!trashActionFinished()) return;
                  if (canTrash && Build.VERSION.SDK_INT >= 30) requestTrash(item);
                  else toast(getString(R.string.error_delete));
                });
          } catch (Exception e) {
            app.main.post(
                () -> {
                  if (trashActionFinished()) toast(getString(R.string.error_delete));
                });
          }
        });
  }

  private boolean trashActionFinished() {
    if (isFinishing() || isDestroyed()) return false;
    removing = false;
    trashButton.setEnabled(true);
    return true;
  }

  @androidx.annotation.RequiresApi(30)
  private void requestTrash(MediaItem item) {
    try {
      PendingIntent request =
          MediaStore.createTrashRequest(
              getContentResolver(), Collections.singletonList(item.uri), true);
      startIntentSenderForResult(request.getIntentSender(), TRASH_MEDIA, null, 0, 0, 0);
    } catch (IntentSender.SendIntentException | RuntimeException e) {
      toast(getString(R.string.error_delete));
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == TRASH_MEDIA && result == RESULT_OK) {
      refreshSavedState();
      toast(getString(R.string.moved_to_trash));
    }
  }

  private void toast(String text) {
    Toast.makeText(this, text, Toast.LENGTH_LONG).show();
  }
}
