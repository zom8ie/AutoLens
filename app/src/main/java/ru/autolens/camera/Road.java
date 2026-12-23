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

  // ML Kit иногда разделяет основной номер и регион на соседние строки.
  static String joinedPlate(String left, String right) {
    if (left.contains("?") || right.contains("?")) return "";
    String main = left.toUpperCase(Locale.ROOT).replaceAll("[^A-ZА-Я0-9]", "");
    String region = right.toUpperCase(Locale.ROOT).replaceAll("[^A-ZА-Я0-9]", "");
    if (main.length() != 6 || !region.matches("[0-9]{2,3}(RUS|РУС)?")) return "";
    if (region.endsWith("РУС")) region = region.substring(0, region.length() - 3);
    return plate(main + region);
  }

  static boolean touchesTileEdge(Box b, boolean left, boolean top, boolean right, boolean bottom) {
    return (left && b.l < .015f)
        || (top && b.t < .015f)
        || (right && b.r > .985f)
        || (bottom && b.b > .985f);
  }

  // Кратковременные рамки не создают новую карточку, пока не закрепились.
  static boolean persistentObservation(long now, long firstSeen, boolean confirmed, String plate) {
    return confirmed
        || (plate != null && !plate.isEmpty())
        || (firstSeen > 0 && now >= firstSeen && now - firstSeen >= 250);
  }

  // Размер считается в пикселях исходного кадра после цифрового увеличения.
  static boolean readableVehicle(Box b, int width, int height) {
    int w = Math.round(b.r * width) - Math.round(b.l * width);
    int h = Math.round(b.b * height) - Math.round(b.t * height);
    return w >= 96 && h >= 48;
  }

  // Для предположения о модели нужно больше деталей, чем для рамки.
  static boolean classifiableVehicle(Box b, int width, int height) {
    int w = Math.round(b.r * width) - Math.round(b.l * width);
    int h = Math.round(b.b * height) - Math.round(b.t * height);
    return w >= 128 && h >= 64;
  }

  // Приблизительная яркость с выбранных точек кузова, не фотография и не координаты.
  static int[] lightStats(int[] pixels, int count) {
    if (count <= 0) return new int[] {-1, -1, -1};
    long sum = 0;
    int dark = 0, bright = 0;
    for (int i = 0; i < count; i++) {
      int p = pixels[i], l = ((p >> 16 & 255) * 3 + (p >> 8 & 255) * 6 + (p & 255)) / 10;
      sum += l;
      if (l < 32) dark++;
      if (l > 245) bright++;
    }
    return new int[] {(int) (sum / count), dark * 100 / count, bright * 100 / count};
  }

  static int ocrCoordinate(int position, int offset, int size, int inputSize) {
    if (inputSize <= 0) throw new IllegalArgumentException("Размер изображения");
    return Math.round(offset + position * (size / (float) inputSize));
  }

  static long ocrOrder(boolean candidate, long lastSeen) {
    return candidate ? lastSeen - Long.MAX_VALUE / 2 : lastSeen;
  }

  // Результат OCR относится к старому кадру: не присваиваем его сместившейся рамке.
  static boolean ocrSameObservation(Box captured, Box current, int misses) {
    if (misses != 0 || captured.area() <= 0 || current.area() <= 0) return false;
    float dx = Math.abs(captured.x() - current.x()) / (captured.r - captured.l);
    float dy = Math.abs(captured.y() - current.y()) / (captured.b - captured.t);
    return captured.overlap(current) >= .65f && dx <= .12f && dy <= .12f;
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

  static final class Detection {
    final Box box;
    final float confidence;

    Detection(Box box, float confidence) {
      this.box = box;
      this.confidence = confidence;
    }
  }

  // Не подавляем соседние машины только из-за частичного перекрытия.
  static boolean duplicateBox(Box a, Box b) {
    if (a.area() <= 0 || b.area() <= 0) return false;
    if (a.overlap(b) >= .45f) return true;
    float intersect =
        Math.max(0, Math.min(a.r, b.r) - Math.max(a.l, b.l))
            * Math.max(0, Math.min(a.b, b.b) - Math.max(a.t, b.t));
    float smaller = Math.min(a.area(), b.area()), larger = Math.max(a.area(), b.area());
    float dx = Math.abs(a.x() - b.x()) / Math.max(a.r - a.l, b.r - b.l);
    float dy = Math.abs(a.y() - b.y()) / Math.max(a.b - a.t, b.b - b.t);
    return intersect / smaller >= .90f && smaller / larger >= .55f && dx < .18f && dy < .18f;
  }

  static List<Box> distinctDetections(List<Detection> detections, int limit) {
    ArrayList<Detection> sorted = new ArrayList<>(detections);
    sorted.sort((a, b) -> Float.compare(b.confidence, a.confidence));
    ArrayList<Box> accepted = new ArrayList<>();
    for (Detection d : sorted) {
      boolean duplicate = false;
      for (Box old : accepted)
        if (duplicateBox(old, d.box)) {
          duplicate = true;
          break;
        }
      if (!duplicate) accepted.add(d.box);
    }
    accepted.sort((a, b) -> Float.compare(b.area(), a.area()));
    return new ArrayList<>(accepted.subList(0, Math.min(limit, accepted.size())));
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

    // Находим совместное назначение рамок с максимальной суммой совпадений.
    // Дополнительные пустые столбцы позволяют оставить трек без пары.
    static int[] assignment(float[][] scores, int count) {
      int n = scores.length, m = count + n;
      int[] result = new int[n];
      Arrays.fill(result, -1);
      if (n == 0 || count == 0) return result;
      double[] u = new double[n + 1], v = new double[m + 1];
      int[] p = new int[m + 1], way = new int[m + 1];
      for (int row = 1; row <= n; row++) {
        p[0] = row;
        int j0 = 0;
        double[] min = new double[m + 1];
        Arrays.fill(min, Double.POSITIVE_INFINITY);
        boolean[] used = new boolean[m + 1];
        do {
          used[j0] = true;
          int i0 = p[j0], j1 = 0;
          double delta = Double.POSITIVE_INFINITY;
          for (int j = 1; j <= m; j++)
            if (!used[j]) {
              float score = j <= count ? scores[i0 - 1][j - 1] : 0;
              double cost = score > .24f ? -score : 0;
              double current = cost - u[i0] - v[j];
              if (current < min[j]) {
                min[j] = current;
                way[j] = j0;
              }
              if (min[j] < delta) {
                delta = min[j];
                j1 = j;
              }
            }
          for (int j = 0; j <= m; j++) {
            if (used[j]) {
              u[p[j]] += delta;
              v[j] -= delta;
            } else min[j] -= delta;
          }
          j0 = j1;
        } while (p[j0] != 0);
        do {
          int j1 = way[j0];
          p[j0] = p[j1];
          j0 = j1;
        } while (j0 != 0);
      }
      for (int j = 1; j <= count; j++)
        if (p[j] > 0 && scores[p[j] - 1][j - 1] > .24f) result[p[j] - 1] = j - 1;
      return result;
    }

    List<Track> update(List<Box> boxes, long now, boolean photo) {
      float[][] scores = new float[tracks.size()][boxes.size()];
      for (int i = 0; i < tracks.size(); i++) {
        Track old = tracks.get(i);
        // После пропуска геометрия одна не доказывает, что в рамке та же машина.
        if (old.misses > 0) continue;
        float dt = Math.min(180, now - old.seenAt);
        Box predicted = old.box.offset(old.speedX * dt, old.speedY * dt);
        for (int j = 0; j < boxes.size(); j++) {
          Box box = boxes.get(j);
          float dx = Math.abs(old.box.x() - box.x()) / Math.max(old.box.r - old.box.l, box.r - box.l);
          float dy = Math.abs(old.box.y() - box.y()) / Math.max(old.box.b - old.box.t, box.b - box.t);
          // При резком скачке безопаснее создать новую рамку, чем перенести чужой номер.
          if (dx <= .30f && dy <= .30f)
            scores[i][j] = Math.max(old.box.overlap(box), predicted.overlap(box) * .92f);
        }
      }

      Set<Track> matched = new HashSet<>();
      boolean[] used = new boolean[boxes.size()];
      int[] pairs = assignment(scores, boxes.size());
      for (int i = 0; i < pairs.length; i++) {
        int j = pairs[i];
        if (j < 0) continue;
        Track track = tracks.get(i);
        Box box = boxes.get(j);
        long dt = Math.max(1, now - track.seenAt);
        track.speedX = .5f * track.speedX + .5f * (box.x() - track.box.x()) / dt;
        track.speedY = .5f * track.speedY + .5f * (box.y() - track.box.y()) / dt;
        track.box = box;
        track.seenAt = now;
        track.hits++;
        track.misses = 0;
        matched.add(track);
        used[j] = true;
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
          // Рамку не показываем без обнаружения, но коротко помним для повторного поиска.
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
