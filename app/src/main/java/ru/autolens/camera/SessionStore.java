package ru.autolens.camera;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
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
  private long lastOffer, lastDiagnostic;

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

  synchronized void clearErrorListener(Consumer<String> listener) {
    if (errors == listener) errors = null;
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
    lastOffer = lastDiagnostic = 0;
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

  synchronized void offer(
      Bitmap frame, List<Vision.Result> cars, long duration, boolean ocrFailed, int angle) {
    if (active == null || closed) return;
    Run run = active;
    long now = SystemClock.elapsedRealtime();
    if (now - lastDiagnostic >= 1000) {
      lastDiagnostic = now;
      final int frameWidth = frame.getWidth(), frameHeight = frame.getHeight();
      int[] pixels = new int[cars.size() * 16];
      int count = 0;
      for (Vision.Result car : cars) {
        if (!car.observed || car.box == null) continue;
        Road.Box b = car.box;
        for (int y = 0; y < 4; y++)
          for (int x = 0; x < 4; x++) {
            int px =
                Math.max(
                    0,
                    Math.min(
                        frameWidth - 1,
                        Math.round((b.l + (b.r - b.l) * (x + .5f) / 4) * frameWidth)));
            int py =
                Math.max(
                    0,
                    Math.min(
                        frameHeight - 1,
                        Math.round((b.t + (b.b - b.t) * (y + .5f) / 4) * frameHeight)));
            pixels[count++] = frame.getPixel(px, py);
          }
      }
      final int[] light = Road.lightStats(pixels, count);
      io.execute(
          () -> {
            if (run.failed) return;
            try {
              File diag = new File(directory(run.saved.id), "diagnostics.csv");
              boolean header = !diag.exists();
              try (FileOutputStream out = new FileOutputStream(diag, true)) {
                if (header)
                  out.write(
                      ("версия,устройство,android,время,ширина,высота,анализ_мс,машин,с_моделью,с_номером,ошибка_ocr,поворот_кадра,яркость_кузова,тёмных_процентов,засвет_процентов\n")
                          .getBytes(StandardCharsets.UTF_8));
                int models = 0, plates = 0;
                for (Vision.Result c : cars) {
                  if (c.spec != null) models++;
                  if (!c.plate.isEmpty()) plates++;
                }
                String device =
                    (Build.MANUFACTURER + " " + Build.MODEL).replaceAll("[^A-Za-z0-9 _.-]", "_");
                String row =
                    "0.12.0,"
                        + device
                        + ","
                        + Build.VERSION.SDK_INT
                        + ","
                        + System.currentTimeMillis()
                        + ","
                        + frameWidth
                        + ","
                        + frameHeight
                        + ","
                        + duration
                        + ","
                        + cars.size()
                        + ","
                        + models
                        + ","
                        + plates
                        + ","
                        + ocrFailed
                        + ","
                        + angle
                        + ","
                        + light[0]
                        + ","
                        + light[1]
                        + ","
                        + light[2]
                        + "\n";
                out.write(row.getBytes(StandardCharsets.UTF_8));
              }
            } catch (IOException e) {
              android.util.Log.w("AutoLens", "Не удалось записать диагностику", e);
            }
          });
    }
    offer(frame, cars, false);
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
            if (!run.failed) observe(run, frame, copy, time, now);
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

  private void observe(Run run, Bitmap frame, List<Vision.Result> cars, long time, long elapsed)
      throws IOException, JSONException {
    List<Sample> samples = new ArrayList<>();
    for (Vision.Result car : cars) {
      if (!car.observed || car.box == null || car.box.area() <= 0) continue;
      if (!Road.persistentObservation(elapsed, car.firstSeen, car.confirmed, car.plate)) continue;
      Sample sample = sample(frame, car, run.saved.started);
      if (sample != null) samples.add(sample);
    }
    List<SessionIndex.Observation> observations = new ArrayList<>();
    for (Sample sample : samples) observations.add(sample.observation);
    List<SessionIndex.Entry> entries = run.index.accept(observations, time);
    run.count = run.index.entries.size();
    boolean structureChanged = run.count != run.savedCount || !run.index.merges.isEmpty();
    boolean changed = false;
    for (int i = 0; i < entries.size(); i++) {
      SessionIndex.Entry entry = entries.get(i);
      Sample sample = samples.get(i);
      float quality = sample.observation.quality();
      if (entry.quality == 0 || quality > entry.quality * 1.22f) {
        entry.image = writeImage(run.saved.id, entry.id, sample.thumb);
        entry.quality = quality;
      }
      sample.thumb.recycle();
      changed = true;
    }
    if (changed && (structureChanged || run.lastSave == 0 || time - run.lastSave >= 2500)) {
      save(run);
      run.lastSave = time;
      run.savedCount = run.count;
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
                    - Math.max(0, SystemClock.elapsedRealtime() - car.firstSeen)),
            car.correction),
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

  private String writeImage(String session, int id, Bitmap image) throws IOException {
    java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
    if (!image.compress(Bitmap.CompressFormat.JPEG, 85, data)) throw new IOException("Ошибка JPEG");
    return SessionFiles.writeNew(directory(session), id, data.toByteArray());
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
      car.put("image", e.imageName());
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
    SessionFiles.writeIndex(directory(s.id), json.toString().getBytes(StandardCharsets.UTF_8));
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
      e.image = SessionFiles.choose(e.id, car.optString("image", ""));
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
            main.post(() -> done.accept(latest));
          } catch (Exception e) {
            error("Не удалось объединить карточки");
            main.post(() -> done.accept(saved));
          }
        });
  }

  synchronized void correct(
      Saved session, int id, Road.Spec spec, String plate, Consumer<Boolean> done) {
    if (closed) {
      done.accept(false);
      return;
    }
    io.execute(
        () -> {
          try {
            Saved latest = read(directory(session.id));
            SessionIndex.Entry match = null;
            for (SessionIndex.Entry item : latest.entries) if (item.id == id) match = item;
            if (match == null) throw new IOException("Карточка не найдена");
            match.model = spec.model;
            match.hp = spec.hp;
            match.drive = spec.drive;
            match.plate = plate;
            match.confirmed = true;
            writeIndex(latest, latest.entries);
            main.post(() -> done.accept(true));
          } catch (Exception e) {
            android.util.Log.w("AutoLens", "Ошибка сохранения исправления", e);
            main.post(() -> done.accept(false));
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
                    new File(directory(session.id), entry.imageName()).getAbsolutePath());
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
              if (file.isFile()
                  && (SessionFiles.validImage(file.getName())
                      || file.getName()
                          .matches(
                              "index\\.(json|tmp)|[0-9]+(?:_[0-9a-f]{32}\\.jpg)?\\.tmp|diagnostics\\.csv")))
                Files.delete(file.toPath());
            }
            Files.delete(dir.toPath());
          } catch (Exception e) {
            error("Не удалось удалить сессию.");
          }
          main.post(done);
        });
  }

  synchronized void export(Uri uri, ContentResolver resolver, Consumer<Boolean> done) {
    if (closed || active != null) {
      done.accept(false);
      return;
    }
    io.execute(
        () -> {
          boolean ok = false;
          try (java.io.OutputStream stream = resolver.openOutputStream(uri, "w")) {
            if (stream == null) throw new IOException("Файл недоступен");
            try (ZipOutputStream zip = new ZipOutputStream(stream)) {
              File[] dirs = root.listFiles();
              if (dirs != null)
                for (File dir : dirs) {
                  if (!dir.isDirectory()) continue;
                  try {
                    directory(dir.getName());
                  } catch (IllegalArgumentException e) {
                    continue;
                  }
                  Saved saved;
                  try {
                    saved = read(dir);
                  } catch (IOException | JSONException | IllegalArgumentException e) {
                    android.util.Log.w("AutoLens", "Не удалось прочитать сессию для экспорта", e);
                    throw new IOException("Повреждённая сессия", e);
                  }
                  ArrayList<File> files = new ArrayList<>();
                  files.add(new File(dir, "index.json"));
                  File diagnostic = new File(dir, "diagnostics.csv");
                  if (diagnostic.isFile()) files.add(diagnostic);
                  for (SessionIndex.Entry entry : saved.entries) {
                    File image = new File(dir, entry.imageName());
                    if (!image.isFile()) throw new IOException("Отсутствует фото в сессии");
                    files.add(image);
                  }
                  for (File f : files) {
                    zip.putNextEntry(new ZipEntry(dir.getName() + "/" + f.getName()));
                    try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                      byte[] buffer = new byte[32768];
                      int n;
                      while ((n = in.read(buffer)) != -1) zip.write(buffer, 0, n);
                    }
                    zip.closeEntry();
                  }
                  // Копии под прежними именами сохраняют совместимость старых анализаторов.
                  java.util.Set<String> used = new java.util.HashSet<>();
                  for (File f : files) used.add(f.getName());
                  for (SessionIndex.Entry entry : saved.entries) {
                    String legacy = entry.id + ".jpg";
                    if (!used.add(legacy)) continue;
                    zip.putNextEntry(new ZipEntry(dir.getName() + "/" + legacy));
                    try (java.io.InputStream in =
                        new java.io.FileInputStream(new File(dir, entry.imageName()))) {
                      byte[] buffer = new byte[32768];
                      int n;
                      while ((n = in.read(buffer)) != -1) zip.write(buffer, 0, n);
                    }
                    zip.closeEntry();
                  }
                }
            }
            ok = true;
          } catch (Exception e) {
            android.util.Log.w("AutoLens", "Ошибка экспорта", e);
          }
          boolean result = ok;
          main.post(() -> done.accept(result));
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
