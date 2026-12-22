package ru.autolens.camera;

import static ru.autolens.camera.Road.Box;
import static ru.autolens.camera.Vision.Result;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import java.util.*;
import java.util.function.IntConsumer;

final class Overlay extends View {
  private static final int[] POWERS = {75, 130, 185, 255, 335, 450};
  private static final int[] COLORS = {
    0xffff4a59, 0xffff8740, 0xffffd543, 0xffaded50, 0xff23e497, 0xff0fdd7d
  };
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
  private final TextPaint facts = new TextPaint(Paint.ANTI_ALIAS_FLAG);
  private final TagLayout layout = new TagLayout();
  private final Map<Integer, Position> positions = new HashMap<>();
  private final ArrayList<Position> order = new ArrayList<>();
  private final float density;
  private final IntConsumer select;
  private int selected = -1, frameWidth, frameHeight, mode;
  private long lastDraw, focusUntil;
  private float focusX, focusY;
  private boolean live;
  private float downX, downY;
  private boolean single;

  private static final class Position extends TagLayout.Item {
    final TagLayout.Area target = new TagLayout.Area();
    Result item;
    String label = "", extra = "";
    int color;
    boolean initialized;
  }

  Overlay(Context context, IntConsumer select) {
    super(context);
    density = getResources().getDisplayMetrics().density;
    float font = Math.min(1.35f, getResources().getConfiguration().fontScale);
    this.select = select;
    setClickable(true);
    setContentDescription("Автомобили в кадре. Коснитесь машины или подписи для уточнения.");
    paint.setStrokeCap(Paint.Cap.ROUND);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    title.setTextSize(13 * font);
    facts.setTextSize(11.5f * font);
  }

  void show(List<Result> results, int width, int height, boolean animate, int selection) {
    selected = selection;
    frameWidth = width;
    frameHeight = height;
    live = animate;
    order.clear();
    for (Result item : results) {
      Position p = positions.computeIfAbsent(item.id, k -> new Position());
      Result old = p.item;
      p.item = item;
      if (old == null
          || old.spec != item.spec
          || old.confirmed != item.confirmed
          || !old.plate.equals(item.plate)) caption(p);
      order.add(p);
    }
    positions.values().retainAll(order);
    invalidate();
  }

  private void caption(Position p) {
    Result r = p.item;
    Road.Spec s = r.spec;
    int power = s == null ? 0 : s.power();
    p.color = tint(power);
    p.extra = "";
    if (s != null) {
      if (power > 0) p.extra = s.hp + " л.с.";
      if (!s.drive.isEmpty() && !s.drive.equals("—") && !s.drive.equals("Привод неизвестен"))
        p.extra =
            join(
                p.extra,
                s.drive
                    .replace("передний / полный", "перед. / полн.")
                    .replace("задний / полный", "зад. / полн."));
      if (!r.plate.isEmpty()) p.extra = join(p.extra, r.plate);
    }
    float limit = Math.max(60, Math.min(218, getWidth() / density - 28));
    if (s != null && facts.measureText(p.extra) > limit) {
      // С длинным перечнем приводов оставляем мощность и читаемый номер.
      p.extra = power == 0 ? r.plate : s.hp + " л.с.";
      if (power > 0 && !r.plate.isEmpty()) p.extra = join(p.extra, r.plate);
    }
    String prefix = s != null && !r.confirmed ? "? " : "";
    p.label =
        prefix
            + TextUtils.ellipsize(
                s == null ? r.plate : s.model,
                title,
                limit - title.measureText(prefix),
                TextUtils.TruncateAt.END);
    p.nameWidth = p.label.isEmpty() ? 0 : title.measureText(p.label) + 18;
    p.nameHeight = title.getFontSpacing() + 7;
    p.fullHeight = p.nameHeight + facts.getFontSpacing() + 1;
    p.fullWidth =
        p.extra.isEmpty() || facts.measureText(p.extra) > limit
            ? 0
            : Math.max(p.nameWidth, facts.measureText(p.extra) + 18);
  }

  private String join(String left, String right) {
    return left.isEmpty() ? right : left + " · " + right;
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldW, int oldH) {
    for (Position p : order) {
      p.initialized = false;
      caption(p);
    }
  }

  void mode(int value) {
    mode = value;
    invalidate();
  }

  static int tint(int hp) {
    if (hp == 0) return 0xffc7d4e4;
    int index = 1;
    while (index < POWERS.length - 1 && hp > POWERS[index]) index++;
    float fraction =
        Math.max(
            0, Math.min(1, (hp - POWERS[index - 1]) / (float) (POWERS[index] - POWERS[index - 1])));
    int a = COLORS[index - 1], b = COLORS[index];
    return Color.rgb(
        (int) (Color.red(a) * (1 - fraction) + Color.red(b) * fraction),
        (int) (Color.green(a) * (1 - fraction) + Color.green(b) * fraction),
        (int) (Color.blue(a) * (1 - fraction) + Color.blue(b) * fraction));
  }

  void focusAt(float x, float y) {
    focusX = x;
    focusY = y;
    focusUntil = SystemClock.uptimeMillis() + 900;
    invalidate();
    postInvalidateDelayed(950);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    if (SystemClock.uptimeMillis() < focusUntil) {
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(2 * density);
      paint.setColor(0xff70e5bb);
      canvas.drawCircle(focusX, focusY, 18 * density, paint);
      paint.setStyle(Paint.Style.FILL);
    }
    if (frameWidth < 1 || frameHeight < 1 || order.isEmpty()) return;
    float w = getWidth() / density, h = getHeight() / density;
    float scale =
        live
            ? Math.max(w / frameWidth, h / frameHeight)
            : Math.min(w / frameWidth, h / frameHeight);
    float width = frameWidth * scale, height = frameHeight * scale;
    long now = SystemClock.uptimeMillis();
    long elapsed = now - lastDraw;
    lastDraw = now;
    boolean moving = false;
    for (int i = 0; i < order.size(); i++) {
      Position p = order.get(i);
      Box box = p.item.box;
      float x = (w - width) / 2 + box.l * width,
          y = (h - height) / 2 + box.t * height,
          bw = (box.r - box.l) * width,
          bh = (box.b - box.t) * height;
      TagLayout.Area a = p.car, b = p.target;
      boolean snap = !p.initialized || !live || elapsed > 240;
      if (snap
          || Math.abs(x - b.x) > 2
          || Math.abs(y - b.y) > 2
          || Math.abs(bw - b.w) > 3
          || Math.abs(bh - b.h) > 3) b.set(x, y, bw, bh);
      float delta = Math.max(Math.abs(a.cx() - b.cx()), Math.abs(a.cy() - b.cy()));
      float spread = Math.max(Math.abs(a.w - b.w), Math.abs(a.h - b.h));
      if (snap || delta > Math.max(28, b.w * .7f) || Math.max(delta, spread) < .35f) {
        a.set(b.x, b.y, b.w, b.h);
      } else {
        float f =
            (float) (1 - Math.exp(-Math.max(1, Math.min(40, elapsed)) / (delta > 8 ? 29.0 : 74.0)));
        a.set(
            a.x + (b.x - a.x) * f,
            a.y + (b.y - a.y) * f,
            a.w + (b.w - a.w) * f,
            a.h + (b.h - a.h) * f);
        moving = true;
      }
      p.initialized = true;
    }
    if (mode == 2) return;
    canvas.save();
    canvas.scale(density, density);
    if (mode == 0) layout.arrange(order, w, h);
    for (Position p : order) {
      boolean active = p.item.id == selected;
      paint.setColor(0x95101a22);
      paint.setStrokeWidth(active ? 4 : 3);
      corners(canvas, p.car);
      paint.setColor(p.color);
      paint.setAlpha(p.item.observed ? (active ? 255 : 215) : 110);
      paint.setStrokeWidth(active ? 2.3f : 1.35f);
      corners(canvas, p.car);
      if (mode == 0 && p.tag.w > 0) leader(canvas, p);
    }
    if (mode == 0) for (Position p : order) if (p.tag.w > 0) tag(canvas, p);
    canvas.restore();
    if (moving) postInvalidateOnAnimation();
  }

  private static float clamp(float x, float l, float r) {
    return Math.min(r, Math.max(l, x));
  }

  private void leader(Canvas c, Position p) {
    TagLayout.Area a = p.car, t = p.tag;
    float x = clamp(a.cx(), t.x + 6, t.right() - 6), y = clamp(a.cy(), t.y, t.bottom());
    float tx = clamp(x, a.x, a.right()), ty = clamp(y, a.y, a.bottom());
    paint.setStrokeWidth(2.5f);
    paint.setColor(0x96101a22);
    c.drawLine(x, y, tx, ty, paint);
    paint.setStrokeWidth(1.15f);
    paint.setColor(p.color);
    c.drawLine(x, y, tx, ty, paint);
    c.drawCircle(tx, ty, 2, paint);
  }

  private void tag(Canvas c, Position p) {
    TagLayout.Area t = p.tag;
    paint.setColor(0xe5101b28);
    c.drawRoundRect(t.x, t.y, t.right(), t.bottom(), 7, 7, paint);
    paint.setColor(p.color);
    paint.setStrokeWidth(2.5f);
    c.drawLine(t.x + 4, t.y + 6, t.x + 4, t.bottom() - 6, paint);
    title.setColor(Color.WHITE);
    c.drawText(p.label, t.x + 10, t.y + 3 - title.ascent(), title);
    if (p.full) {
      facts.setColor(0xffe6edf6);
      c.drawText(p.extra, t.x + 10, t.bottom() - 4 - facts.descent(), facts);
    }
  }

  private void corners(Canvas c, TagLayout.Area a) {
    float len = Math.min(12, Math.min(a.w, a.h) * .24f);
    corner(c, a.x, a.y, len, len);
    corner(c, a.right(), a.y, -len, len);
    corner(c, a.x, a.bottom(), len, -len);
    corner(c, a.right(), a.bottom(), -len, -len);
  }

  private void corner(Canvas c, float x, float y, float dx, float dy) {
    c.drawLine(x, y, x + dx, y, paint);
    c.drawLine(x, y, x, y + dy, paint);
  }

  private static boolean contains(TagLayout.Area a, float x, float y, float pad) {
    return x >= a.x - pad && x <= a.right() + pad && y >= a.y - pad && y <= a.bottom() + pad;
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    float x = event.getX() / density, y = event.getY() / density;
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        downX = x;
        downY = y;
        single = true;
        break;
      case MotionEvent.ACTION_CANCEL:
      case MotionEvent.ACTION_POINTER_DOWN:
        single = false;
        break;
      case MotionEvent.ACTION_UP:
        if (!single || Math.hypot(x - downX, y - downY) > 14) break;
        performClick();
        int chosen = -1;
        float best = Float.MAX_VALUE;
        for (Position p : order) {
          if (!p.initialized) continue;
          if (mode == 0 && p.tag.w > 0 && contains(p.tag, x, y, 2)) {
            chosen = p.item.id;
            break;
          }
          TagLayout.Area a = p.car;
          if (!contains(a, x, y, 10)) continue;
          float score =
              contains(a, x, y, 0) ? a.w * a.h : 1e7f + (float) Math.hypot(x - a.cx(), y - a.cy());
          if (score < best) {
            best = score;
            chosen = p.item.id;
          }
        }
        if (chosen >= 0) select.accept(chosen);
    }
    return true;
  }

  @Override
  public boolean performClick() {
    super.performClick();
    return true;
  }
}
