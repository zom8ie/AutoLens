package ru.autolens.camera;

import static ru.autolens.camera.Road.*;

import java.util.*;

public class RoadTest {
  private static int n;

  private static void check(boolean ok) {
    if (!ok) throw new AssertionError("case " + (n + 1));
    n++;
  }

  public static void main(String[] args) {
    check(plate("Y920PE716 RUS").equals("У920РЕ 716"));
    check(plate(" e 979 MB 716").equals("Е979МВ 716"));
    check(plate("B534XC716").equals("В534ХС 716"));
    check(plate("Р311НН116").equals("Р311НН 116"));
    check(plate("A000AA16").isEmpty());
    check(plate("123456789").isEmpty());
    check(plate("XX345E56").isEmpty());
    check(plate("О118ЕЕ?66").isEmpty());
    check(plate("С113?А 716").isEmpty());
    Tracker db = new Tracker();
    Box a = new Box(.1f, .2f, .4f, .55f), b = new Box(.6f, .2f, .9f, .55f);
    List<Track> old = db.update(Arrays.asList(a, b), 100, true);
    Track one = old.get(0);
    check(db.update(Arrays.asList(b, a), 180, false).get(0) == one);
    one.read("А111АА 16", false);
    check(one.number.isEmpty());
    one.read("А111АА 16", false);
    check(!one.number.isEmpty());
    check(db.update(Collections.emptyList(), 260, false).contains(one));
    check(db.update(Collections.singletonList(a), 320, false).get(0) == one);
    db.clear();
    check(db.update(Collections.singletonList(a), 400, true).get(0) != one);
    Spec polo = new Spec("VW Polo", "90–125", "передний"),
        other = new Spec("Вторая", "200", "полный");
    check(polo.power() == 107 && other.power() == 200);
    one.see(polo, false);
    check(one.guess == null);
    one.see(polo, false);
    check(one.guess == polo);
    one.see(null, false);
    one.see(null, false);
    check(one.guess == polo);
    one.see(null, false);
    check(one.guess == null);
    List<Spec> labels = Arrays.asList(polo, other);
    List<float[]> bank = Arrays.asList(new float[] {1, 0}, new float[] {0, 1});
    check(compare(new float[] {1, 0}, labels, bank) == polo);
    check(compare(unit(new float[] {1, 1}), labels, bank) == null);
    check(compare(unit(new float[] {0, 1}), labels, bank) == other);
    check(prediction(new float[] {-.5f, 5f, 0f}) == 1);
    check(prediction(new float[] {0f, 1f, 12f}) == -1);
    check(prediction(new float[] {10001f, 10001f, 10000f}) == -1);
    check(prediction(new float[] {2000f, 1000f, 1000f}) == 0);
    check(prediction(new float[] {Float.NaN, 1, 1}) == -1);
    check(prediction(new float[897]) == -1);
    check(searchKey("Škoda Octavia").startsWith("skoda"));
    check(searchKey("Mercedes-Benz  GLC").equals("mercedesbenzglc"));
    check(searchKey("УАЗ Патриот").equals("уазпатриот"));
    Spec missing = new Spec("Редкая модель", "—", "—");
    check(missing.power() == 0 && missing.toString().equals("Редкая модель"));
    check(compare(new float[] {.84f, 0f}, labels, bank, .85f) == null);
    check(compare(new float[] {.88f, 0f}, labels, bank, .85f) == polo);
    Spec anotherPolo = new Spec("VW Polo", "105", "передний");
    check(
        compare(
                new float[] {1, 0},
                Arrays.asList(polo, anotherPolo),
                Arrays.asList(new float[] {1, 0}, new float[] {.98f, .15f}),
                .85f)
            == polo);
    one.see(polo, false);
    one.see(anotherPolo, false);
    check(one.guess == anotherPolo);
    one.read("А212ХК 116", true);
    check(one.guess == null);
    Tracker live = new Tracker();
    check(live.update(List.of(a), 100, false).isEmpty());
    Track moving = live.update(List.of(a.offset(.08f, 0)), 170, false).get(0);
    check(live.update(List.of(), 240, false).contains(moving));
    check(live.update(List.of(a.offset(.22f, 0)), 320, false).get(0) == moving);
    moving.see(polo, false, true);
    check(moving.guess == polo);
    moving.see(other, false, true);
    check(moving.guess == polo);
    moving.see(other, false, true);
    check(moving.guess == other);
    check(live.update(List.of(), 700, false).isEmpty());
    Tracker gap = new Tracker();
    gap.update(List.of(a), 100, false);
    Track first = gap.update(List.of(a), 180, false).get(0);
    check(first.firstSeen == 100);
    check(gap.update(List.of(), 360, false).isEmpty());
    check(gap.update(List.of(a), 410, false).get(0) == first);
    check(dashboard(new Box(0f, .65f, 1f, 1f)));
    check(!dashboard(new Box(.1f, .5f, .9f, .95f)));
    check(!dashboard(new Box(0f, .1f, 1f, 1f)));
    check(ocrCoordinate(300, 100, 300, 900) == 200);
    check(ocrCoordinate(0, 100, 300, 900) == 100);
    check(ocrCoordinate(900, 100, 300, 900) == 400);
    check(ocrCoordinate(45, 0, 90, 90) == 45);
    check(ocrOrder(true, 2000) < ocrOrder(false, 0));
    check(ocrOrder(true, 1000) < ocrOrder(true, 2000));
    System.out.println("OK: " + n);
  }
}
