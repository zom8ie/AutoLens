package ru.autolens.camera;

import java.util.*;

final class Road {
  static final class Spec {
    final String model, hp, drive, key;

    Spec(String m, String h, String d) {
      model = m;
      key = searchKey(m);
      hp = h;
      drive = d;
    }

    int power() {
      String[] values = hp.split("[-–]");
      try {
        return (Integer.parseInt(values[0]) + Integer.parseInt(values[values.length - 1])) / 2;
      } catch (NumberFormatException e) {
        return 0;
      }
    }

    public String toString() {
      return power() == 0 ? model : model + "  ·  " + hp + " л.с.";
    }
  }

  // Распознаём только обычный российский формат. Неполные номера пропускаем.
  static String plate(String raw) {
    if (raw.contains("?")) return "";
    String s = raw.toUpperCase(Locale.ROOT).replaceAll("[^A-ZА-Я0-9]", "").replaceFirst("RUS$", "");
    if (s.length() != 8 && s.length() != 9) return "";
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      int k = "ABEKMHOPCTYX".indexOf(ch);
      if (k >= 0) ch = "АВЕКМНОРСТУХ".charAt(k);
      if (i == 0 || i == 4 || i == 5) {
        if (ch == '0') ch = 'О';
        if (ch == '8') ch = 'В';
        if ("АВЕКМНОРСТУХ".indexOf(ch) < 0) return "";
      } else {
        if (ch == 'О') ch = '0';
        if (ch == 'В') ch = '8';
        if (ch == 'I') ch = '1';
        if (ch < '0' || ch > '9') return "";
      }
      if (i == 6) b.append(' ');
      b.append(ch);
    }
    if (b.substring(1, 4).equals("000") || b.substring(7).matches("00|0[0-9][0-9]")) return "";
    return b.toString();
  }

  static int ocrCoordinate(int position, int offset, int size, int inputSize) {
    if (inputSize <= 0) throw new IllegalArgumentException("Размер изображения");
    return Math.round(offset + position * (size / (float) inputSize));
  }

  static long ocrOrder(boolean candidate, long lastSeen) {
    return candidate ? lastSeen - Long.MAX_VALUE / 2 : lastSeen;
  }

  // Отбрасываем область, закрывающую почти всю ширину и низ кадра.
  static boolean dashboard(Box b) {
    return b.l < .04f && b.r > .96f && b.b > .96f && b.t > .45f && b.area() > .20f;
  }

  static class Box {
    float l, t, r, b;

    Box(float l, float t, float r, float b) {
      this.l = l;
      this.t = t;
      this.r = r;
      this.b = b;
    }

    float x() {
      return (l + r) / 2;
    }

    float y() {
      return (t + b) / 2;
    }

    float area() {
      return (r - l) * (b - t);
    }

    float overlap(Box a) {
      float common =
          Math.max(0, Math.min(a.r, r) - Math.max(a.l, l))
              * Math.max(0, Math.min(a.b, b) - Math.max(a.t, t));
      return common / Math.max(.00001f, area() + a.area() - common);
    }

    Box offset(float x, float y) {
      return new Box(l + x, t + y, r + x, b + y);
    }
  }

  static final class Track {
    final int id;
    Box box;
    int misses, votes, unknown, plateVotes;
    int hits = 1;
    long seenAt, firstSeen;
    float[] appearance;
    float speedX, speedY;
    Spec guess, candidate, manual;
    String number = "", pending = "";

    long checked;

    Track(int id, Box b) {
      this.id = id;
      box = b;
    }

    void see(Spec s, boolean photo) {
      see(s, photo, false);
    }

    void see(Spec s, boolean photo, boolean certain) {
      if (s == null) {
        candidate = null;
        votes = 0;
        if (++unknown >= 3) guess = null;
        return;
      }
      unknown = 0;
      if (candidate == s || candidate != null && candidate.model.equals(s.model)) votes++;
      else {
        candidate = s;
        votes = 1;
      }
      if (photo || votes >= 2 || (guess == null && certain)) guess = s;
    }

    void read(String s, boolean photo) {
      if (s.isEmpty()) return;
      if (s.equals(pending)) plateVotes++;
      else {
        pending = s;
        plateVotes = 1;
      }
      if (photo || plateVotes >= 2) {
        if (!number.isEmpty() && !number.equals(s)) {
          manual = null;
          appearance = null;
          guess = null;
          candidate = null;
          votes = 0;
          checked = 0;
        }
        number = s;
      }
    }
  }

  // Сопоставляем самые убедительные пары первыми, независимо от размера бокса.
  static final class Tracker {
    // Сквозной номер исключает совпадения при повороте экрана во время записи.
    private static final java.util.concurrent.atomic.AtomicInteger serial =
        new java.util.concurrent.atomic.AtomicInteger();
    List<Track> tracks = new ArrayList<>();

    void clear() {
      tracks.clear();
    }

    List<Track> update(List<Box> boxes, long now, boolean photo) {
      float[][] scores = new float[tracks.size()][boxes.size()];
      for (int i = 0; i < tracks.size(); i++) {
        Track old = tracks.get(i);
        float dt = Math.min(180, now - old.seenAt);
        Box predicted = old.box.offset(old.speedX * dt, old.speedY * dt);
        for (int j = 0; j < boxes.size(); j++) {
          Box box = boxes.get(j);
          scores[i][j] = Math.max(old.box.overlap(box), predicted.overlap(box) * .92f);
        }
      }

      Set<Track> matched = new HashSet<>();
      boolean[] used = new boolean[boxes.size()];
      while (true) {
        float best = .24f;
        int trackIndex = -1, boxIndex = -1;
        for (int i = 0; i < tracks.size(); i++) {
          if (matched.contains(tracks.get(i))) continue;
          for (int j = 0; j < boxes.size(); j++) {
            if (!used[j] && scores[i][j] > best) {
              best = scores[i][j];
              trackIndex = i;
              boxIndex = j;
            }
          }
        }
        if (trackIndex < 0) break;
        Track track = tracks.get(trackIndex);
        Box box = boxes.get(boxIndex);
        long dt = Math.max(1, now - track.seenAt);
        track.speedX = .5f * track.speedX + .5f * (box.x() - track.box.x()) / dt;
        track.speedY = .5f * track.speedY + .5f * (box.y() - track.box.y()) / dt;
        track.box = box;
        track.seenAt = now;
        track.hits++;
        track.misses = 0;
        matched.add(track);
        used[boxIndex] = true;
      }

      ArrayList<Track> next = new ArrayList<>();
      ArrayList<Track> visible = new ArrayList<>();
      for (Track old : tracks) {
        if (matched.contains(old)) {
          next.add(old);
          visible.add(old);
        } else if (now - old.seenAt <= 320) {
          old.misses++;
          next.add(old);
          // Короткий пропуск оставляем на экране, дольше помним только для повторного поиска.
          if (old.hits >= 2 && now - old.seenAt <= 165 && old.misses <= 2) visible.add(old);
        }
      }
      for (int j = 0; j < boxes.size(); j++) {
        if (used[j]) continue;
        Track track = new Track(serial.incrementAndGet(), boxes.get(j));
        track.firstSeen = track.seenAt = now;
        next.add(track);
        if (photo) visible.add(track);
      }
      tracks = next;
      visible.sort(Comparator.comparingInt(t -> t.id));
      return visible;
    }
  }

  // Последний класс сети обозначает фон. Считаем вероятность через softmax
  // с вычитанием максимума, чтобы экспонента не переполнилась.
  static int prediction(float[] logits) {
    return prediction(logits, .73);
  }

  static int prediction(float[] logits, double threshold) {
    int best = 0;
    for (int i = 1; i < logits.length; i++) if (logits[i] > logits[best]) best = i;
    if (best == logits.length - 1) return -1;
    double sum = 0;
    for (float logit : logits) sum += Math.exp(logit - logits[best]);
    return 1.0 / sum >= threshold ? best : -1;
  }

  static String searchKey(String value) {
    return java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKD)
        .toLowerCase(Locale.ROOT)
        .replaceAll("[^a-zа-я0-9]", "");
  }

  static float dot(float[] a, float[] b) {
    float s = 0;
    for (int k = 0; k < a.length; k++) s += a[k] * b[k];
    return s;
  }

  static float[] unit(float[] a) {
    float n = (float) Math.sqrt(Math.max(1e-12, dot(a, a)));
    for (int i = 0; i < a.length; i++) a[i] /= n;
    return a;
  }

  // Не показываем модель, если два варианта похожи почти одинаково.
  static Spec compare(float[] vector, List<Spec> specs, List<float[]> examples) {
    return compare(vector, specs, examples, .79f);
  }

  static Spec compare(float[] vector, List<Spec> specs, List<float[]> examples, float threshold) {
    float top = 0, second = 0;
    Spec hit = null;
    for (int i = 0; i < examples.size(); i++) {
      float score = dot(vector, examples.get(i));
      Spec s = specs.get(i);
      if (score > top) {
        if (hit == null || !s.model.equalsIgnoreCase(hit.model)) second = top;
        hit = s;
        top = score;
      } else if (hit == null || !s.model.equalsIgnoreCase(hit.model))
        second = Math.max(second, score);
    }
    return top >= threshold && top - second >= .055f ? hit : null;
  }
}
