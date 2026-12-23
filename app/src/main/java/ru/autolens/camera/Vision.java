package ru.autolens.camera;

import static ru.autolens.camera.Road.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.graphics.*;
import android.os.SystemClock;
import android.util.Base64;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.tensorflow.lite.Interpreter;

final class Vision implements AutoCloseable {
  private final Interpreter detector, appearance;
  private final TextRecognizer reader;
  final List<Spec> catalog = new ArrayList<>(), labels = new ArrayList<>();
  final List<float[]> examples = new ArrayList<>();
  private final List<Spec> generations = new ArrayList<>();
  private final List<Spec> russian = new ArrayList<>();
  private final float[][] trainedFeatures = new float[1][1280];
  private final float[][] trainedWeights, distantWeights;
  private volatile int preferredTrack = -1;
  private final List<Spec> personal = new ArrayList<>();
  private final List<float[]> samples = new ArrayList<>();
  private final SharedPreferences memory;
  volatile int sampleCount;
  private final Interpreter wide;
  private final Bitmap square = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888);
  private final int[] colors = new int[384 * 384];
  private final ByteBuffer normalized = buffer(384 * 384 * 3 * 4);
  private final float[][] logits = new float[1][897];
  private final ExecutorService classifier = Executors.newSingleThreadExecutor();
  private Future<Prediction> inFlight;
  private long predictionStarted;
  private Task<Text> pendingText;
  private List<Result> textTargets = Collections.emptyList();
  private long textStarted;
  private int textWidth, textHeight;
  private Rect textRegion;
  private int textInputWidth, textInputHeight;
  private final Map<Integer, Long> textChecked = new HashMap<>();
  private boolean readFullFrame = true;
  private Track target;
  private Box targetBox;
  private String targetNumber;
  final Tracker tracker = new Tracker();
  private final Bitmap small = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888);
  private final Bitmap patch = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888);
  private final Paint resample = new Paint(Paint.FILTER_BITMAP_FLAG);
  private final int[] pixels = new int[320 * 320];
  private final int[] appearancePixels = new int[224 * 224];
  private final Paint appearancePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
  private final ByteBuffer input = buffer(320 * 320 * 3), rgb = buffer(224 * 224 * 3 * 4);
  private final float[][][] boxes = new float[1][25][4];
  private final float[][] classes = new float[1][25],
      conf = new float[1][25],
      embedding = new float[1][1024];
  private final float[] count = new float[1];
  private long lastRead, previous;
  volatile boolean ocrFailed;

  private static ByteBuffer buffer(int n) {
    return ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder());
  }

  private byte[] load(Context c, String path) throws IOException {
    try (InputStream s = c.getAssets().open(path);
        ByteArrayOutputStream o = new ByteArrayOutputStream()) {
      byte[] buf = new byte[32768];
      int n;
      while ((n = s.read(buf)) != -1) o.write(buf, 0, n);
      return o.toByteArray();
    }
  }

  private Interpreter model(Context c, String path) throws IOException {
    // Читаем несжатую модель прямо из APK без второй копии в памяти.
    try (AssetFileDescriptor fd = c.getAssets().openFd(path);
        FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
      MappedByteBuffer b =
          in.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getLength());
      return new Interpreter(b, new Interpreter.Options().setNumThreads(2));
    }
  }

  private void readCatalog(Context context, String file, List<Spec> list) throws Exception {
    JSONArray rows = new JSONArray(new String(load(context, file), StandardCharsets.UTF_8));
    for (int i = 0; i < rows.length(); i++) {
      JSONArray row = rows.getJSONArray(i);
      list.add(new Spec(row.getString(0), row.getString(1), row.getString(2)));
    }
  }

  Vision(Context context) throws Exception {
    detector = model(context, "vehicles.tflite");
    appearance = model(context, "appearance.tflite");
    wide = model(context, "car_classifier.tflite");
    readCatalog(context, "catalog.json", catalog);
    readCatalog(context, "recognition.json", generations);
    if (generations.size() != 896 || wide.getOutputTensor(0).shape()[1] != 897)
      throw new IOException("Несовместимый список моделей");
    readCatalog(context, "russia.json", russian);
    if (russian.isEmpty() || wide.getOutputTensor(1).shape()[1] != trainedFeatures[0].length)
      throw new IOException("Несовместимая модель");
    trainedWeights = readWeights(context, "russia.bin");
    distantWeights = readWeights(context, "russia_distant.bin");
    memory = context.getSharedPreferences("examples_v1", Context.MODE_PRIVATE);
    restoreExamples();
    byte[] data = load(context, "examples.dat");
    for (int i = 0; i < data.length; i += 1025) {
      labels.add(catalog.get(data[i] & 255));
      float[] vec = new float[1024];
      for (int j = 0; j < 1024; j++) vec[j] = data[i + 1 + j];
      examples.add(unit(vec));
    }
    Set<String> names = new HashSet<>();
    List<Spec> options = new ArrayList<>();
    readCatalog(context, "reference.json", options);
    for (Spec spec : catalog) names.add(spec.key);
    for (Spec spec : generations) if (names.add(spec.key)) catalog.add(spec);
    for (Spec spec : russian)
      if (!spec.model.equals("__other__") && names.add(spec.key)) catalog.add(spec);
    for (Spec spec : options) if (names.add(spec.key)) catalog.add(spec);
    catalog.sort(Comparator.comparing(s -> s.model, String.CASE_INSENSITIVE_ORDER));
    reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
  }

  private float[][] readWeights(Context context, String file) throws IOException {
    int features = trainedFeatures[0].length;
    float[][] weights = new float[russian.size()][features];
    byte[] data = load(context, file);
    if (data.length != russian.size() * features * Float.BYTES)
      throw new IOException("Неверные веса модели");
    ByteBuffer input = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    for (float[] row : weights) for (int j = 0; j < row.length; j++) row[j] = input.getFloat();
    return weights;
  }

  int trainedCount() {
    return russian.size() - 1;
  }

  void prefer(int trackId) {
    preferredTrack = trackId;
  }

  // Подгоняем кадр или его часть под вход сети. Возвращаем рамки в координатах всего кадра.
  private void detectRegion(Bitmap im, Rect region, List<Detection> found) {
    int w = region.width(), h = region.height();
    float ratio = Math.min(1.38f, Math.max(1 / 1.38f, w / (float) h));
    float dx = 160 * (1 - Math.min(1, w / (h * ratio))),
        dy = 160 * (1 - Math.min(1, h * ratio / w));
    Canvas c = new Canvas(small);
    c.drawColor(0xff7f7f7f);
    c.drawBitmap(im, region, new RectF(dx, dy, 320 - dx, 320 - dy), resample);
    small.getPixels(pixels, 0, 320, 0, 0, 320, 320);
    input.rewind();
    for (int p : pixels) input.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p);
    input.rewind();
    Map<Integer, Object> output = new HashMap<>();
    output.put(0, boxes);
    output.put(1, classes);
    output.put(2, conf);
    output.put(3, count);
    detector.runForMultipleInputsOutputs(new Object[] {input}, output);
    for (int i = 0; i < Math.min(25, (int) count[0]); i++) {
      int id = (int) classes[0][i];
      if ((id != 2 && id != 7) || conf[0][i] < .34f) continue;
      float[] b = boxes[0][i];
      Box rect =
          new Box(
              Math.max(0, (b[1] * 320 - dx) / (320 - 2 * dx)),
              Math.max(0, (b[0] * 320 - dy) / (320 - 2 * dy)),
              Math.min(1, (b[3] * 320 - dx) / (320 - 2 * dx)),
              Math.min(1, (b[2] * 320 - dy) / (320 - 2 * dy)));
      if (touchesTileEdge(
          rect,
          region.left > 0,
          region.top > 0,
          region.right < im.getWidth(),
          region.bottom < im.getHeight())) continue;
      rect =
          new Box(
              (region.left + rect.l * w) / im.getWidth(),
              (region.top + rect.t * h) / im.getHeight(),
              (region.left + rect.r * w) / im.getWidth(),
              (region.top + rect.b * h) / im.getHeight());
      if (rect.r - rect.l < .055f
          || rect.b - rect.t < .032f
          || rect.area() < .0035f
          || dashboard(rect)
          || !readableVehicle(rect, im.getWidth(), im.getHeight())) continue;
      found.add(new Detection(rect, conf[0][i]));
    }
  }

  private boolean lowerRegion;
  private int regionFrame;

  private List<Box> detect(Bitmap image, boolean photo) {
    int w = image.getWidth(), h = image.getHeight();
    ArrayList<Detection> found = new ArrayList<>();
    detectRegion(image, new Rect(0, 0, w, h), found);
    if (photo || distinctDetections(found, 12).size() <= 2 || ++regionFrame % 3 == 0) {
      if (h >= w) {
        int height = Math.round(h * .66f);
        if (photo || !lowerRegion) detectRegion(image, new Rect(0, 0, w, height), found);
        if (photo || lowerRegion) detectRegion(image, new Rect(0, h - height, w, h), found);
      } else {
        int width = Math.round(w * .66f);
        if (photo || !lowerRegion) detectRegion(image, new Rect(0, 0, width, h), found);
        if (photo || lowerRegion) detectRegion(image, new Rect(w - width, 0, w, h), found);
      }
      lowerRegion = !lowerRegion;
    }
    return distinctDetections(found, 12);
  }

  // Из каждой машины получаем 1024 числа, описывающих внешний вид.
  // Сам снимок для поиска по образцам хранить не требуется.
  private synchronized float[] extract(Bitmap im, Box b) {
    int w = im.getWidth(), h = im.getHeight();
    Rect src =
        new Rect(
            Math.round(b.l * w), Math.round(b.t * h), Math.round(b.r * w), Math.round(b.b * h));
    new Canvas(patch).drawBitmap(im, src, new Rect(0, 0, 224, 224), appearancePaint);
    patch.getPixels(appearancePixels, 0, 224, 0, 0, 224, 224);
    rgb.rewind();
    for (int i = 0; i < 224 * 224; i++) {
      int p = appearancePixels[i];
      rgb.putFloat(((p >> 16) & 255) / 127.5f - 1)
          .putFloat(((p >> 8) & 255) / 127.5f - 1)
          .putFloat((p & 255) / 127.5f - 1);
    }
    rgb.rewind();
    appearance.run(rgb, embedding);
    return unit(embedding[0].clone());
  }

  // Для личных образцов сохраняем только признаки и введённые характеристики.
  // Они не содержат отдельного поля с госномером.
  private void restoreExamples() {
    try {
      JSONArray rows = new JSONArray(memory.getString("items", "[]"));
      for (int i = 0; i < rows.length() && i < 128; i++) {
        JSONArray row = rows.getJSONArray(i);
        byte[] raw = Base64.decode(row.getString(3), Base64.NO_WRAP);
        if (raw.length != 1024) continue;
        float[] vec = new float[1024];
        for (int j = 0; j < vec.length; j++) vec[j] = raw[j];
        personal.add(new Spec(row.getString(0), row.getString(1), row.getString(2)));
        samples.add(unit(vec));
      }
    } catch (JSONException | IllegalArgumentException ignored) {
    }
    sampleCount = samples.size();
  }

  void forgetExamples() {
    personal.clear();
    samples.clear();
    sampleCount = 0;
    memory.edit().clear().apply();
  }

  void learn(Bitmap frame, Box box, Spec s) {
    float[] vec = extract(frame, box);
    for (int i = samples.size() - 1; i >= 0; i--)
      if (dot(vec, samples.get(i)) > .985f) {
        samples.remove(i);
        personal.remove(i);
      }
    samples.add(0, vec);
    personal.add(0, s);
    if (samples.size() > 128) {
      samples.remove(128);
      personal.remove(128);
    }
    sampleCount = samples.size();
    JSONArray rows = new JSONArray();
    for (int i = 0; i < samples.size(); i++) {
      Spec item = personal.get(i);
      byte[] raw = new byte[1024];
      for (int j = 0; j < raw.length; j++) raw[j] = (byte) Math.round(samples.get(i)[j] * 127);
      rows.put(
          new JSONArray()
              .put(item.model)
              .put(item.hp)
              .put(item.drive)
              .put(Base64.encodeToString(raw, Base64.NO_WRAP)));
    }
    memory.edit().putString("items", rows.toString()).apply();
  }

  // Квадрат вокруг машины оставляет в кадре весь кузов без растяжения.
  private Prediction classify(Bitmap im, Box b) {
    int w = im.getWidth(), h = im.getHeight();
    int size = Math.min(Math.min(w, h), Math.round(Math.max((b.r - b.l) * w, (b.b - b.t) * h)));
    int x = Math.max(0, Math.min(w - size, Math.round(b.x() * w - size / 2f)));
    int y = Math.max(0, Math.min(h - size, Math.round(b.y() * h - size / 2f)));
    new Canvas(square)
        .drawBitmap(im, new Rect(x, y, x + size, y + size), new Rect(0, 0, 384, 384), resample);
    square.getPixels(colors, 0, 384, 0, 0, 384, 384);
    normalized.rewind();
    for (int p : colors) {
      normalized
          .putFloat((((p >> 16) & 255) / 255f - .485f) / .229f)
          .putFloat((((p >> 8) & 255) / 255f - .456f) / .224f)
          .putFloat(((p & 255) / 255f - .406f) / .225f);
    }
    normalized.rewind();
    Map<Integer, Object> output = new HashMap<>();
    output.put(0, logits);
    output.put(1, trainedFeatures);
    wide.runForMultipleInputsOutputs(new Object[] {normalized}, output);
    float[] feature = unit(trainedFeatures[0]);
    boolean distant = Math.min((b.r - b.l) * w, (b.b - b.t) * h) < 112;
    float[][] weights = distant ? distantWeights : trainedWeights;
    float top = -Float.MAX_VALUE, second = -Float.MAX_VALUE;
    int match = -1;
    for (int i = 0; i < russian.size(); i++) {
      float score = dot(feature, weights[i]);
      if (score > top) {
        second = top;
        top = score;
        match = i;
      } else if (score > second) second = score;
    }
    if (match >= 0
        && top >= (distant ? .63f : .60f)
        && top - second >= .18f
        && !russian.get(match).model.equals("__other__"))
      return new Prediction(russian.get(match), top >= .80f && top - second >= .25f);
    int index = prediction(logits[0], distant ? .88 : .73);
    return index < 0
        ? new Prediction(null, false)
        : new Prediction(generations.get(index), prediction(logits[0], .96) == index);
  }

  private record Prediction(Spec spec, boolean certain, float[] features) {
    Prediction(Spec spec, boolean certain) {
      this(spec, certain, null);
    }
  }

  private Prediction identify(
      Bitmap image, Box box, List<Spec> ownLabels, List<float[]> ownSamples) {
    float[] vec = extract(image, box);
    Spec match = compare(vec, ownLabels, ownSamples, .85f);
    if (match != null) return new Prediction(match, true, vec);
    match = compare(vec, labels, examples, .88f);
    if (match != null) return new Prediction(match, true, vec);
    Prediction p = classify(image, box);
    return new Prediction(p.spec(), p.certain(), vec);
  }

  // Отдаём результат только той же машине. Не копим очередь старых кадров.
  private void finishPrediction(List<Track> visible) {
    if (inFlight == null || !inFlight.isDone()) return;
    try {
      Prediction answer = inFlight.get();
      if (visible.contains(target)
          && target.manual == null
          && targetNumber.equals(target.number)
          && ocrSameObservation(targetBox, target.box, target.misses)
          && SystemClock.elapsedRealtime() - predictionStarted <= 1800) {
        target.appearance = answer.features();
        target.see(answer.spec(), false, answer.certain());
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException e) {
      android.util.Log.w("AutoLens", "Ошибка классификации", e);
    } finally {
      inFlight = null;
      target = null;
    }
  }

  private void applyPlates(
      Text text,
      List<Result> targets,
      List<Track> visible,
      int width,
      int height,
      boolean photo,
      Rect region,
      int inputWidth,
      int inputHeight) {
    Set<Integer> seen = new HashSet<>();
    List<Text.Line> lines = new ArrayList<>();
    for (Text.TextBlock block : text.getTextBlocks()) lines.addAll(block.getLines());
    for (Text.Line line : lines) {
      String value = plate(line.getText());
      Rect r = line.getBoundingBox();
      // Если область прочитана отдельно, берём только соседние цифры справа.
      if (r != null && value.isEmpty()) {
        for (Text.Line part : lines) {
          Rect right = part.getBoundingBox();
          if (right == null) continue;
          String joined = joinedPlate(line.getText(), part.getText());
          if (joined.isEmpty()) continue;
          int gap = right.left - r.right;
          if (gap < -.1f * r.width()
              || gap > .24f * r.width()
              || Math.abs(right.centerY() - r.centerY()) > .6f * r.height()) continue;
          value = joined;
          r = new Rect(r);
          r.union(right);
          break;
        }
      }
      if (value.isEmpty() || r == null) continue;
      if (region != null) {
        r =
            new Rect(
                ocrCoordinate(r.left, region.left, region.width(), inputWidth),
                ocrCoordinate(r.top, region.top, region.height(), inputHeight),
                ocrCoordinate(r.right, region.left, region.width(), inputWidth),
                ocrCoordinate(r.bottom, region.top, region.height(), inputHeight));
      }
      float px = r.exactCenterX() / width, py = r.exactCenterY() / height;
      Result hit = null;
      float best = Float.MAX_VALUE;
      for (Result target : targets) {
        Box b = target.box;
        if (px < b.l
            || px > b.r
            || py < b.t + .21f * (b.b - b.t)
            || py > b.b
            || r.width() > .87f * (b.r - b.l) * width) continue;
        float dist = Math.abs(px - b.x()) / (b.r - b.l) + Math.abs((py - b.t) / (b.b - b.t) - .68f);
        if (dist < best) {
          best = dist;
          hit = target;
        }
      }
      if (hit != null && seen.add(hit.id)) {
        for (Track track : visible) {
          if (track.id == hit.id && track.manual == null
              && ocrSameObservation(hit.box, track.box, track.misses)) {
            track.read(value, photo);
            break;
          }
        }
      }
    }
  }

  private void updatePlates(Bitmap image, List<Track> visible, long now, boolean photo) {
    if (pendingText != null && pendingText.isComplete()) {
      if (!photo
          && pendingText.isSuccessful()
          && SystemClock.elapsedRealtime() - textStarted < 2000)
        applyPlates(
            pendingText.getResult(),
            textTargets,
            visible,
            textWidth,
            textHeight,
            false,
            textRegion,
            textInputWidth,
            textInputHeight);
      ocrFailed = !pendingText.isSuccessful();
      pendingText = null;
      textTargets = Collections.emptyList();
    }
    List<Result> snapshots = new ArrayList<>();
    for (Track track : visible) {
      if (track.misses == 0
          && (photo || track.number.isEmpty())
          && (track.box.r - track.box.l) * image.getWidth() >= 60) snapshots.add(new Result(track));
    }
    if (snapshots.isEmpty() || (!photo && (pendingText != null || now - lastRead < 500))) return;
    if (photo) {
      try {
        Text text =
            Tasks.await(reader.process(InputImage.fromBitmap(image, 0)), 4, TimeUnit.SECONDS);
        ocrFailed = false;
        applyPlates(
            text, snapshots, visible, image.getWidth(), image.getHeight(), true, null, 0, 0);
      } catch (Exception e) {
        ocrFailed = true;
      }
    } else {
      lastRead = now;
      textStarted = SystemClock.elapsedRealtime();
      textWidth = image.getWidth();
      textHeight = image.getHeight();
      if (readFullFrame) {
        readFullFrame = false;
        textRegion = null;
        textInputWidth = textWidth;
        textInputHeight = textHeight;
        textTargets = snapshots;
        pendingText = reader.process(InputImage.fromBitmap(image, 0));
        return;
      }
      readFullFrame = true;
      Set<Integer> ids = new HashSet<>();
      for (Track t : visible) ids.add(t.id);
      textChecked.keySet().retainAll(ids);
      Set<Integer> candidates = new HashSet<>();
      for (Track track : visible)
        if (track.plateVotes == 1 && !track.pending.isEmpty() && track.number.isEmpty())
          candidates.add(track.id);
      snapshots.sort(
          Comparator.comparingLong(
              (Result t) -> ocrOrder(candidates.contains(t.id), textChecked.getOrDefault(t.id, 0L)))
              .thenComparingDouble(t -> -t.box.area()));
      Result chosen = snapshots.get(0);
      textChecked.put(chosen.id, now);
      Box b = chosen.box;
      int l = Math.max(0, Math.round(b.l * textWidth)),
          // На отдельном проходе увеличиваем нижнюю часть машины, где обычно находится номер.
          // Целый кадр по-прежнему проверяется на чередующихся проходах.
          t = Math.max(0, Math.round((b.t + .30f * (b.b - b.t)) * textHeight));
      int r = Math.min(textWidth, Math.round(b.r * textWidth)),
          bottom = Math.min(textHeight, Math.round(b.b * textHeight));
      if (r <= l || bottom <= t) return;
      textRegion = new Rect(l, t, r, bottom);
      float scale = Math.min(4f, Math.max(1f, 1000f / (r - l)));
      textInputWidth = Math.round((r - l) * scale);
      textInputHeight = Math.round((bottom - t) * scale);
      Bitmap crop = Bitmap.createBitmap(textInputWidth, textInputHeight, Bitmap.Config.ARGB_8888);
      new Canvas(crop)
          .drawBitmap(image, textRegion, new Rect(0, 0, textInputWidth, textInputHeight), resample);
      textTargets = Collections.singletonList(chosen);
      pendingText = reader.process(InputImage.fromBitmap(crop, 0));
    }
  }

  static final class Result {
    final Box box;
    final int id;
    final String plate;
    final Spec spec;
    final boolean confirmed, observed, correction;
    final float[] features;
    final long firstSeen;

    Result(Track t) {
      box = t.box;
      observed = t.misses == 0;
      features = t.appearance;
      firstSeen = t.firstSeen;
      id = t.id;
      plate = t.number;
      confirmed = t.manual != null;
      correction = false;
      spec = confirmed ? t.manual : t.guess;
    }

    Result(Result old, Box position) {
      box = position;
      observed = old.observed;
      features = old.features;
      firstSeen = old.firstSeen;
      id = old.id;
      plate = old.plate;
      confirmed = old.confirmed;
      correction = old.correction;
      spec = old.spec;
    }

    Result(Result old, Spec s, String p) {
      this(old, s, p, false);
    }

    Result(Result old, Spec s, String p, boolean correction) {
      box = old.box;
      observed = old.observed;
      features = old.features;
      firstSeen = old.firstSeen;
      id = old.id;
      plate = p;
      confirmed = true;
      this.correction = correction;
      spec = s;
    }
  }

  List<Result> scan(Bitmap image, boolean photo) {
    long now = SystemClock.elapsedRealtime();
    if (photo || now - previous > 1800) tracker.clear();
    previous = now;
    List<Track> visible = tracker.update(detect(image, photo), now, photo);
    finishPrediction(visible);
    if (photo) {
      for (Track track : visible) {
        Prediction answer;
        try {
          answer = classifier.submit(() -> identify(image, track.box, personal, samples)).get();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          break;
        } catch (ExecutionException e) {
          throw new IllegalStateException("Ошибка классификации фото", e.getCause());
        }
        track.see(answer.spec(), true, answer.certain());
      }
    } else if (inFlight == null) {
      int preferred = preferredTrack;
      Track next =
          tracker.tracks.stream()
              .filter(t -> t.misses == 0 && t.manual == null)
              .filter(t -> classifiableVehicle(t.box, image.getWidth(), image.getHeight()))
              .filter(t -> now - t.checked >= (t.guess == null ? 280 : 3500))
              .min(
                  Comparator.<Track>comparingInt(
                          t -> t.id == preferred && t.guess == null ? 0 : t.guess == null ? 1 : 2)
                      .thenComparingLong(t -> t.checked)
                      .thenComparingDouble(t -> -t.box.area()))
              .orElse(null);
      if (next != null) {
        target = next;
        if (preferredTrack == next.id) preferredTrack = -1;
        targetNumber = next.number;
        predictionStarted = next.checked = now;
        Box current = next.box;
        targetBox = current;
        List<Spec> ownLabels = new ArrayList<>(personal);
        List<float[]> ownSamples = new ArrayList<>(samples);
        inFlight = classifier.submit(() -> identify(image, current, ownLabels, ownSamples));
      }
    }
    updatePlates(image, visible, now, photo);
    List<Result> out = new ArrayList<>();
    for (Track t : visible) out.add(new Result(t));
    return out;
  }

  void correct(int id, Spec s, String number) {
    for (Track t : tracker.tracks)
      if (t.id == id) {
        t.manual = s;
        t.number = number;
        t.pending = number;
        t.plateVotes = 2;
      }
  }

  public void close() {
    classifier.execute(
        () -> {
          wide.close();
          appearance.close();
        });
    classifier.shutdown();
    detector.close();
    reader.close();
  }
}
