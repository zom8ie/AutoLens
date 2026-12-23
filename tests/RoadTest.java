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
    check(db.update(Collections.emptyList(), 260, false).isEmpty());
    check(db.update(Collections.singletonList(a), 320, false).isEmpty());
    Track rediscovered = db.update(Collections.singletonList(a), 390, false).get(0);
    check(rediscovered != one && rediscovered.number.isEmpty());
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
    check(live.update(List.of(a.offset(.15f, 0)), 240, false).get(0) == moving);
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
    check(gap.update(List.of(a), 410, false).isEmpty());
    check(gap.update(List.of(a), 470, false).get(0) != first);
    check(dashboard(new Box(0f, .65f, 1f, 1f)));
    check(!dashboard(new Box(.1f, .5f, .9f, .95f)));
    check(!dashboard(new Box(0f, .1f, 1f, 1f)));
    check(ocrCoordinate(300, 100, 300, 900) == 200);
    check(ocrCoordinate(0, 100, 300, 900) == 100);
    check(ocrCoordinate(900, 100, 300, 900) == 400);
    check(ocrCoordinate(45, 0, 90, 90) == 45);
    check(ocrOrder(true, 2000) < ocrOrder(false, 0));
    check(ocrOrder(true, 1000) < ocrOrder(true, 2000));
    Box d1 = new Box(.1f, .2f, .4f, .5f),
        d2 = new Box(.11f, .21f, .39f, .49f),
        neighbor = new Box(.36f, .2f, .66f, .5f);
    check(duplicateBox(d1, d2));
    check(!duplicateBox(d1, neighbor));
    check(!duplicateBox(d1, new Box(.10f, .20f, .75f, .6f)));
    List<Box> unique =
        distinctDetections(
            Arrays.asList(
                new Detection(d2, .5f), new Detection(neighbor, .6f), new Detection(d1, .9f)),
            12);
    check(unique.size() == 2 && unique.contains(d1) && unique.contains(neighbor));
    int[] optimal = Tracker.assignment(new float[][] {{.569f, .111f}, {.633f, .538f}}, 2);
    check(optimal[0] == 0 && optimal[1] == 1);
    int[] unmatched = Tracker.assignment(new float[][] {{.1f, .2f}, {.1f, .8f}}, 2);
    check(unmatched[0] == -1 && unmatched[1] == 1);
    check(Tracker.assignment(new float[0][0], 0).length == 0);
    Tracker parked = new Tracker();
    List<Track> cars =
        parked.update(
            Arrays.asList(new Box(0, .2f, .4f, .6f), new Box(.2f, .2f, .6f, .6f)), 100, true);
    Track left = cars.get(0), right = cars.get(1);
    List<Track> updated =
        parked.update(
            Arrays.asList(new Box(.11f, .2f, .51f, .6f), new Box(.32f, .2f, .72f, .6f)),
            200,
            false);
    check(
        updated.contains(left)
            && updated.contains(right)
            && left.box.l == .11f
            && right.box.l == .32f);
    check(joinedPlate(" A123BC. ", "716 RUS").equals("А123ВС 716"));
    check(joinedPlate("A123BC", "16 РУС").equals("А123ВС 16"));
    check(joinedPlate("A123BC", "1167").isEmpty());
    check(joinedPlate("not a plate", "116 RUS").isEmpty());
    check(touchesTileEdge(new Box(.001f, .2f, .4f, .6f), true, false, false, false));
    check(!touchesTileEdge(new Box(.001f, .2f, .4f, .6f), false, false, false, false));
    check(touchesTileEdge(new Box(.2f, .2f, .999f, .6f), false, false, true, false));
    check(!persistentObservation(1249, 1000, false, ""));
    check(persistentObservation(1250, 1000, false, ""));
    check(persistentObservation(1010, 1000, true, ""));
    check(persistentObservation(1010, 1000, false, "А123ВС 16"));
    check(!persistentObservation(999, 1000, false, ""));
    check(!readableVehicle(new Box(0, 0, 83f / 720, 59f / 1200), 720, 1200));
    check(readableVehicle(new Box(0, 0, 120f / 720, 80f / 1200), 720, 1200));
    check(readableVehicle(new Box(0, 0, 150f / 720, 80f / 1200), 720, 1200));
    check(readableVehicle(new Box(0, 0, 144f / 720, 107f / 1200), 720, 1200));
    check(readableVehicle(new Box(0, 0, 160f / 720, 80f / 1200), 720, 1200));
    check(readableVehicle(new Box(0, 0, 119f / 720, 200f / 1200), 720, 1200));
    check(!readableVehicle(new Box(0, 0, 95f / 720, 48f / 1200), 720, 1200));
    check(!classifiableVehicle(new Box(0, 0, 120f / 720, 80f / 1200), 720, 1200));
    check(classifiableVehicle(new Box(0, 0, 128f / 720, 64f / 1200), 720, 1200));
    Tracker jump = new Tracker();
    Track original = jump.update(List.of(a), 100, true).get(0);
    original.read("А123ВС 16", true);
    check(jump.update(List.of(a.offset(.15f, 0)), 180, false).isEmpty());
    Track replacement = jump.update(List.of(a.offset(.15f, 0)), 240, false).get(0);
    check(replacement != original && replacement.number.isEmpty());
    for (int offset = 0; offset < 560; offset += 7)
      check(
          readableVehicle(
              new Box(offset / 720f, .1f, (offset + 160) / 720f, .1f + 80f / 1202), 720, 1202));
    check(joinedPlate("A123BC?", "116").isEmpty());
    check(joinedPlate("A123BC", "116?").isEmpty());
    check(
        Arrays.equals(lightStats(new int[] {0xff000000, 0xffffffff}, 2), new int[] {127, 50, 50}));
    check(Arrays.equals(lightStats(new int[0], 0), new int[] {-1, -1, -1}));
    check(Arrays.equals(lightStats(new int[] {0xff808080}, 1), new int[] {128, 0, 0}));
    System.out.println("OK: " + n);
  }
}
