package com.toxic.status;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Small, consistent stroke icons. No icon font or network resources. */
final class Icons extends Drawable {
  private final String name;
  private final int intrinsicSize;
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

  Icons(String name, int color) {
    this(name, color, 24);
  }

  Icons(String name, int color, int intrinsicSize) {
    this.name = name;
    this.intrinsicSize = intrinsicSize;
    p.setColor(color);
    p.setStrokeWidth(1.8f);
    p.setStrokeCap(Paint.Cap.ROUND);
    p.setStrokeJoin(Paint.Join.ROUND);
  }

  private void line(Canvas c, float... xy) {
    Path path = new Path();
    path.moveTo(xy[0], xy[1]);
    for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
    c.drawPath(path, p);
  }

  @Override
  public void draw(Canvas c) {
    Rect b = getBounds();
    int save = c.save();
    c.translate(b.left, b.top);
    c.scale(b.width() / 24f, b.height() / 24f);
    if (("back".equals(name) || "next".equals(name))
        && getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL) {
      c.translate(24, 0);
      c.scale(-1, 1);
    }
    p.setStrokeWidth(1.8f);
    p.setStyle(Paint.Style.STROKE);
    switch (name) {
      case "brand":
        for (int i = 0; i < 4; i++)
          c.drawArc(new RectF(3, 3, 21, 21), i * 90 + 8, sixty(), false, p);
        line(c, 12, 7, 12, 16);
        line(c, 8.5f, 12.5f, 12, 16, 15.5f, 12.5f);
        break;
      case "photos":
        Path stack = new Path();
        stack.moveTo(3, 16);
        stack.lineTo(3, 5.5f);
        stack.quadTo(3, 3, 5.5f, 3);
        stack.lineTo(17, 3);
        c.drawPath(stack, p);
        c.drawRoundRect(6, 6, 21.5f, 21, 3, 3, p);
        line(c, 6.6f, 18, 11, 13.4f, 14.4f, 16.7f, 17.8f, 13.5f, 21, 16.6f);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(15.7f, 10.3f, 1.35f, p);
        break;
      case "video":
        c.drawRoundRect(3, 4, 21, 20, 3, 3, p);
        p.setStyle(Paint.Style.FILL);
        Path triangle = new Path();
        triangle.moveTo(10, 8);
        triangle.lineTo(16, 12);
        triangle.lineTo(10, 16);
        triangle.close();
        c.drawPath(triangle, p);
        break;
      case "download":
        line(c, 12, 3, 12, 15);
        line(c, 7, 10, 12, 15, 17, 10);
        line(c, 4, 16, 4, 20, 20, 20, 20, 16);
        break;
      case "saved":
        drawBookmark(c);
        break;
      case "profile":
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(12, 7.5f, 3.5f, p);
        c.drawRoundRect(5, 13, 19, 19, 3, 3, p);
        break;
      case "add":
        line(c, 5, 12, 19, 12);
        line(c, 12, 5, 12, 19);
        break;
      case "check":
        line(c, 5, 12, 10, 17, 19, 7);
        break;
      case "refresh":
        c.drawArc(new RectF(4, 4, 20, 20), 45, 285, false, p);
        line(c, 20, 4, 20, 10, 14, 10);
        break;
      case "new_message":
        p.setStrokeWidth(1.95f);
        Path message = new Path();
        message.moveTo(7, 18);
        message.lineTo(3.4f, 21);
        message.lineTo(3.4f, 7.6f);
        message.quadTo(3.4f, 4, 7, 4);
        message.lineTo(17, 4);
        message.quadTo(20.6f, 4, 20.6f, 7.6f);
        message.lineTo(20.6f, 14.4f);
        message.quadTo(20.6f, 18, 17, 18);
        message.close();
        c.drawPath(message, p);
        line(c, 9, 11, 15, 11);
        line(c, 12, 8, 12, 14);
        break;
      case "sliders":
        line(c, 4, 6, 8, 6);
        c.drawCircle(10, 6, 2, p);
        line(c, 12, 6, 20, 6);
        line(c, 4, 12, 14, 12);
        c.drawCircle(16, 12, 2, p);
        line(c, 18, 12, 20, 12);
        line(c, 4, 18, 8, 18);
        c.drawCircle(10, 18, 2, p);
        line(c, 12, 18, 20, 18);
        break;
      case "globe":
        c.drawCircle(12, 12, 9, p);
        c.drawOval(8, 3, 16, 21, p);
        line(c, 3, 12, 21, 12);
        break;
      case "sources":
        c.drawRoundRect(3.1f, 4.4f, 14.8f, 12, 2.3f, 2.3f, p);
        c.drawRoundRect(9.2f, 13, 20.9f, 20.6f, 2.3f, 2.3f, p);
        line(c, 6, 8.2f, 11.7f, 8.2f);
        line(c, 12.1f, 16.8f, 17.8f, 16.8f);
        break;
      case "help":
        c.drawCircle(12, 12, 9, p);
        Path question = new Path();
        question.moveTo(9.3f, 9.1f);
        question.cubicTo(9.5f, 5.9f, 15.4f, 6, 15.1f, 9.4f);
        question.cubicTo(14.9f, 11.5f, 12, 11, 12, 13.4f);
        c.drawPath(question, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(12, 16.6f, 1, p);
        break;
      case "replay":
        c.drawArc(new RectF(4, 4, 20, 20), -140, 305, false, p);
        line(c, 3, 3, 3, 9, 9, 9);
        break;
      case "folder":
        line(c, 3, 8, 3, 5, 9, 5, 11, 8, 21, 8, 21, 20, 3, 20, 3, 8);
        break;
      case "back":
        line(c, 14, 5, 7, 12, 14, 19);
        break;
      case "next":
        line(c, 9, 5, 16, 12, 9, 19);
        break;
      case "chevron":
        line(c, 7, 10, 12, 15, 17, 10);
        break;
      case "close":
        line(c, 6, 6, 18, 18);
        line(c, 18, 6, 6, 18);
        break;
      case "more":
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 3; i++) c.drawCircle(12, 5 + i * 7, 1.6f, p);
        break;
      case "info":
        c.drawCircle(12, 12, 9, p);
        line(c, 12, 11, 12, 17);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(12, 7, 1, p);
        break;
      case "share":
        line(c, 7, 11, 17, 6);
        line(c, 7, 13, 17, 18);
        c.drawCircle(5, 12, 2.5f, p);
        c.drawCircle(19, 5, 2.5f, p);
        c.drawCircle(19, 19, 2.5f, p);
        break;
      case "trash":
        drawTrash(c);
        break;
      case "play":
        p.setStyle(Paint.Style.FILL);
        c.drawPath(playTriangle(7, 4.8f, 20, 19.2f), p);
        break;
      case "pause":
        p.setStyle(Paint.Style.FILL);
        c.drawRoundRect(6.4f, 4.8f, 10.6f, 19.2f, 1.3f, 1.3f, p);
        c.drawRoundRect(13.4f, 4.8f, 17.6f, 19.2f, 1.3f, 1.3f, p);
        break;
      case "moon":
        Path moon = new Path();
        moon.moveTo(20.9f, 14.2f);
        moon.cubicTo(14.6f, 15.8f, 8.5f, 9.9f, 10.5f, 3.2f);
        moon.cubicTo(6.5f, 4, 3.4f, 7.6f, 3.4f, 12);
        moon.cubicTo(3.4f, 17, 7.5f, 21, 12.4f, 21);
        moon.cubicTo(16.5f, 21, 19.9f, 18.3f, 20.9f, 14.2f);
        moon.close();
        c.drawPath(moon, p);
        break;
      case "sun":
        c.drawCircle(12, 12, 4, p);
        for (int i = 0; i < 8; i++) {
          double a = i * Math.PI / 4;
          line(
              c,
              (float) (12 + 7 * Math.cos(a)),
              (float) (12 + 7 * Math.sin(a)),
              (float) (12 + 10 * Math.cos(a)),
              (float) (12 + 10 * Math.sin(a)));
        }
        break;
      case "volume":
      case "muted":
        drawVolume(c, "muted".equals(name));
        break;
      case "lock":
        c.drawRoundRect(5, 10, 19, 21, 3, 3, p);
        c.drawArc(new RectF(8, 2, 16, 15), 180, 180, false, p);
        break;
      case "zoom":
        c.drawCircle(10, 10, 6, p);
        line(c, 15, 15, 21, 21);
        line(c, 7, 10, 13, 10);
        line(c, 10, 7, 10, 13);
        break;
      case "open":
        line(c, 14, 3, 21, 3, 21, 10);
        line(c, 21, 3, 11, 13);
        line(c, 10, 4, 4, 4, 4, 20, 20, 20, 20, 14);
        break;
    }
    c.restoreToCount(save);
  }

  private void drawBookmark(Canvas c) {
    Path bookmark = new Path();
    bookmark.moveTo(7, 3);
    bookmark.lineTo(17, 3);
    bookmark.quadTo(19, 3, 19, 5);
    bookmark.lineTo(19, 20);
    bookmark.quadTo(19, 21, 18, 20.4f);
    bookmark.lineTo(12.8f, 17.1f);
    bookmark.quadTo(12, 16.6f, 11.2f, 17.1f);
    bookmark.lineTo(6, 20.4f);
    bookmark.quadTo(5, 21, 5, 20);
    bookmark.lineTo(5, 5);
    bookmark.quadTo(5, 3, 7, 3);
    bookmark.close();
    c.drawPath(bookmark, p);
    line(c, 8.7f, 9.9f, 11, 12.1f, 15.4f, 7.8f);
  }

  private Path playTriangle(float x, float y, float tip, float bottom) {
    float middle = (y + bottom) / 2;
    Path path = new Path();
    float radius = (bottom - y) / 9;
    path.moveTo(x, y + radius);
    path.quadTo(x, y, x + radius, y + radius * .5f);
    path.lineTo(tip - radius, middle - radius * .65f);
    path.quadTo(tip, middle, tip - radius, middle + radius * .65f);
    path.lineTo(x + radius, bottom - radius * .5f);
    path.quadTo(x, bottom, x, bottom - radius);
    path.close();
    return path;
  }

  private void drawTrash(Canvas c) {
    p.setStrokeWidth(1.9f);
    line(c, 3.6f, 6.6f, 20.4f, 6.6f);
    Path lid = new Path();
    lid.moveTo(9, 6.6f);
    lid.lineTo(9, 4.6f);
    lid.quadTo(9, 3, 10.5f, 3);
    lid.lineTo(13.5f, 3);
    lid.quadTo(15, 3, 15, 4.6f);
    lid.lineTo(15, 6.6f);
    c.drawPath(lid, p);
    Path bin = new Path();
    bin.moveTo(6, 6.6f);
    bin.lineTo(7, 18.4f);
    bin.quadTo(7.2f, 21, 9.4f, 21);
    bin.lineTo(14.6f, 21);
    bin.quadTo(16.8f, 21, 17, 18.4f);
    bin.lineTo(18, 6.6f);
    c.drawPath(bin, p);
    line(c, 10.2f, 10.5f, 10.6f, 16.9f);
    line(c, 13.8f, 10.5f, 13.4f, 16.9f);
  }

  private void drawVolume(Canvas c, boolean muted) {
    p.setStyle(Paint.Style.FILL);
    c.drawRoundRect(2.1f, 8.1f, 7.6f, 15.9f, 1.15f, 1.15f, p);
    Path speaker = new Path();
    speaker.moveTo(5.7f, 8.8f);
    speaker.lineTo(11.5f, 4.2f);
    speaker.quadTo(13, 3.3f, 13, 5);
    speaker.lineTo(13, 19);
    speaker.quadTo(13, 20.7f, 11.5f, 19.8f);
    speaker.lineTo(5.7f, 15.2f);
    speaker.close();
    c.drawPath(speaker, p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(1.9f);
    if (muted) {
      line(c, 16.5f, 9.3f, 21.9f, 14.7f);
      line(c, 16.5f, 14.7f, 21.9f, 9.3f);
    } else {
      c.drawArc(new RectF(9, 6.6f, 19.3f, 17.4f), -53, 106, false, p);
      c.drawArc(new RectF(6.5f, 2.8f, 23, 21.2f), -61, 122, false, p);
    }
  }

  private float sixty() {
    return 64f;
  }

  @Override
  public void setAlpha(int alpha) {
    p.setAlpha(alpha);
    invalidateSelf();
  }

  @Override
  public void setColorFilter(ColorFilter filter) {
    p.setColorFilter(filter);
    invalidateSelf();
  }

  @Override
  public int getOpacity() {
    return PixelFormat.TRANSLUCENT;
  }

  @Override
  public int getIntrinsicWidth() {
    return intrinsicSize;
  }

  @Override
  public int getIntrinsicHeight() {
    return intrinsicSize;
  }
}
