package ru.autolens.camera;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// Все операции с файлами и изображениями выполняются в одной фоновой очереди.
final class SessionStore {
  private final File root;
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private Consumer<String> errors;
  private Run active;
  private boolean closed;
  private int pending;
  private long lastOffer;

  private static final class Run {
    final Saved saved = new Saved(UUID.randomUUID().toString(), System.currentTimeMillis());
    final SessionIndex index = new SessionIndex();
    long lastSave;
    int savedCount;
    boolean failed;
    volatile int count;
  }

  static final class Saved {
    final String id;
    final long started;
    long ended;
    final List<SessionIndex.Entry> entries = new ArrayList<>();

    Saved(String id, long started) {
      this.id = id;
      this.started = started;
    }
  }

  SessionStore(Context context) {
    root = new File(context.getApplicationContext().getFilesDir(), "sessions");
  }

  synchronized void setErrorListener(Consumer<String> listener) {
    errors = listener;
  }

  private void error(String text) {
    main.post(
        () -> {
          Consumer<String> listener;
          synchronized (SessionStore.this) {
            listener = errors;
          }
          if (listener != null) listener.accept(text);
        });
  }

  private void fail(Run run, Exception cause) {
    run.failed = true;
    synchronized (this) {
      if (active == run) active = null;
    }
    android.util.Log.w("AutoLens", "Ошибка сохранения сессии", cause);
    error("Не удалось сохранить сессию. Проверьте свободное место.");
  }

  synchronized void start() {
    if (closed || active != null) return;
    Run run = new Run();
    active = run;
    lastOffer = 0;
    io.execute(
        () -> {
          try {
            ensureDirectory(directory(run.saved.id));
            save(run);
          } catch (Exception e) {
            fail(run, e);
          }
        });
  }

  synchronized boolean isRecording() {
    return active != null;
  }

  synchronized int count() {
    return active == null ? 0 : active.count;
  }

  synchronized void stop() {
    if (active == null || closed) return;
    Run run = active;
    active = null;
    long ended = System.currentTimeMillis();
    io.execute(
        () -> {
          if (run.failed) return;
          run.saved.ended = ended;
          try {
            save(run);
          } catch (Exception e) {
            fail(run, e);
          }
        });
  }

  // Передавайте кадр и список одного прохода анализа. Кадр нельзя recycle() до обработки.
  synchronized void offer(Bitmap frame, List<Vision.Result> cars) {
    offer(frame, cars, false);
  }

  synchronized void offer(Bitmap frame, List<Vision.Result> cars, boolean force) {
    long now = SystemClock.elapsedRealtime();
    if (closed
        || active == null
        || frame == null
        || (!force && (pending > 0 || now - lastOffer < 250))) return;
    if (cars.isEmpty()) return;
    Run run = active;
    long time = System.currentTimeMillis();
    List<Vision.Result> copy = new ArrayList<>(cars);
    pending++;
    lastOffer = now;
    io.execute(
        () -> {
          try {
            if (!run.failed) observe(run, frame, copy, time);
          } catch (Exception e) {
            fail(run, e);
          } finally {
            synchronized (SessionStore.this) {
              pending--;
            }
          }
        });
  }

  private record Sample(SessionIndex.Observation observation, Bitmap thumb) {}

  private void observe(Run run, Bitmap frame, List<Vision.Result> cars, long time)
      throws IOException, JSONException {
    List<Sample> samples = new ArrayList<>();
    for (Vision.Result car : cars) {
      if (!car.observed || car.box == null || car.box.area() <= 0) continue;
      Sample sample = sample(frame, car, run.saved.started);
      if (sample != null) samples.add(sample);
    }
    List<SessionIndex.Observation> observations = new ArrayList<>();
    for (Sample sample : samples) observations.add(sample.observation);
    List<SessionIndex.Entry> entries = run.index.accept(observations, time);
    run.count = run.index.entries.size();
    boolean structureChanged = run.count != run.savedCount || !run.index.merges.isEmpty();
    // Старые файлы должны оставаться пригодными до замены индекса на диске.
    for (SessionIndex.Merge merge : run.index.merges) {
      File dir = directory(run.saved.id);
      File removed = new File(dir, merge.remove() + ".jpg");
      if (merge.useRemovedImage()) {
        File tmp = new File(dir, merge.keep() + ".tmp");
        Files.copy(removed.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
        replace(tmp, new File(dir, merge.keep() + ".jpg"));
      }
    }
    boolean changed = false;
    for (int i = 0; i < entries.size(); i++) {
      SessionIndex.Entry entry = entries.get(i);
      Sample sample = samples.get(i);
      float quality = sample.observation.quality();
      if (entry.quality == 0 || quality > entry.quality * 1.22f) {
        writeImage(run.saved.id, entry.id, sample.thumb);
        entry.quality = quality;
      }
      sample.thumb.recycle();
      changed = true;
    }
    if (changed && (structureChanged || run.lastSave == 0 || time - run.lastSave >= 2500)) {
      save(run);
      run.lastSave = time;
      run.savedCount = run.count;
      for (SessionIndex.Merge merge : run.index.merges) {
        try {
          Files.deleteIfExists(new File(directory(run.saved.id), merge.remove() + ".jpg").toPath());
        } catch (IOException e) {
          android.util.Log.w("AutoLens", "Осталась лишняя миниатюра", e);
        }
      }
    }
  }

  private Sample sample(Bitmap frame, Vision.Result car, long started) {
    int w = frame.getWidth(), h = frame.getHeight();
    Road.Box b = car.box;
    int l = Math.max(0, Math.min(w, Math.round(b.l * w)));
    int t = Math.max(0, Math.min(h, Math.round(b.t * h)));
    int r = Math.max(0, Math.min(w, Math.round(b.r * w)));
    int bottom = Math.max(0, Math.min(h, Math.round(b.b * h)));
    if (r - l < 4 || bottom - t < 4) return null;
    float scale = Math.min(1f, 320f / Math.max(r - l, bottom - t));
    int tw = Math.max(1, Math.round((r - l) * scale));
    int th = Math.max(1, Math.round((bottom - t) * scale));
    Bitmap thumb = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
    new Canvas(thumb)
        .drawBitmap(
            frame,
            new Rect(l, t, r, bottom),
            new Rect(0, 0, tw, th),
            new Paint(Paint.FILTER_BITMAP_FLAG));
    Bitmap small = Bitmap.createScaledBitmap(thumb, 16, 16, true);
    int[] pixels = new int[256];
    small.getPixels(pixels, 0, 16, 0, 0, 16, 16);
    if (small != thumb) small.recycle();
    int[] red = new int[144], green = new int[144], blue = new int[144];
    int count = 0;
    for (int y = 5; y < 13; y++) {
      for (int x = 2; x < 14; x++) {
        int p = pixels[y * 16 + x];
        red[count] = Color.red(p);
        green[count] = Color.green(p);
        blue[count] = Color.blue(p);
        count++;
      }
    }
    java.util.Arrays.sort(red, 0, count);
    java.util.Arrays.sort(green, 0, count);
    java.util.Arrays.sort(blue, 0, count);
    int color = Color.rgb(red[count / 2], green[count / 2], blue[count / 2]);
    long hash = 0;
    float sharpness = 0;
    for (int y = 0; y < 16; y++) {
      for (int x = 0; x < 15; x++) {
        int a = luminance(pixels[y * 16 + x]);
        int c = luminance(pixels[y * 16 + x + 1]);
        sharpness += Math.abs(a - c);
        if (x == 7) hash |= (long) (a > c ? 1 : 0) << (y * 4);
        if (x == 3) hash |= (long) (a > c ? 1 : 0) << (y * 4 + 1);
        if (x == 11) hash |= (long) (a > c ? 1 : 0) << (y * 4 + 2);
        if (x == 5) hash |= (long) (a > c ? 1 : 0) << (y * 4 + 3);
      }
    }
    float quality =
        Math.max(
            1f,
            Math.min(640, r - l)
                * Math.min(480, bottom - t)
                * (1f + Math.min(1f, sharpness / 5000f)));
    Road.Spec spec = car.spec;
    return new Sample(
        new SessionIndex.Observation(
            car.id,
            b,
            spec == null ? "" : spec.model,
            spec == null ? "" : spec.hp,
            spec == null ? "" : spec.drive,
            car.plate == null ? "" : car.plate,
            car.confirmed,
            color,
            hash,
            quality,
            car.features,
            Math.max(
                started,
                System.currentTimeMillis()
                    - Math.max(0, SystemClock.elapsedRealtime() - car.firstSeen))),
        thumb);
  }

  private static int luminance(int p) {
    return (Color.red(p) * 3 + Color.green(p) * 6 + Color.blue(p)) / 10;
  }

  static String colorName(int color) {
    float[] hsv = new float[3];
    Color.colorToHSV(color, hsv);
    if (hsv[2] < .20f) return "чёрный";
    if (hsv[1] < .15f) {
      if (hsv[2] > .82f) return "белый";
      if (hsv[2] < .37f) return "тёмно-серый";
      return "серый";
    }
    float h = hsv[0];
    if (h < 18 || h >= 345) return "красный";
    if (h < 45) return hsv[2] < .60f ? "коричневый" : "оранжевый";
    if (h < 70) return "жёлтый";
    if (h < 165) return "зелёный";
    if (h < 200) return "бирюзовый";
    if (h < 260) return "синий";
    return "фиолетовый";
  }

  private File directory(String id) {
    // ID читается из имени каталога и всегда имеет формат UUID.
    if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("ID");
    return new File(root, id);
  }

  private static void ensureDirectory(File dir) throws IOException {
    if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
      throw new IOException("Не удалось создать каталог");
  }

  private static void replace(File temp, File dest) throws IOException {
    try {
      Files.move(
          temp.toPath(),
          dest.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } catch (AtomicMoveNotSupportedException e) {
      Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
  }

  private void writeImage(String session, int id, Bitmap image) throws IOException {
    File dir = directory(session);
    File temp = new File(dir, id + ".tmp");
    try (FileOutputStream stream = new FileOutputStream(temp)) {
      if (!image.compress(Bitmap.CompressFormat.JPEG, 85, stream))
        throw new IOException("Ошибка JPEG");
    }
    replace(temp, new File(dir, id + ".jpg"));
  }

  private void save(Run run) throws IOException, JSONException {
    writeIndex(run.saved, run.index.entries);
  }

  private void writeIndex(Saved s, List<SessionIndex.Entry> entries)
      throws IOException, JSONException {
    JSONObject json = new JSONObject();
    json.put("id", s.id);
    json.put("started", s.started);
    json.put("ended", s.ended);
    JSONArray cars = new JSONArray();
    for (SessionIndex.Entry e : entries) {
      JSONObject car = new JSONObject();
      car.put("id", e.id);
      car.put("first", e.first);
      car.put("last", e.last);
      car.put("model", e.model);
      car.put("hp", e.hp);
      car.put("drive", e.drive);
      car.put("plate", e.plate);
      car.put("confirmed", e.confirmed);
      car.put("color", e.color);
      cars.put(car);
    }
    json.put("cars", cars);
    File dir = directory(s.id), temp = new File(dir, "index.tmp");
    Files.write(temp.toPath(), json.toString().getBytes(StandardCharsets.UTF_8));
    replace(temp, new File(dir, "index.json"));
  }

  private Saved read(File dir) throws IOException, JSONException {
    JSONObject json =
        new JSONObject(
            new String(
                Files.readAllBytes(new File(dir, "index.json").toPath()), StandardCharsets.UTF_8));
    Saved s = new Saved(dir.getName(), json.getLong("started"));
    s.ended = json.optLong("ended");
    JSONArray cars = json.getJSONArray("cars");
    for (int i = 0; i < cars.length(); i++) {
      JSONObject car = cars.getJSONObject(i);
      SessionIndex.Entry e = new SessionIndex.Entry(car.getInt("id"), car.getLong("first"));
      e.last = car.optLong("last", e.first);
      e.model = car.optString("model");
      e.hp = car.optString("hp");
      e.drive = car.optString("drive");
      e.plate = car.optString("plate");
      e.confirmed = car.optBoolean("confirmed");
      e.color = car.optInt("color", Color.GRAY);
      s.entries.add(e);
    }
    return s;
  }

  synchronized void list(Consumer<List<Saved>> callback) {
    if (closed) return;
    String current = active == null ? "" : active.saved.id;
    io.execute(
        () -> {
          List<Saved> out = new ArrayList<>();
          File[] dirs = root.listFiles();
          if (dirs != null) {
            for (File dir : dirs) {
              if (!dir.isDirectory() || dir.getName().equals(current)) continue;
              try {
                directory(dir.getName());
                out.add(read(dir));
              } catch (Exception e) {
                android.util.Log.w("AutoLens", "Не удалось прочитать сессию", e);
              }
            }
          }
          out.sort(Comparator.comparingLong((Saved s) -> s.started).reversed());
          main.post(() -> callback.accept(Collections.unmodifiableList(out)));
        });
  }

  synchronized void combine(Saved saved, int first, int duplicate, Consumer<Saved> done) {
    if (closed || active != null && active.saved.id.equals(saved.id)) return;
    io.execute(
        () -> {
          try {
            File dir = directory(saved.id);
            Saved latest = read(dir);
            if (!SessionIndex.combine(latest.entries, first, duplicate))
              throw new IOException("Карточки изменились");
            writeIndex(latest, latest.entries);
            // Старую миниатюру удаляем лишь после успешного сохранения индекса.
            try {
              Files.deleteIfExists(new File(dir, duplicate + ".jpg").toPath());
            } catch (IOException e) {
              android.util.Log.w("AutoLens", "Осталась лишняя миниатюра", e);
            }
            main.post(() -> done.accept(latest));
          } catch (Exception e) {
            error("Не удалось объединить карточки");
            main.post(() -> done.accept(saved));
          }
        });
  }

  synchronized void thumbnail(Saved session, SessionIndex.Entry entry, Consumer<Bitmap> callback) {
    if (closed) return;
    io.execute(
        () -> {
          Bitmap result = null;
          try {
            result =
                BitmapFactory.decodeFile(
                    new File(directory(session.id), entry.id + ".jpg").getAbsolutePath());
          } catch (Exception ignored) {
          }
          Bitmap bitmap = result;
          main.post(() -> callback.accept(bitmap));
        });
  }

  // Вызывать только после подтверждения удаления в интерфейсе.
  synchronized void delete(Saved session, Runnable done) {
    if (closed || active != null && active.saved.id.equals(session.id)) return;
    io.execute(
        () -> {
          try {
            File dir = directory(session.id);
            File[] files = dir.listFiles();
            if (files == null) throw new IOException("Каталог недоступен");
            for (File file : files) {
              if (file.isFile() && file.getName().matches("index\\.(json|tmp)|[0-9]+\\.(jpg|tmp)"))
                Files.delete(file.toPath());
            }
            Files.delete(dir.toPath());
          } catch (Exception e) {
            error("Не удалось удалить сессию.");
          }
          main.post(done);
        });
  }

  synchronized void close() {
    if (closed) return;
    stop();
    closed = true;
    errors = null;
    io.shutdown();
  }
}
