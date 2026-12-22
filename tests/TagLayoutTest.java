package ru.autolens.camera;

import java.util.*;

final class TagLayoutTest {
  private static int cases;

  private static void check(boolean ok) {
    if (!ok) throw new AssertionError("Размещение, проверка " + (cases + 1));
    cases++;
  }

  static TagLayout.Item tag(float x, float y, float width, float height) {
    TagLayout.Item a = new TagLayout.Item();
    a.car.set(x, y, width, height);
    a.nameWidth = 108;
    a.fullWidth = 172;
    a.nameHeight = 23;
    a.fullHeight = 39;
    return a;
  }

  static void safe(List<TagLayout.Item> items, float w, float h) {
    for (TagLayout.Item a : items) {
      if (a.tag.w <= 0) continue;
      if (a.tag.x < 0 || a.tag.y < 0 || a.tag.right() > w || a.tag.bottom() > h)
        throw new AssertionError("За границей");
      for (TagLayout.Item other : items) {
        if (a.tag.hits(other.car, 0)) throw new AssertionError("Подпись на машине");
        if (a != other && other.tag.w > 0 && a.tag.hits(other.tag, 0))
          throw new AssertionError("Наложение подписей");
      }
    }
  }

  public static void main(String[] args) {
    TagLayout layout = new TagLayout();
    TagLayout.Item single = tag(14, 150, 76, 45);
    List<TagLayout.Item> items = new ArrayList<>(List.of(single));
    layout.arrange(items, 360, 560);
    check(single.full && single.tag.w > 0 && single.tag.bottom() < single.car.y);
    int place = single.place;
    single.car.x += 2;
    layout.arrange(items, 360, 560);
    check(single.place == place);
    single.car.y = 4;
    layout.arrange(items, 360, 560);
    check(single.tag.y >= single.car.bottom());
    single.car.y = 150;
    layout.arrange(items, 360, 560);
    check(single.tag.y >= single.car.bottom());
    layout.arrange(items, 130, 560);
    check(!single.full && single.tag.w > 0);
    single.car.set(0, 0, 360, 560);
    layout.arrange(items, 360, 560);
    check(single.tag.w == 0);
    items.clear();
    for (int i = 0; i < 9; i++) items.add(tag(40 * i, 200, 38, 66));
    layout.arrange(items, 360, 560);
    safe(items, 360, 560);
    check(items.stream().filter(t -> t.tag.w > 0).count() >= 7);
    Random random = new Random(21);
    for (int i = 0; i < 1000; i++) {
      items.clear();
      float w = i % 2 == 0 ? 360 : 640, h = i % 2 == 0 ? 600 : 185;
      for (int j = 0; j < 12; j++) {
        TagLayout.Item m =
            tag(
                random.nextInt((int) w),
                random.nextInt((int) h),
                30 + random.nextInt(90),
                25 + random.nextInt(100));
        if (j % 4 == 0) m.nameWidth = 0;
        items.add(m);
      }
      layout.arrange(items, w, h);
      safe(items, w, h);
      if (items.get(0).tag.w != 0) throw new AssertionError();
    }
    System.out.println("Размещение — " + cases + " проверок и 1000 сцен");
  }
}
