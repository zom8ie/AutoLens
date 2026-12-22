package ru.autolens.camera;

import static ru.autolens.camera.Road.Box;
import static ru.autolens.camera.Vision.Result;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.util.*;
import java.util.function.Consumer;

final class Overlay extends View {
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final float d;
  private List<Result> items = Collections.emptyList();
  private final List<RectF> cards = new ArrayList<>();
  private final List<RectF> targets = new ArrayList<>();
  private final Map<Integer, Position> positions = new HashMap<>();
  private boolean live, layoutPending;
  private long lastDraw;

  private static final class Position {
    final RectF box = new RectF(), card = new RectF();
    final RectF targetBox = new RectF(), targetCard = new RectF();
    int slot = -1;
  }

  private int frameW, frameH;
  private final Consumer<Result> tap;
  private float downX, downY;
  private boolean single;

  Overlay(Context c, Consumer<Result> tap) {
    super(c);
    d = getResources().getDisplayMetrics().density;
    this.tap = tap;
    setClickable(true);
    setContentDescription("Автомобили в кадре. Коснитесь плашки для уточнения.");
  }

  void show(List<Result> results, int w, int h, boolean animate) {
    items = results;
    frameW = w;
    frameH = h;
    live = animate;
    layoutPending = true;
    if (items.isEmpty()) positions.clear();
    cards.clear();
    targets.clear();
    invalidate();
  }

  private static boolean approach(RectF current, RectF next, float fraction) {
    if (Math.max(Math.abs(current.left - next.left), Math.abs(current.top - next.top)) < .6f
        && Math.max(Math.abs(current.right - next.right), Math.abs(current.bottom - next.bottom))
            < .6f) {
      current.set(next);
      return false;
    }
    current.set(
        current.left + fraction * (next.left - current.left),
        current.top + fraction * (next.top - current.top),
        current.right + fraction * (next.right - current.right),
        current.bottom + fraction * (next.bottom - current.bottom));
    return true;
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldW, int oldH) {
    layoutPending = true;
  }

  static int tint(int hp) {
    if (hp == 0) return 0xffc7d4e4;
    int[] stops = {75, 130, 185, 255, 335, 450};
    int[] colors = {0xffff4a59, 0xffff8740, 0xffffd543, 0xffaded50, 0xff23e497, 0xff0fdd7d};
    int i = 1;
    while (i < stops.length - 1 && hp > stops[i]) i++;
    float f = Math.max(0, Math.min(1, (hp - stops[i - 1]) / (float) (stops[i] - stops[i - 1])));
    int a = colors[i - 1], b = colors[i];
    return Color.rgb(
        (int) (Color.red(a) * (1 - f) + Color.red(b) * f),
        (int) (Color.green(a) * (1 - f) + Color.green(b) * f),
        (int) (Color.blue(a) * (1 - f) + Color.blue(b) * f));
  }

  private void text(
      Canvas c, String s, float x, float y, float max, float size, int color, boolean bold) {
    p.setColor(color);
    p.setTextSize(size * d);
    p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    float w = p.measureText(s);
    if (w > max) p.setTextSize(Math.max(9 * d, size * d * max / w));
    while (s.length() > 3 && p.measureText(s) > max) s = s.substring(0, s.length() - 2) + "…";
    c.drawText(s, x, y, p);
  }

  private float clamp(float x, float low, float high) {
    return Math.max(low, Math.min(x, high));
  }

  // Для каждой плашки перебираем места над машиной и под ней.
  // Перекрыть другую подпись хуже, чем немного удлинить линию.
  private void place(Position position, float x, float y, float w, float h) {
    float min = Float.MAX_VALUE;
    int bestSlot = 0;
    RectF candidate = new RectF();
    int[] shifts = {0, -1, 1, -2, 2};
    for (int i = 0; i < 30; i++) {
      int step = i / 5, shift = shifts[i % 5];
      float l = clamp(x - w / 2 + shift * (w + 6 * d), 6 * d, getWidth() - w - 6 * d);
      float top =
          clamp(
              y
                  + (step % 2 == 0
                      ? -h - 22 * d - step / 2 * (h + 6 * d)
                      : 22 * d + step / 2 * (h + 6 * d)),
              5 * d,
              getHeight() - h - 5 * d);
      candidate.set(l, top, l + w, top + h);
      RectF r = candidate;
      float cost =
          Math.abs(x - r.centerX()) + .65f * Math.abs(y - r.centerY()) + (top > y ? d * 15 : 0);
      if (position.slot >= 0 && position.slot != i) cost += 36 * d;
      for (RectF b : cards) if (RectF.intersects(r, b)) cost += 5000 * d;
      for (RectF b : targets) if (r.contains(b.centerX(), b.centerY())) cost += 550 * d;
      if (cost < min) {
        min = cost;
        position.targetCard.set(r);
        bestSlot = i;
      }
    }
    position.slot = bestSlot;
  }

  protected void onDraw(Canvas c) {
    super.onDraw(c);
    cards.clear();
    targets.clear();
    if (items.isEmpty() || frameW < 1) return;
    if (layoutPending) {
      float xs = getWidth() / (float) frameW, ys = getHeight() / (float) frameH;
      float scale = live ? Math.max(xs, ys) : Math.min(xs, ys);
      float w = frameW * scale, h = frameH * scale;
      float left = (getWidth() - w) / 2, top = (getHeight() - h) / 2;
      Set<Integer> ids = new HashSet<>();
      for (Result item : items) {
        ids.add(item.id);
        Position position = positions.computeIfAbsent(item.id, id -> new Position());
        Box b = item.box;
        position.targetBox.set(left + b.l * w, top + b.t * h, left + b.r * w, top + b.b * h);
        targets.add(position.targetBox);
      }
      positions.keySet().retainAll(ids);
      float cw = Math.min(166 * d, (getWidth() - 20 * d) / 2), ch = 75 * d;
      for (Result item : items) {
        Position position = positions.get(item.id);
        boolean fresh = position.slot < 0;
        RectF b = position.targetBox;
        place(position, b.centerX(), b.top + b.height() * .22f, cw, ch);
        cards.add(position.targetCard);
        if (fresh || !live) {
          position.box.set(b);
          position.card.set(position.targetCard);
        }
      }
      cards.clear();
      targets.clear();
      layoutPending = false;
    }
    long now = android.os.SystemClock.uptimeMillis();
    float fraction = (float) (1 - Math.exp(-clamp(now - lastDraw, 12, 31) / 40));
    lastDraw = now;
    boolean moving = false;
    for (Result v : items) {
      Position position = positions.get(v.id);
      moving |= approach(position.box, position.targetBox, fraction);
      moving |= approach(position.card, position.targetCard, fraction);
      RectF b = position.box, card = position.card;
      float x = b.centerX(), y = b.top + b.height() * .22f;
      targets.add(b);
      cards.add(card);
      int color = tint(v.spec == null ? 0 : v.spec.power());
      float ax = clamp(x, card.left + 12 * d, card.right - 12 * d),
          ay = card.centerY() < y ? card.bottom : card.top;
      p.setColor(0xbb09121f);
      p.setStrokeWidth(3.1f * d);
      c.drawLine(ax, ay, x, y, p);
      c.drawCircle(x, y, 5 * d, p);
      p.setColor(color);
      p.setStrokeWidth(1.5f * d);
      c.drawLine(ax, ay, x, y, p);
      c.drawCircle(x, y, 3.3f * d, p);
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(1.4f * d);
      float end = Math.min(14 * d, b.width() * .22f);
      for (float q : new float[] {b.left, b.right})
        for (float z : new float[] {b.top, b.bottom}) {
          c.drawLine(q, z, q + (q == b.left ? end : -end), z, p);
          c.drawLine(q, z, q, z + (z == b.top ? end : -end), p);
        }
      p.setStyle(Paint.Style.FILL);
    }
    for (int i = 0; i < items.size(); i++) {
      Result v = items.get(i);
      RectF r = cards.get(i);
      float x = r.left + 12 * d, y = r.top, room = r.width() - 19 * d;
      int color = tint(v.spec == null ? 0 : v.spec.power());
      p.setColor(0xf0101926);
      c.drawRoundRect(r, 10 * d, 10 * d, p);
      p.setColor(color);
      c.drawRoundRect(r.left + 4 * d, y + 9 * d, r.left + 7 * d, r.bottom - 9 * d, d, d, p);
      text(
          c,
          v.spec == null ? "Авто  ·  " + v.id : (v.confirmed ? "" : "? ") + v.spec.model,
          x,
          y + 17 * d,
          room,
          13,
          Color.WHITE,
          true);
      text(
          c,
          v.spec == null
              ? "Выбрать модель"
              : v.spec.power() == 0 ? "Мощность неизвестна" : v.spec.hp + " л.с.",
          x,
          y + 36 * d,
          room,
          v.spec == null || v.spec.power() == 0 ? 13 : 17,
          color,
          true);
      text(
          c,
          v.spec == null || v.spec.drive.equals("—") ? "Привод неизвестен" : v.spec.drive,
          x,
          y + 51 * d,
          room,
          12,
          0xffdee7f2,
          false);
      text(c, v.plate.isEmpty() ? "№  —" : v.plate, x, y + 67 * d, room, 13, 0xfff3f6fa, true);
    }
    if (moving) postInvalidateOnAnimation();
  }

  public boolean onTouchEvent(MotionEvent e) {
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        downX = e.getX();
        downY = e.getY();
        single = true;
        break;
      case MotionEvent.ACTION_POINTER_DOWN:
      case MotionEvent.ACTION_CANCEL:
        single = false;
        break;
      case MotionEvent.ACTION_UP:
        if (single && Math.hypot(e.getX() - downX, e.getY() - downY) < 14 * d) {
          performClick();
          for (List<RectF> boxes : Arrays.asList(cards, targets))
            for (int i = boxes.size() - 1; i >= 0; i--)
              if (boxes.get(i).contains(e.getX(), e.getY())) {
                tap.accept(items.get(i));
                return true;
              }
        }
    }
    return true;
  }

  public boolean performClick() {
    super.performClick();
    return true;
  }
}
