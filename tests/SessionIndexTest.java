package ru.autolens.camera;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class SessionIndexTest {
  private static int cases;

  private static void check(boolean ok) {
    if (!ok) throw new AssertionError("case " + (cases + 1));
    cases++;
  }

  private static Road.Box box(float x) {
    return new Road.Box(x, .2f, x + .2f, .5f);
  }

  private static SessionIndex.Observation car(
      int id, float x, String plate, long hash, float quality) {
    return new SessionIndex.Observation(
        id, box(x), "Zeekr", "300", "полный", plate, true, 0xff888888, hash, quality);
  }

  private static SessionIndex.Entry one(SessionIndex index, SessionIndex.Observation o, long t) {
    return index.accept(Collections.singletonList(o), t).get(0);
  }

  public static void main(String[] args) {
    SessionIndex index = new SessionIndex();
    SessionIndex.Entry a = one(index, car(1, .1f, "", 0, 100), 1000);
    check(one(index, car(1, .12f, "А111АА 16", 0, 120), 1100) == a);
    check(a.plate.equals("А111АА 16") && a.first == 1000);
    check(one(index, car(9, .7f, "А111АА 16", 0, 100), 20000) == a);
    check(index.entries.size() == 1);

    // Поздний номер связывает ранее созданные записи.
    SessionIndex.Entry b = one(index, car(10, .1f, "", 0xffffL, 200), 35000);
    b.quality = 200;
    a.quality = 100;
    check(b != a);
    check(one(index, car(10, .1f, "А111АА 16", 0xffffL, 200), 35100) == a);
    check(index.entries.size() == 1);
    check(a.first == 1000 && a.quality == 200);
    check(index.merges.size() == 1 && index.merges.get(0).useRemovedImage());

    // Одинаковая модель и цвет у соседних машин не объединяют их.
    index = new SessionIndex();
    List<SessionIndex.Entry> two =
        index.accept(Arrays.asList(car(1, .1f, "", 0, 100), car(2, .4f, "", 0, 100)), 1000);
    check(two.get(0) != two.get(1));
    two =
        index.accept(
            Arrays.asList(car(1, .1f, "А111АА 16", 0, 100), car(2, .4f, "А111АА 16", 0, 100)),
            1100);
    check(two.get(0) != two.get(1));
    check(two.get(1).plate.isEmpty());

    // Две перекрывающиеся рамки с одним номером не создают дубликат.
    index = new SessionIndex();
    two =
        index.accept(
            Arrays.asList(car(1, .1f, "А111АА 16", 0, 100), car(2, .11f, "А111АА 16", 0, 100)),
            1000);
    check(two.get(0) == two.get(1) && index.entries.size() == 1);

    // У второй перекрывающейся рамки уже была отдельная запись до чтения номера.
    index = new SessionIndex();
    a = one(index, car(1, .1f, "А111АА 16", 0, 100), 1000);
    b = one(index, car(2, .4f, "", 0, 100), 20000);
    b.quality = 150;
    two =
        index.accept(
            Arrays.asList(car(1, .1f, "А111АА 16", 0, 100), car(2, .11f, "А111АА 16", 0, 100)),
            20100);
    check(two.get(0) == two.get(1) && index.entries.size() == 1);
    check(index.merges.size() == 1 && index.merges.get(0).useRemovedImage());

    // Смена ID рядом с прежней рамкой и похожим снимком.
    index = new SessionIndex();
    a = one(index, car(1, .1f, "", 0, 100), 1000);
    check(one(index, car(2, .11f, "", 1, 100), 1200) == a);
    check(one(index, car(3, .15f, "", 1, 100), 4000) == a);
    check(one(index, car(4, .75f, "", 1, 100), 4100) != a);

    // Разные номера одного ID означают разные записи.
    index = new SessionIndex();
    a = one(index, car(1, .1f, "А111АА 16", 0, 100), 1000);
    check(one(index, car(1, .1f, "В222ВВ 16", 0, 100), 1100) != a);
    check(!SessionIndex.combine(index.entries, 1, 2));
    check(index.entries.size() == 2);
    b = one(index, car(9, .7f, "", 0, 200), 3000);
    check(SessionIndex.combine(index.entries, b.id, a.id));
    check(b.first == 1000 && b.last == 3000 && b.plate.equals("А111АА 16"));
    check(!SessionIndex.combine(index.entries, b.id, b.id));
    check(index.entries.size() == 2);
    // Внешний вид связывает машину после смены идентификатора.
    index = new SessionIndex();
    a =
        one(
            index,
            new SessionIndex.Observation(
                1, box(.1f), "", "", "", "", false, 0, 0, 100, new float[] {1, 0}, 950),
            1000);
    b =
        one(
            index,
            new SessionIndex.Observation(
                2, box(.7f), "", "", "", "", false, 0, 0, 100, null, 15000),
            15100);
    check(a != b && a.first == 950);
    check(
        one(
                index,
                new SessionIndex.Observation(
                    2, box(.7f), "", "", "", "", false, 0, 0, 100, new float[] {1, 0}, 15000),
                15500)
            == a);
    check(index.entries.size() == 1 && a.first == 950 && a.last == 15500);
    check(
        one(
                index,
                new SessionIndex.Observation(
                    3, box(.1f), "", "", "", "", false, 0, 0, 100, new float[] {1, 0}, 15100),
                16000)
            != a);
    // Между похожими машинами нет явного лидера — не объединяем.
    check(
        one(
                index,
                new SessionIndex.Observation(
                    4, box(.4f), "", "", "", "", false, 0, 0, 100, new float[] {1, 0}, 30000),
                30100)
            != a);
    check(index.entries.size() == 3);
    System.out.println("SessionIndex: " + cases + " проверок");
  }
}
