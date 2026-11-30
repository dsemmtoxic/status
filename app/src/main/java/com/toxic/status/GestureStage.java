package com.toxic.status;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Fits and zooms the current media, and moves it alongside the neighboring previews. */
final class GestureStage extends FrameLayout {
  interface Listener {
    void tap();

    void seek(int seconds);

    void navigate(int direction);

    void adjustmentStart();

    void adjust(boolean brightness, float delta);

    void zoomChanged(float scale);
  }

  private static final float MAX_ZOOM = 5;
  private static final float PAN_GAIN = 1.20f;
  final FrameLayout media;
  final ImageView previousPreview, nextPreview;
  private final GestureDetector taps;
  private final int slop;
  private final int pageGap;
  private final float panSlop;
  private Listener listener;
  private ValueAnimator zoomAnimation, pageAnimation;
  private VelocityTracker velocity;
  private int activePointer = MotionEvent.INVALID_POINTER_ID;
  private float scale = 1, panX, panY, aspect = 1;
  private float pageX;
  private float downX, downY, lastX, lastY;
  private float pinchSpan, pinchFocusX, pinchFocusY;
  private boolean video, multiple, dragging, adjusting, paging, hasPrevious, hasNext;

  GestureStage(Context context) {
    super(context);
    setClickable(true);
    pageGap = Ui.dp(context, 10);
    previousPreview = addPreview(context);
    nextPreview = addPreview(context);
    media = new FrameLayout(context);
    addView(media, new LayoutParams(-1, -1));
    slop = ViewConfiguration.get(context).getScaledTouchSlop();
    panSlop = Math.max(1, slop * .4f);
    taps =
        new GestureDetector(
            context,
            new GestureDetector.SimpleOnGestureListener() {
              @Override
              public boolean onDown(MotionEvent event) {
                return true;
              }

              @Override
              public boolean onSingleTapConfirmed(MotionEvent event) {
                if (!multiple) performClick();
                return true;
              }

              @Override
              public boolean onDoubleTap(MotionEvent event) {
                if (listener == null) return true;
                if (video && (event.getX() < getWidth() * .3f || event.getX() > getWidth() * .7f)) {
                  listener.seek(event.getX() < getWidth() / 2f ? -5 : 5);
                } else {
                  toggleZoom(event.getX(), event.getY());
                }
                return true;
              }
            });
    taps.setIsLongpressEnabled(false);
  }

  private ImageView addPreview(Context context) {
    ImageView preview = new ImageView(context);
    preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
    preview.setVisibility(INVISIBLE);
    preview.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    addView(preview, new LayoutParams(-1, -1));
    return preview;
  }

  void configure(boolean video, Listener listener) {
    this.video = video;
    this.listener = listener;
    aspect = 1;
    reset();
    cancelPaging();
  }

  void setNeighbors(boolean previous, boolean next) {
    if (hasPrevious != previous || hasNext != next) cancelPaging();
    hasPrevious = previous;
    hasNext = next;
    positionPages();
  }

  void cancelPaging() {
    paging = false;
    if (pageAnimation != null) {
      ValueAnimator animation = pageAnimation;
      pageAnimation = null;
      animation.cancel();
    }
    setPageX(0);
  }

  void aspect(float aspect) {
    this.aspect = aspect > 0 && Float.isFinite(aspect) ? aspect : 1;
    applyTransform();
  }

  float zoom() {
    return scale;
  }

  void reset() {
    stopZoomAnimation();
    panX = panY = 0;
    setScale(1);
  }

  private void toggleZoom(float x, float y) {
    animateZoom(scale > 1.01f ? 1 : 2.5f, x, y);
  }

  private void animateZoom(float target, float x, float y) {
    stopZoomAnimation();
    if (target == scale) return;
    float startScale = scale, startX = panX, startY = panY;
    float focusX = x - getWidth() / 2f, focusY = y - getHeight() / 2f;
    zoomAnimation = ValueAnimator.ofFloat(startScale, target);
    zoomAnimation.setDuration(180);
    zoomAnimation.setInterpolator(new DecelerateInterpolator());
    zoomAnimation.addUpdateListener(
        animation -> {
          float next = (float) animation.getAnimatedValue();
          panX = focusX - (focusX - startX) * next / startScale;
          panY = focusY - (focusY - startY) * next / startScale;
          setScale(next);
        });
    zoomAnimation.start();
  }

  private void stopZoomAnimation() {
    if (zoomAnimation != null) {
      zoomAnimation.cancel();
      zoomAnimation = null;
    }
  }

  private void setScale(float next) {
    boolean changed = scale != next;
    scale = next;
    applyTransform();
    if (changed && listener != null) listener.zoomChanged(scale);
  }

  private void applyTransform() {
    float width = getWidth(), height = getHeight();
    float fittedWidth = Math.min(width, height * aspect);
    float fittedHeight = fittedWidth / aspect;
    float limitX = Math.max(0, (fittedWidth * scale - width) / 2);
    float limitY = Math.max(0, (fittedHeight * scale - height) / 2);
    panX = Math.max(-limitX, Math.min(limitX, panX));
    panY = Math.max(-limitY, Math.min(limitY, panY));
    media.setPivotX(width / 2);
    media.setPivotY(height / 2);
    media.setScaleX(scale);
    media.setScaleY(scale);
    media.setTranslationX(panX + pageX);
    media.setTranslationY(panY);
  }

  private int layoutSign() {
    return getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -1 : 1;
  }

  private int pageStep() {
    return getWidth() + pageGap;
  }

  private int directionFor(float offset) {
    return offset * layoutSign() < 0 ? 1 : -1;
  }

  private boolean hasPage(int direction) {
    return direction > 0 ? hasNext : hasPrevious;
  }

  private void positionPages() {
    float step = pageStep() * layoutSign();
    previousPreview.setTranslationX(pageX - step);
    nextPreview.setTranslationX(pageX + step);
    previousPreview.setVisibility(hasPrevious && pageX * layoutSign() > pageGap ? VISIBLE : INVISIBLE);
    nextPreview.setVisibility(hasNext && pageX * layoutSign() < -pageGap ? VISIBLE : INVISIBLE);
  }

  private void setPageX(float offset) {
    pageX = offset;
    media.setTranslationX(panX + offset);
    positionPages();
  }

  private void dragPage(float dx) {
    if (hasPage(directionFor(dx))) {
      setPageX(Math.max(-pageStep(), Math.min(pageStep(), dx)));
    } else {
      float distance = Math.abs(dx);
      float limit = Math.min(getWidth() * .24f, Ui.dp(getContext(), 96));
      setPageX(Math.copySign(limit * distance / (distance + Ui.dp(getContext(), 120)), dx));
    }
  }

  private void releasePage() {
    int direction = directionFor(pageX);
    float distance = Math.abs(pageX);
    boolean farEnough = distance >= Math.min(getWidth() * .24f, Ui.dp(getContext(), 92));
    boolean fling = false;
    if (velocity != null && distance > slop * 2) {
      velocity.computeCurrentVelocity(1000);
      float speed = velocity.getXVelocity(activePointer);
      fling = speed * Math.signum(pageX) > Ui.dp(getContext(), 520);
    }
    settlePage(hasPage(direction) && (farEnough || fling) ? direction : 0);
  }

  private void settlePage(int direction) {
    paging = false;
    float target = direction == 0 ? 0 : -direction * layoutSign() * pageStep();
    if (!Ui.animationsEnabled() || target == pageX) {
      finishPage(direction);
      return;
    }
    pageAnimation = ValueAnimator.ofFloat(pageX, target);
    pageAnimation.setDuration(direction == 0 ? 220 : 205);
    pageAnimation.setInterpolator(new PathInterpolator(.16f, .78f, .26f, 1));
    pageAnimation.addUpdateListener(value -> setPageX((float) value.getAnimatedValue()));
    pageAnimation.addListener(
        new AnimatorListenerAdapter() {
          @Override
          public void onAnimationEnd(Animator animation) {
            if (pageAnimation != animation) return;
            pageAnimation = null;
            finishPage(direction);
          }
        });
    pageAnimation.start();
  }

  private void finishPage(int direction) {
    if (direction != 0 && listener != null && hasPage(direction)) listener.navigate(direction);
    setPageX(0);
  }

  private void stopTrackingVelocity() {
    if (velocity != null) velocity.recycle();
    velocity = null;
  }

  @Override
  protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
    super.onSizeChanged(width, height, oldWidth, oldHeight);
    applyTransform();
    positionPages();
  }

  @Override
  protected void onDetachedFromWindow() {
    stopZoomAnimation();
    cancelPaging();
    stopTrackingVelocity();
    super.onDetachedFromWindow();
  }

  @Override
  public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
    super.onInitializeAccessibilityNodeInfo(info);
    if (hasNext) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
    if (hasPrevious) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
    info.setScrollable(hasNext || hasPrevious);
  }

  @Override
  public boolean performAccessibilityAction(int action, android.os.Bundle arguments) {
    int direction =
        action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            ? 1
            : action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ? -1 : 0;
    if (direction != 0 && pageAnimation == null && !paging && hasPage(direction)) {
      settlePage(direction);
      return true;
    }
    return super.performAccessibilityAction(action, arguments);
  }

  @Override
  public boolean onInterceptTouchEvent(MotionEvent event) {
    return true;
  }

  @Override
  @android.annotation.SuppressLint("ClickableViewAccessibility") // Taps call performClick().
  public boolean onTouchEvent(MotionEvent event) {
    if (pageAnimation != null) return true;
    if (event.getActionMasked() != MotionEvent.ACTION_DOWN
        && activePointer == MotionEvent.INVALID_POINTER_ID) return true;
    if (velocity != null) velocity.addMovement(event);
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        stopZoomAnimation();
        stopTrackingVelocity();
        velocity = VelocityTracker.obtain();
        velocity.addMovement(event);
        activePointer = event.getPointerId(0);
        downX = lastX = event.getX();
        downY = lastY = event.getY();
        multiple = dragging = adjusting = paging = false;
        pinchSpan = 0;
        taps.onTouchEvent(event);
        break;
      case MotionEvent.ACTION_POINTER_DOWN:
        if (!multiple) cancelTaps(event);
        if (paging) cancelPaging();
        stopZoomAnimation();
        multiple = true;
        adjusting = false;
        trackPinch(event, -1, false);
        break;
      case MotionEvent.ACTION_MOVE:
        if (event.getPointerCount() > 1) trackPinch(event, -1, true);
        else movePointer(event);
        if (!multiple && !dragging && !adjusting && !paging) taps.onTouchEvent(event);
        break;
      case MotionEvent.ACTION_POINTER_UP:
        int lifted = event.getActionIndex();
        if (event.getPointerCount() > 2) {
          trackPinch(event, lifted, false);
        } else {
          int remaining = 1 - lifted;
          activePointer = event.getPointerId(remaining);
          lastX = event.getX(remaining);
          lastY = event.getY(remaining);
          dragging = true;
          pinchSpan = 0;
        }
        break;
      case MotionEvent.ACTION_UP:
        if (paging) releasePage();
        else if (!multiple && !dragging && !adjusting) taps.onTouchEvent(event);
        activePointer = MotionEvent.INVALID_POINTER_ID;
        stopTrackingVelocity();
        break;
      case MotionEvent.ACTION_CANCEL:
        cancelTaps(event);
        if (paging) settlePage(0);
        activePointer = MotionEvent.INVALID_POINTER_ID;
        stopTrackingVelocity();
        pinchSpan = 0;
        break;
    }
    return true;
  }

  private void cancelTaps(MotionEvent event) {
    MotionEvent cancel = MotionEvent.obtain(event);
    cancel.setAction(MotionEvent.ACTION_CANCEL);
    taps.onTouchEvent(cancel);
    cancel.recycle();
  }

  private void movePointer(MotionEvent event) {
    int pointer = event.findPointerIndex(activePointer);
    if (pointer < 0) return;
    float x = event.getX(pointer), y = event.getY(pointer);
    float dx = x - downX, dy = y - downY;
    if (scale > 1.01f) {
      if (!dragging) {
        if (Math.max(Math.abs(dx), Math.abs(dy)) < panSlop) return;
        dragging = true;
        if (!multiple) cancelTaps(event);
        stopZoomAnimation();
      }
      panX += (x - lastX) * PAN_GAIN;
      panY += (y - lastY) * PAN_GAIN;
      lastX = x;
      lastY = y;
      applyTransform();
    } else if (!multiple && !adjusting
        && (paging || (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.2f))) {
      if (!paging) {
        paging = true;
        cancelTaps(event);
      }
      dragPage(dx);
    } else if (!multiple
        && listener != null
        && (video || downX < getWidth() / 2f)
        && (adjusting || (Math.abs(dy) > slop * 2 && Math.abs(dy) > Math.abs(dx) * 1.25f))) {
      if (!adjusting) {
        adjusting = true;
        cancelTaps(event);
        listener.adjustmentStart();
      }
      listener.adjust(downX < getWidth() / 2f, -dy / Math.max(1, getHeight()) * 1.8f);
    }
  }

  private void trackPinch(MotionEvent event, int excluded, boolean transform) {
    int count = event.getPointerCount() - (excluded < 0 ? 0 : 1);
    float centerX = 0, centerY = 0;
    for (int i = 0; i < event.getPointerCount(); i++) {
      if (i == excluded) continue;
      centerX += event.getX(i);
      centerY += event.getY(i);
    }
    centerX /= count;
    centerY /= count;
    float span = 0;
    for (int i = 0; i < event.getPointerCount(); i++) {
      if (i != excluded)
        span += (float) Math.hypot(event.getX(i) - centerX, event.getY(i) - centerY);
    }
    span /= count;
    float focusX = centerX - getWidth() / 2f, focusY = centerY - getHeight() / 2f;
    if (transform && pinchSpan > 0 && span > 0) {
      float next = Math.max(1, Math.min(MAX_ZOOM, scale * span / pinchSpan));
      panX = focusX - (pinchFocusX - panX) * next / scale;
      panY = focusY - (pinchFocusY - panY) * next / scale;
      setScale(next);
    }
    pinchSpan = span;
    pinchFocusX = focusX;
    pinchFocusY = focusY;
  }

  @Override
  public boolean performClick() {
    super.performClick();
    if (listener != null) listener.tap();
    return true;
  }
}
