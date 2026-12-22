package ru.autolens.camera;

import java.util.List;

// Все размеры в dp. Обход в порядке ID сохраняет места подписей при смене выбора.
final class TagLayout {
  static class Area {
    float x, y, w, h;

    void set(float x, float y, float w, float h) {
      this.x = x;
      this.y = y;
      this.w = w;
      this.h = h;
    }

    float right() {
      return x + w;
    }

    float bottom() {
      return y + h;
    }

    float cx() {
      return x + w / 2;
    }

    float cy() {
      return y + h / 2;
    }

    boolean hits(Area other, float gap) {
      return x < other.right() + gap
          && right() + gap > other.x
          && y < other.bottom() + gap
          && bottom() + gap > other.y;
    }
  }

  static class Item {
    final Area car = new Area(), tag = new Area();
    float nameWidth, fullWidth, nameHeight, fullHeight;
    boolean full;
    int place = -1;
  }

  private final Area trial = new Area();

  void arrange(List<? extends Item> items, float width, float height) {
    for (int i = 0; i < items.size(); i++) {
      Item item = items.get(i);
      Area car = item.car, tag = item.tag;
      tag.w = 0;
      if (item.nameWidth <= 0) continue;
      float best = Float.MAX_VALUE;
      int winner = -1;
      // При тесноте предпочитаем короткое название рядом с машиной, а не длинную выноску.
      for (int pass = 0; pass < 2; pass++) {
        boolean full = pass == 0;
        if (full && item.fullWidth <= 0) continue;
        float w = full ? item.fullWidth : item.nameWidth,
            h = full ? item.fullHeight : item.nameHeight;
        if (w + 8 > width) continue;
        for (int layer = 0; layer < 4; layer++) {
          for (int side = 0; side < 4; side++) {
            if (side >= 2 && layer > 0) continue;
            for (int step = 0; step < 5; step++) {
              float shift = (step % 2 == 0 ? 1 : -1) * ((step + 1) / 2) * .36f;
              float x = car.cx() - w / 2, y = car.cy() - h / 2;
              if (side < 2) {
                x = Math.max(4, Math.min(width - w - 4, x + shift * w));
                float gap = 7 + layer * (h + 5);
                y = side == 0 ? car.y - gap - h : car.bottom() + gap;
              } else {
                y = Math.max(4, Math.min(height - h - 4, y + shift * h));
                x = side == 2 ? car.x - 7 - w : car.right() + 7;
              }
              if (x < 3.99f || y < 3.99f || x + w > width - 3.99f || y + h > height - 3.99f)
                continue;
              int place = layer * 20 + side * 5 + step;
              float cost =
                  layer * 24
                      + (side == 0 ? 0 : side == 1 ? 4 : 14)
                      + Math.abs(shift) * 28
                      + (full ? 0 : 18)
                      + (place == item.place ? -28 : 0);
              if (cost >= best) continue;
              trial.set(x, y, w, h);
              if (blocked(items, i)) continue;
              best = cost;
              winner = place;
              item.full = full;
              tag.set(x, y, w, h);
            }
          }
        }
      }
      item.place = winner;
    }
  }

  private boolean blocked(List<? extends Item> items, int current) {
    for (int j = 0; j < items.size(); j++) {
      Item other = items.get(j);
      if (trial.hits(other.car, 3)) return true;
      if (j < current && other.tag.w > 0 && trial.hits(other.tag, 3)) return true;
    }
    return false;
  }
}
