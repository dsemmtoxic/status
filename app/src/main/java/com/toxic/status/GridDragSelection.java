package com.toxic.status;

import android.view.MotionEvent;
import android.view.View;
import androidx.recyclerview.widget.RecyclerView;

/** Continues a card's long press across the grid until the same finger is lifted. */
final class GridDragSelection extends RecyclerView.SimpleOnItemTouchListener {
  interface Selection {
    void set(int position, boolean selected);
  }

  private final RecyclerView grid;
  private final Selection selection;
  private final int sampleDistance, scrollZone, maxScroll;
  private int pointer = MotionEvent.INVALID_POINTER_ID;
  private float x, y;
  private boolean dragging, selecting;
  private final Runnable scroll = this::scrollAtEdge;

  GridDragSelection(RecyclerView grid, Selection selection) {
    this.grid = grid;
    this.selection = selection;
    sampleDistance = Ui.dp(grid.getContext(), 24);
    scrollZone = Ui.dp(grid.getContext(), 56);
    maxScroll = Ui.dp(grid.getContext(), 15);
  }

  void begin(View card, boolean selected) {
    if (pointer == MotionEvent.INVALID_POINTER_ID || grid.findChildViewUnder(x, y) != card) return;
    grid.stopScroll();
    dragging = true;
    selecting = selected;
    if (grid.getParent() != null) grid.getParent().requestDisallowInterceptTouchEvent(true);
  }

  void stop() {
    if (dragging && grid.getParent() != null) {
      grid.getParent().requestDisallowInterceptTouchEvent(false);
    }
    grid.removeCallbacks(scroll);
    dragging = false;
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
        if (dragging) {
          move(event);
          return true;
        }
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
        if (dragging) move(event);
        break;
      case MotionEvent.ACTION_POINTER_UP:
        if (event.getPointerId(event.getActionIndex()) == pointer) stop();
        break;
      case MotionEvent.ACTION_UP:
        if (dragging) move(event);
        stop();
        break;
      case MotionEvent.ACTION_CANCEL:
        stop();
        break;
    }
  }

  private void move(MotionEvent event) {
    int active = event.findPointerIndex(pointer);
    if (active < 0) return;
    float nextX = event.getX(active), nextY = event.getY(active);
    float dx = nextX - x, dy = nextY - y;
    int steps = Math.max(1, (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) / sampleDistance));
    for (int step = 1; step <= steps; step++) {
      float fraction = step / (float) steps;
      mark(x + dx * fraction, y + dy * fraction);
    }
    x = nextX;
    y = nextY;
    grid.removeCallbacks(scroll);
    if (scrollDelta() != 0) grid.postOnAnimation(scroll);
  }

  private void mark(float atX, float atY) {
    if (atX < 0 || atX >= grid.getWidth() || grid.getHeight() == 0) return;
    View card = grid.findChildViewUnder(atX, Math.max(0, Math.min(atY, grid.getHeight() - 1)));
    if (card == null) return;
    int position = grid.getChildAdapterPosition(card);
    if (position != RecyclerView.NO_POSITION) selection.set(position, selecting);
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
    if (!dragging) return;
    int delta = scrollDelta();
    if (delta == 0) return;
    grid.scrollBy(0, delta);
    mark(x, y);
    grid.postOnAnimation(scroll);
  }
}
