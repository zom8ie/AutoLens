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
    // Пустой номер новой рамки не должен склеить старый номер через alias.
    SessionIndex aliases = new SessionIndex();
    SessionIndex.Entry numberedAlias = one(aliases, car(101, .1f, "А111АА 16", 0, 100), 1000);
    check(one(aliases, car(102, .1f, "А111АА 16", 0, 100), 1100) == numberedAlias);
    SessionIndex.Entry other = one(aliases, car(103, .7f, "", 0, 100), 1200);
    List<SessionIndex.Entry> adjacent = aliases.accept(
        Arrays.asList(car(103, .1f, "", 0, 100), car(102, .1f, "", 0, 100)), 1300);
    check(adjacent.get(0) == other && adjacent.get(1) == numberedAlias);
    check(other.plate.isEmpty() && numberedAlias.plate.equals("А111АА 16") && aliases.merges.isEmpty());

    // Сходство признаков не переносит номер существующей карточки на другую.
    SessionIndex appearance = new SessionIndex();
    SessionIndex.Entry unnumbered = one(appearance, new SessionIndex.Observation(
        201, box(.7f), "", "", "", "", false, 0xff888888, 0, 100, new float[] {1, 0}, 1000), 1000);
    SessionIndex.Entry numberedAppearance = one(appearance, car(202, .1f, "А222АА 16", 0, 100), 2000);
    check(numberedAppearance != unnumbered);
    check(one(appearance, new SessionIndex.Observation(
        202, box(.1f), "", "", "", "", false, 0xff888888, 0, 100, new float[] {1, 0}, 2000), 2100)
        == numberedAppearance);
    check(unnumbered.plate.isEmpty() && numberedAppearance.plate.equals("А222АА 16") && appearance.merges.isEmpty());

    SessionIndex safety = new SessionIndex();
    SessionIndex.Entry numbered = one(safety, car(101, .1f, "А111АА 16", 0, 100), 1000);
    SessionIndex.Entry replaced = one(safety, car(102, .1f, "", 0, 100), 1200);
    check(numbered != replaced && replaced.plate.isEmpty() && numbered.plate.equals("А111АА 16"));
    check(one(safety, car(102, .1f, "А111АА 16", 0, 100), 1400) == numbered);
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
    // Почти совпадающие рамки без номера и с одинаковым снимком — одна запись.
    index = new SessionIndex();
    two = index.accept(Arrays.asList(car(1, .1f, "", 0, 100), car(2, .105f, "", 0, 100)), 1000);
    check(two.get(0) == two.get(1) && index.entries.size() == 1);
    a = two.get(0);
    check(one(index, car(1, .1f, "", 0, 100), 1100) == a);
    check(one(index, car(2, .105f, "", 0, 100), 1200) == a);
    // Совпадающие рамки не сливаются при явном различии внешности или номеров.
    index = new SessionIndex();
    two =
        index.accept(
            Arrays.asList(car(1, .1f, "", 0, 100), car(2, .105f, "", 0xffffffffffffffffL, 100)),
            1000);
    check(two.get(0) != two.get(1));
    index = new SessionIndex();
    two =
        index.accept(
            Arrays.asList(car(1, .1f, "А111АА 16", 0, 100), car(2, .105f, "В222ВВ 16", 0, 100)),
            1000);
    check(two.get(0) != two.get(1));
    // Ошибка OCR не должна склеивать две разномастные машины и удалять снимок.
    index = new SessionIndex();
    SessionIndex.Observation red =
        new SessionIndex.Observation(
            1, box(.1f), "", "", "", "А111АА 16", false, 0xffd02020, 0, 100);
    SessionIndex.Observation blue =
        new SessionIndex.Observation(2, box(.6f), "", "", "", "", false, 0xff2020d0, 0, 200);
    a = one(index, red, 1000);
    b = one(index, blue, 20000);
    check(a != b);
    SessionIndex.Observation badOcr =
        new SessionIndex.Observation(
            2, box(.6f), "", "", "", "А111АА 16", false, 0xff2020d0, 0, 200);
    check(one(index, badOcr, 20100) == b && index.entries.size() == 2 && index.merges.isEmpty());
    check(b.plate.isEmpty() && a.plate.equals("А111АА 16"));
    // Почти совпадающие рамки и hash не сливают явно разные цвета.
    index = new SessionIndex();
    SessionIndex.Observation red2 =
        new SessionIndex.Observation(1, box(.1f), "", "", "", "", false, 0xffd02020, 0, 100);
    SessionIndex.Observation blue2 =
        new SessionIndex.Observation(2, box(.105f), "", "", "", "", false, 0xff2020d0, 0, 200);
    two = index.accept(Arrays.asList(red2, blue2), 1000);
    check(two.get(0) != two.get(1) && index.entries.size() == 2 && index.merges.isEmpty());
    index = new SessionIndex();
    red =
        new SessionIndex.Observation(
            1, box(.1f), "Lada", "", "", "", true, 0xffd02020, 0, 100, null, 900);
    blue =
        new SessionIndex.Observation(
            2, box(.105f), "Toyota", "", "", "", true, 0xff2020d0, 0, 200, null, 1200);
    a = one(index, red, 1000);
    b = one(index, blue, 1300);
    check(a != b && index.entries.size() == 2 && index.merges.isEmpty());
    // ID ошибочно перешёл от синего автомобиля к красному с другим номером.
    index = new SessionIndex();
    red =
        new SessionIndex.Observation(
            1, box(.1f), "", "", "", "А111АА 16", false, 0xffd02020, 0, 100);
    blue = new SessionIndex.Observation(2, box(.6f), "", "", "", "", false, 0xff2020d0, 0, 200);
    a = one(index, red, 1000);
    b = one(index, blue, 20000);
    SessionIndex.Observation idSwap =
        new SessionIndex.Observation(
            2, box(.1f), "", "", "", "А111АА 16", false, 0xffd02020, 0, 150);
    check(one(index, idSwap, 20100) == a && index.entries.size() == 2 && index.merges.isEmpty());
    check(a.plate.equals("А111АА 16") && b.plate.isEmpty());
    // Сменившийся ID не перезаписывает прежний объект без ручного исправления.
    index = new SessionIndex();
    red = new SessionIndex.Observation(7, box(.1f), "Lada", "", "", "", true, 0xffd02020, 0, 100);
    blue =
        new SessionIndex.Observation(7, box(.1f), "Toyota", "", "", "", true, 0xff2020d0, 0, 200);
    a = one(index, red, 1000);
    b = one(index, blue, 1300);
    check(a != b && index.entries.size() == 2 && index.merges.isEmpty());
    // Явное исправление пользователем обновляет карточку вместо создания новой.
    index = new SessionIndex();
    a = one(index, red, 1000);
    SessionIndex.Observation correction =
        new SessionIndex.Observation(
            7, box(.1f), "Toyota", "", "", "", true, 0xff2020d0, 0, 200, null, 900, true);
    check(
        one(index, correction, 1300) == a && index.entries.size() == 1 && a.model.equals("Toyota"));
    // Явное исправление номера меняет старую запись, включая очистку номера.
    index = new SessionIndex();
    a = one(index, car(10, .1f, "А111АА 16", 0, 100), 1000);
    SessionIndex.Observation fixNumber =
        new SessionIndex.Observation(
            10,
            box(.1f),
            "Zeekr",
            "300",
            "полный",
            "В222ВВ 16",
            true,
            0xff888888,
            0,
            100,
            null,
            900,
            true);
    check(
        one(index, fixNumber, 1100) == a
            && a.plate.equals("В222ВВ 16")
            && index.entries.size() == 1);
    SessionIndex.Observation clearNumber =
        new SessionIndex.Observation(
            10, box(.1f), "Zeekr", "300", "полный", "", true, 0xff888888, 0, 100, null, 900, true);
    check(one(index, clearNumber, 1200) == a && a.plate.isEmpty() && index.entries.size() == 1);
    System.out.println("SessionIndex: " + cases + " проверок");
  }
}
