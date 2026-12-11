package com.toxic.status;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import androidx.recyclerview.widget.RecyclerView;

/** Continues a card's long press across the grid until the same finger is lifted. */
final class GridDragSelection extends RecyclerView.SimpleOnItemTouchListener {
  interface Selection {
    void set(int firstPosition, int lastPosition, boolean inRange);
  }

  private final RecyclerView grid;
  private final int touchSlop, scrollZone, maxScroll;
  private Selection selection;
  private int pointer = MotionEvent.INVALID_POINTER_ID;
  private int anchorPosition, currentPosition;
  private float x, y, startX, startY;
  private boolean sweeping;
  private final Runnable scroll = this::scrollAtEdge;

  GridDragSelection(RecyclerView grid) {
    this.grid = grid;
    touchSlop = ViewConfiguration.get(grid.getContext()).getScaledTouchSlop();
    scrollZone = Ui.dp(grid.getContext(), 56);
    maxScroll = Ui.dp(grid.getContext(), 15);
  }

  void begin(View card, Selection selection) {
    if (pointer == MotionEvent.INVALID_POINTER_ID || grid.findChildViewUnder(x, y) != card) return;
    int position = grid.getChildAdapterPosition(card);
    if (position == RecyclerView.NO_POSITION) return;
    anchorPosition = currentPosition = position;
    startX = x;
    startY = y;
    grid.stopScroll();
    this.selection = selection;
    if (grid.getParent() != null) grid.getParent().requestDisallowInterceptTouchEvent(true);
  }

  boolean inProgress() {
    return selection != null;
  }

  void stop() {
    if (inProgress() && grid.getParent() != null) {
      grid.getParent().requestDisallowInterceptTouchEvent(false);
    }
    grid.removeCallbacks(scroll);
    selection = null;
    sweeping = false;
    pointer = MotionEvent.INVALID_POINTER_ID;
  }

  @Override
  public boolean onInterceptTouchEvent(RecyclerView view, MotionEvent event) {
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        stop();
        pointer = event.getPointerId(0);
        x = event.getX();
        y = event.getY();
        break;
      case MotionEvent.ACTION_MOVE:
        if (inProgress()) return move(event);
        int active = event.findPointerIndex(pointer);
        if (active >= 0) {
          x = event.getX(active);
          y = event.getY(active);
        }
        break;
      case MotionEvent.ACTION_POINTER_UP:
        if (event.getPointerId(event.getActionIndex()) == pointer) stop();
        break;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        stop();
        break;
    }
    return false;
  }

  @Override
  public void onTouchEvent(RecyclerView view, MotionEvent event) {
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_MOVE:
        if (inProgress()) move(event);
        break;
      case MotionEvent.ACTION_POINTER_UP:
        if (event.getPointerId(event.getActionIndex()) == pointer) stop();
        break;
      case MotionEvent.ACTION_UP:
        if (inProgress()) move(event);
        stop();
        break;
      case MotionEvent.ACTION_CANCEL:
        stop();
        break;
    }
  }

  private boolean move(MotionEvent event) {
    int active = event.findPointerIndex(pointer);
    if (active < 0) return sweeping;
    x = event.getX(active);
    y = event.getY(active);
    if (!sweeping) {
      if (Math.max(Math.abs(x - startX), Math.abs(y - startY)) < touchSlop) return false;
      sweeping = true;
    }
    markCardAtPointer();
    grid.removeCallbacks(scroll);
    if (scrollDelta() != 0) grid.postOnAnimation(scroll);
    return true;
  }

  private void markCardAtPointer() {
    RecyclerView.LayoutManager layout = grid.getLayoutManager();
    if (layout == null) return;
    float nearestRow = Float.MAX_VALUE, nearestColumn = Float.MAX_VALUE;
    int nearestPosition = RecyclerView.NO_POSITION;
    for (int i = 0; i < grid.getChildCount(); i++) {
      View card = grid.getChildAt(i);
      int position = grid.getChildAdapterPosition(card);
      if (position == RecyclerView.NO_POSITION) continue;
      float rowDistance = Math.max(0, Math.max(
          layout.getDecoratedTop(card) - y, y - layout.getDecoratedBottom(card)));
      float columnDistance = Math.max(0, Math.max(
          layout.getDecoratedLeft(card) - x, x - layout.getDecoratedRight(card)));
      if (rowDistance < nearestRow || (rowDistance == nearestRow && columnDistance < nearestColumn)) {
        nearestRow = rowDistance;
        nearestColumn = columnDistance;
        nearestPosition = position;
      }
    }
    if (nearestPosition == RecyclerView.NO_POSITION || nearestPosition == currentPosition) return;
    int first = Math.min(anchorPosition, nearestPosition), last = Math.max(anchorPosition, nearestPosition);
    int previousFirst = Math.min(anchorPosition, currentPosition);
    int previousLast = Math.max(anchorPosition, currentPosition);
    applyRange(previousFirst, first - 1, false);
    applyRange(last + 1, previousLast, false);
    applyRange(first, previousFirst - 1, true);
    applyRange(previousLast + 1, last, true);
    currentPosition = nearestPosition;
  }

  private void applyRange(int first, int last, boolean inRange) {
    if (first <= last) selection.set(first, last, inRange);
  }

  private int scrollDelta() {
    if (x < 0 || x >= grid.getWidth()) return 0;
    if (y < scrollZone && grid.canScrollVertically(-1)) {
      return -speed(scrollZone - y);
    }
    int lowerEdge = grid.getHeight() - scrollZone;
    if (y > lowerEdge && grid.canScrollVertically(1)) {
      return speed(y - lowerEdge);
    }
    return 0;
  }

  private int speed(float distance) {
    float strength = Math.min(1, distance / scrollZone);
    return Math.max(2, Math.round(maxScroll * strength * strength));
  }

  private void scrollAtEdge() {
    if (!inProgress()) return;
    int delta = scrollDelta();
    if (delta == 0) return;
    grid.scrollBy(0, delta);
    markCardAtPointer();
    grid.postOnAnimation(scroll);
  }
}
