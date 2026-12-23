package ru.autolens.camera;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Сопоставление машин внутри одной записи. Номер имеет больший вес, чем ID трекера.
final class SessionIndex {
  record Observation(
      int track,
      Road.Box box,
      String model,
      String hp,
      String drive,
      String plate,
      boolean confirmed,
      int color,
      long hash,
      float quality,
      float[] features,
      long firstSeen,
      boolean correction) {
    Observation(
        int track,
        Road.Box box,
        String model,
        String hp,
        String drive,
        String plate,
        boolean confirmed,
        int color,
        long hash,
        float quality,
        float[] features,
        long firstSeen) {
      this(
          track, box, model, hp, drive, plate, confirmed, color, hash, quality, features, firstSeen,
          false);
    }

    Observation(
        int track,
        Road.Box box,
        String model,
        String hp,
        String drive,
        String plate,
        boolean confirmed,
        int color,
        long hash,
        float quality) {
      this(track, box, model, hp, drive, plate, confirmed, color, hash, quality, null, 0, false);
    }
  }

  static final class Entry {
    final int id;
    long first;
    long last, hash;
    int track, color;
    float quality;
    float[] features;
    Road.Box box;
    String model = "", hp = "", drive = "", plate = "", image = "";

    String imageName() {
      return SessionFiles.choose(id, image);
    }

    boolean confirmed;

    Entry(int id, long time) {
      this.id = id;
      first = time;
    }

    void update(Observation o, long time) {
      last = time;
      track = o.track;
      if (o.features != null) features = o.features;
      box = new Road.Box(o.box.l, o.box.t, o.box.r, o.box.b);
      if (o.correction || !o.plate.isEmpty()) plate = o.plate;
      if (!o.model.isEmpty() && (o.confirmed || !confirmed)) {
        model = o.model;
        hp = o.hp;
        drive = o.drive;
        confirmed = o.confirmed;
      }
      if (quality == 0 || o.quality >= quality * .85f) {
        color = o.color;
        hash = o.hash;
      }
    }
  }

  final List<Entry> entries = new ArrayList<>();

  record Merge(int keep, int remove, boolean useRemovedImage) {}

  final List<Merge> merges = new ArrayList<>();
  private int serial;
  private final java.util.Map<Integer, Entry> aliases = new java.util.HashMap<>();

  // Все наблюдения одного кадра передаются вместе, чтобы соседние машины не слились.
  List<Entry> accept(List<Observation> observations, long time) {
    merges.clear();
    Set<Integer> visible = new HashSet<>();
    for (Observation o : observations) visible.add(o.track);
    Set<Entry> used = new HashSet<>();
    List<Entry> result = new ArrayList<>();
    for (Observation o : observations) {
      if (o.correction) {
        Entry direct = aliases.get(o.track);
        if (direct == null)
          for (Entry e : entries)
            if (e.track == o.track) {
              direct = e;
              break;
            }
        if (direct != null && entries.contains(direct) && !used.contains(direct)) {
          direct.update(o, time);
          aliases.put(o.track, direct);
          used.add(direct);
          result.add(direct);
          continue;
        }
      }
      // Редко детектор выдаёт почти одинаковые рамки одной машины в одном кадре.
      Entry duplicate = null;
      Entry known = aliases.get(o.track);
      for (Entry e : used) {
        if (e.box == null || e.box.overlap(o.box) < .80f || Long.bitCount(e.hash ^ o.hash) > 6)
          continue;
        if (e.track != o.track && !e.plate.isEmpty() && o.plate.isEmpty()) continue;
        if (!e.plate.isEmpty() && !o.plate.isEmpty() && !e.plate.equals(o.plate)) continue;
        if (conflicting(e, o)) continue;
        if (known != null
            && known != e
            && ((!known.plate.isEmpty()
                    && !known.plate.equals(e.plate)
                    && !known.plate.equals(o.plate))
                || colorDistance(known.color, e.color) > 80
                || (known.confirmed && e.confirmed && !known.model.equals(e.model)))) continue;
        duplicate = e;
        break;
      }
      if (duplicate != null) {
        Entry old = aliases.get(o.track);
        if (old != null && old != duplicate && !used.contains(old))
          merge(
              duplicate,
              old,
              !duplicate.plate.isEmpty()
                  ? duplicate.plate
                  : !o.plate.isEmpty() ? o.plate : old.plate);
        duplicate.update(o, time);
        aliases.put(o.track, duplicate);
        result.add(duplicate);
        continue;
      }
      Entry plateMatch = null, trackMatch = null;
      if (!o.plate.isEmpty()) {
        for (Entry e : entries) {
          if (e.plate.equals(o.plate)) {
            if (e.track != o.track
                && (conflicting(e, o)
                    || (visible.contains(e.track) && e.box.overlap(o.box) < .60f))) {
              // Один номер на двух удалённых рамках может быть ошибкой чтения.
              o =
                  new Observation(
                      o.track,
                      o.box,
                      o.model,
                      o.hp,
                      o.drive,
                      "",
                      o.confirmed,
                      o.color,
                      o.hash,
                      o.quality,
                      o.features,
                      o.firstSeen,
                      o.correction);
              break;
            }
            if (used.contains(e) && e.box.overlap(o.box) < .60f) continue;
            plateMatch = e;
            break;
          }
        }
      }
      Entry aliased = aliases.get(o.track);
      if (aliased != null
          && entries.contains(aliased)
          && !used.contains(aliased)
          && (aliased.track == o.track || aliased.plate.isEmpty() || !o.plate.isEmpty())
          && (!conflicting(aliased, o) || (aliased.track == o.track && o.correction))
          && (o.plate.isEmpty() || aliased.plate.isEmpty() || aliased.plate.equals(o.plate)))
        trackMatch = aliased;
      for (Entry e : entries)
        if (trackMatch == null
            && !used.contains(e)
            && e.track == o.track
            && (!conflicting(e, o) || o.correction)
            && (o.plate.isEmpty() || e.plate.isEmpty() || e.plate.equals(o.plate))) {
          trackMatch = e;
          break;
        }
      if (plateMatch != null && used.contains(plateMatch)) {
        // Перекрывающиеся рамки одного номера в одном кадре считаем одной машиной.
        if (trackMatch != null && trackMatch != plateMatch) merge(plateMatch, trackMatch, o.plate);
        aliases.put(o.track, plateMatch);
        result.add(plateMatch);
        continue;
      }
      if (plateMatch != null && trackMatch != null && plateMatch != trackMatch) {
        Entry keep = plateMatch.first <= trackMatch.first ? plateMatch : trackMatch;
        Entry remove = keep == plateMatch ? trackMatch : plateMatch;
        merge(keep, remove, o.plate);
      }
      // После смены ракурса номер может оставаться нечитаемым. Сравниваем уже
      // рассчитанные признаки, только если машины не были в кадре одновременно.
      if (plateMatch == null
          && o.features != null
          && (trackMatch == null || trackMatch.features != o.features)) {
        Entry candidate = null;
        float top = 0, second = 0;
        long first = trackMatch != null ? trackMatch.first : o.firstSeen > 0 ? o.firstSeen : time;
        String plate = !o.plate.isEmpty() ? o.plate : trackMatch == null ? "" : trackMatch.plate;
        for (Entry e : entries) {
          if (e.features == null
              || e.last >= first
              || first - e.last > 60000
              || visible.contains(e.track)
              || used.contains(e)
              || (e.track != o.track && !e.plate.isEmpty() && !e.plate.equals(o.plate))
              || (trackMatch != null && e != trackMatch && !trackMatch.plate.isEmpty()
                  && !trackMatch.plate.equals(o.plate))
              || colorDistance(e.color, o.color) > 36
              || (!plate.isEmpty() && !e.plate.isEmpty() && !e.plate.equals(plate))
              || (o.confirmed && e.confirmed && !o.model.equals(e.model))) continue;
          float score = Road.dot(e.features, o.features);
          if (score > top) {
            second = top;
            top = score;
            candidate = e;
          } else second = Math.max(second, score);
        }
        if (candidate != null && top >= .88f && top - second >= .065f) {
          if (trackMatch != null)
            merge(candidate, trackMatch, plate.isEmpty() ? candidate.plate : plate);
          candidate.update(o, time);
          aliases.put(o.track, candidate);
          used.add(candidate);
          result.add(candidate);
          continue;
        }
      }
      Entry best = null;
      double bestScore = 0;
      for (Entry e : entries) {
        if (used.contains(e)) continue;
        if (e.track != o.track && !e.plate.isEmpty() && o.plate.isEmpty()) continue;
        if (!o.plate.isEmpty() && !e.plate.isEmpty() && !o.plate.equals(e.plate)) continue;
        if (conflicting(e, o) && !(e.track == o.track && o.correction)) continue;
        double score = 0;
        if (!o.plate.isEmpty() && o.plate.equals(e.plate)) {
          score = 4;
        } else if (e.track == o.track) {
          score = 3;
        } else if (!visible.contains(e.track)
            && time >= e.last
            && time - e.last <= 8000
            && e.box != null
            && (o.firstSeen == 0 || e.last < o.firstSeen)) {
          float overlap = e.box.overlap(o.box);
          int difference = Long.bitCount(e.hash ^ o.hash);
          if (time - e.last <= 1400 && overlap >= .55f && difference <= 20) score = overlap;
          else if (time - e.last <= 1400 && overlap >= .82f && difference <= 28)
            score = overlap * .8;
          else if (sameAppearance(e, o)) {
            // После поворота ID может смениться. Требуем похожий снимок и близкое положение.
            float distance = (float) Math.hypot(e.box.x() - o.box.x(), e.box.y() - o.box.y());
            float ratio =
                Math.min(e.box.area(), o.box.area()) / Math.max(e.box.area(), o.box.area());
            if (distance <= .35f && ratio >= .55f) score = .4;
          }
        }
        if (score > bestScore) {
          best = e;
          bestScore = score;
        }
      }
      if (best == null) {
        best = new Entry(++serial, o.firstSeen > 0 ? Math.min(time, o.firstSeen) : time);
        entries.add(best);
      }
      best.update(o, time);
      aliases.put(o.track, best);
      used.add(best);
      result.add(best);
    }
    return result;
  }

  private void merge(Entry keep, Entry remove, String plate) {
    boolean useRemovedImage = remove.quality > keep.quality;
    keep.first = Math.min(keep.first, remove.first);
    if (useRemovedImage) {
      keep.quality = remove.quality;
      keep.image = remove.imageName();
      keep.color = remove.color;
      keep.hash = remove.hash;
    }
    if (keep.model.isEmpty() || remove.confirmed && !keep.confirmed) {
      keep.model = remove.model;
      keep.hp = remove.hp;
      keep.drive = remove.drive;
      keep.confirmed = remove.confirmed;
    }
    keep.plate = plate;
    entries.remove(remove);
    for (java.util.Map.Entry<Integer, Entry> alias : aliases.entrySet())
      if (alias.getValue() == remove) alias.setValue(keep);
    merges.add(new Merge(keep.id, remove.id, useRemovedImage));
  }

  // Пользователь явно выбрал два снимка. Сохраняем выбранный снимок и первое время.
  static boolean combine(List<Entry> cars, int chosen, int duplicate) {
    Entry a = null, b = null;
    for (Entry e : cars) {
      if (e.id == chosen) a = e;
      if (e.id == duplicate) b = e;
    }
    if (a == null
        || b == null
        || a == b
        || (!a.plate.isEmpty() && !b.plate.isEmpty() && !a.plate.equals(b.plate))) return false;
    a.first = Math.min(a.first, b.first);
    a.last = Math.max(a.last, b.last);
    if (a.plate.isEmpty()) a.plate = b.plate;
    if (a.model.isEmpty() || (!a.confirmed && b.confirmed)) {
      a.model = b.model;
      a.hp = b.hp;
      a.drive = b.drive;
      a.confirmed = b.confirmed;
    }
    cars.remove(b);
    cars.sort(java.util.Comparator.comparingLong(e -> e.first));
    return true;
  }

  private static boolean conflicting(Entry e, Observation o) {
    return colorDistance(e.color, o.color) > 80
        || (e.confirmed && o.confirmed && !e.model.equals(o.model));
  }

  private static boolean sameAppearance(Entry e, Observation o) {
    if (Long.bitCount(e.hash ^ o.hash) > 4 || colorDistance(e.color, o.color) > 24) return false;
    return !e.confirmed || !o.confirmed || e.model.equals(o.model);
  }

  private static int colorDistance(int a, int b) {
    return Math.max(
        Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)),
        Math.max(Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)), Math.abs((a & 255) - (b & 255))));
  }
}
