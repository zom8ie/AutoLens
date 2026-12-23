package ru.autolens.camera;

import static ru.autolens.camera.Road.*;
import static ru.autolens.camera.Vision.Result;

import android.Manifest;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.Size;
import android.view.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
public final class MainActivity extends ComponentActivity {
  private static final int MINT = 0xff70e5bb, INK = 0xff0c141f, LIGHT = 0xffe6edf6;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private volatile Vision vision;
  private volatile boolean still, dead;
  private final CameraGeneration generation = new CameraGeneration();
  private Preview boundPreview;
  private ImageAnalysis boundAnalysis;
  private Runnable rotationRestart;
  private int boundRotation = -1;
  private int physicalRotation = -1, orientationCandidate = -1;
  private volatile int imageRotation;
  private int previousImageRotation = -1;
  private Runnable orientationUpdate;
  private android.view.OrientationEventListener orientationListener;
  private android.hardware.SensorManager sensorManager;
  private android.hardware.Sensor gravitySensor;
  private final android.hardware.SensorEventListener gravityListener =
      new android.hardware.SensorEventListener() {
        public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {}

        public void onSensorChanged(android.hardware.SensorEvent event) {
          if (event.values.length < 3) return;
          acceptOrientation(
              ImageOrientation.gravityDegrees(event.values[0], event.values[1], event.values[2]));
        }
      };
  private final android.hardware.display.DisplayManager.DisplayListener displayListener =
      new android.hardware.display.DisplayManager.DisplayListener() {
        public void onDisplayAdded(int id) {}

        public void onDisplayRemoved(int id) {}

        public void onDisplayChanged(int id) {
          android.view.Display display = preview == null ? null : preview.getDisplay();
          if (display != null && display.getDisplayId() == id) updateImageRotation();
          if (display != null
              && display.getDisplayId() == id
              && boundRotation >= 0
              && display.getRotation() != boundRotation) restartForRotation();
        }
      };
  private long lastFrame;
  private float touchX, touchY;
  private boolean focusTap, distantFocus;
  private int focusEpoch;
  private final Handler uiHandler = new Handler(Looper.getMainLooper());
  private Runnable queuedFrame;
  private PreviewView preview;
  private ImageView image;
  private Overlay overlay;
  private TextView status, guide, selectedName, brand;
  private Button details, record, modeButton;
  private static final String[] MODES = {"Подписи", "Рамки", "Без меток"};
  private int pinned = -1;
  private Result selected;
  private Session stateModel;
  private SessionStore sessions;
  private java.util.function.Consumer<String> errorListener;
  private boolean foreground;
  private final Runnable timer =
      new Runnable() {
        public void run() {
          if (dead || !sessions.isRecording()) return;
          long elapsed = Math.max(0, SystemClock.elapsedRealtime() - stateModel.startTime) / 1000;
          brand.setText(
              String.format(
                  Locale.ROOT,
                  "● %02d:%02d · %d авто",
                  elapsed / 60,
                  elapsed % 60,
                  sessions.count()));
          uiHandler.postDelayed(this, 500);
        }
      };
  private Button freeze;
  private ProcessCameraProvider provider;
  private androidx.camera.core.Camera camera;
  private Bitmap recent, recentInference;
  private int recentRotation;
  private List<Result> recentRecorded = Collections.emptyList();
  private List<Result> visible = Collections.emptyList();
  private SharedPreferences saved;

  public static final class Session extends androidx.lifecycle.ViewModel {
    final LinkedHashMap<String, String[]> lines = new LinkedHashMap<>();
    SessionStore store;
    long startTime;

    @Override
    protected void onCleared() {
      if (store != null) store.close();
    }
  }

  private LinkedHashMap<String, String[]> report;
  private boolean denied;
  private final String runId = UUID.randomUUID().toString();
  private final ActivityResultLauncher<String> ask =
      registerForActivityResult(
          new ActivityResultContracts.RequestPermission(),
          ok -> {
            denied = !ok;
            if (ok) startCamera();
            else {
              status.setText("Нет доступа к камере");
              guide.setText("Откройте настройки или выберите фото");
              freeze.setText("Доступ");
            }
          });
  private final ActivityResultLauncher<String> pick =
      registerForActivityResult(
          new ActivityResultContracts.GetContent(),
          uri -> {
            if (uri != null) openImage(uri);
          });
  private final ActivityResultLauncher<String> sessionExport =
      registerForActivityResult(
          new ActivityResultContracts.CreateDocument("application/zip"),
          uri -> {
            if (uri != null)
              sessions.export(
                  uri,
                  getContentResolver(),
                  ok -> {
                    if (!dead) toast(ok ? "Архив сохранён" : "Не удалось сохранить архив");
                  });
          });
  private final ActivityResultLauncher<String> save =
      registerForActivityResult(
          new ActivityResultContracts.CreateDocument("text/csv"),
          uri -> {
            if (uri != null) export(uri);
          });

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private LinearLayout stack(boolean vertical) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER);
    return l;
  }

  private TextView text(String value, float size, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextColor(color);
    t.setTextSize(size);
    t.setGravity(Gravity.CENTER_VERTICAL);
    return t;
  }

  private Button button(String name, boolean primary, Runnable click) {
    Button b = new Button(this);
    b.setAllCaps(false);
    b.setTextSize(13);
    b.setText(name);
    b.setTextColor(primary ? INK : LIGHT);
    b.setMinWidth(0);
    b.setMinimumWidth(0);
    b.setPadding(dp(4), 0, dp(4), 0);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(primary ? MINT : 0xff213044);
    bg.setCornerRadius(dp(18));
    b.setBackground(bg);
    b.setOnClickListener(v -> click.run());
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
    lp.setMargins(dp(3), 0, dp(3), 0);
    b.setLayoutParams(lp);
    return b;
  }

  private void toast(String msg) {
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    stateModel = new androidx.lifecycle.ViewModelProvider(this).get(Session.class);
    report = stateModel.lines;
    if (stateModel.store == null) stateModel.store = new SessionStore(getApplicationContext());
    sessions = stateModel.store;
    errorListener =
        message -> {
          if (!dead) {
            syncRecording();
            toast(message);
          }
        };
    sessions.setErrorListener(errorListener);
    saved = getSharedPreferences("cars", MODE_PRIVATE);
    LinearLayout root = stack(true);
    root.setBackgroundColor(INK);
    ViewCompat.setOnApplyWindowInsetsListener(
        root,
        (view, insets) -> {
          androidx.core.graphics.Insets a =
              insets.getInsets(
                  WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
          view.setPadding(a.left, a.top, a.right, a.bottom);
          return insets;
        });
    LinearLayout top = stack(false);
    top.setPadding(dp(15), 0, dp(12), 0);
    brand = text("АвтоЛинза", 18, LIGHT);
    brand.setSingleLine(true);
    brand.setMaxWidth(dp(160));
    brand.setEllipsize(android.text.TextUtils.TruncateAt.END);
    brand.setTypeface(Typeface.DEFAULT_BOLD);
    status = text("Запуск…", 13, MINT);
    status.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
    status.setSingleLine(true);
    status.setEllipsize(android.text.TextUtils.TruncateAt.END);
    top.addView(brand);
    top.addView(status, new LinearLayout.LayoutParams(0, -1, 1));
    modeButton = button("Подписи", false, this::chooseMode);
    LinearLayout.LayoutParams markerLayout = new LinearLayout.LayoutParams(dp(93), dp(48));
    markerLayout.setMargins(dp(8), 0, 0, 0);
    top.addView(modeButton, markerLayout);
    root.addView(top, -1, dp(54));
    FrameLayout stage = new FrameLayout(this);
    stage.setBackgroundColor(Color.BLACK);
    preview = new PreviewView(this);
    preview.setImplementationMode(PreviewView.ImplementationMode.PERFORMANCE);
    preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
    image = new ImageView(this);
    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
    image.setVisibility(View.GONE);
    overlay = new Overlay(this, this::selectCar);
    setMode(getPreferences(MODE_PRIVATE).getInt("overlay", 0));
    stage.addView(preview);
    stage.addView(image);
    stage.addView(overlay);
    root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
    root.addView(cameraPanel(), -1, -2);
    LinearLayout tools = stack(false);
    tools.setPadding(dp(6), 0, dp(6), dp(8));
    record = button("● Запись", true, this::toggleRecording);
    freeze = button("Пауза", false, this::toggle);
    tools.addView(record);
    tools.addView(
        button("Сессии", false, () -> SessionHistory.show(this, sessions, this::editSession)));
    tools.addView(freeze);
    tools.addView(button("Ещё", false, this::more));
    root.addView(tools, -1, dp(56));
    syncRecording();
    setContentView(root);
    sensorManager = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
    gravitySensor =
        sensorManager == null
            ? null
            : sensorManager.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY);
    orientationListener =
        new android.view.OrientationEventListener(this) {
          @Override
          public void onOrientationChanged(int degrees) {
            acceptOrientation(degrees);
          }
        };
    ScaleGestureDetector pinch =
        new ScaleGestureDetector(
            this,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
              public boolean onScale(ScaleGestureDetector g) {
                if (camera != null && !still) {
                  ZoomState z = camera.getCameraInfo().getZoomState().getValue();
                  if (z != null)
                    camera
                        .getCameraControl()
                        .setZoomRatio(
                            Math.min(
                                z.getMaxZoomRatio(),
                                Math.max(
                                    z.getMinZoomRatio(), z.getZoomRatio() * g.getScaleFactor())));
                }
                return true;
              }
            });
    overlay.setOnTouchListener(
        (v, e) -> {
          pinch.onTouchEvent(e);
          switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
              touchX = e.getX();
              touchY = e.getY();
              focusTap = true;
              break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
              focusTap = false;
              break;
            case MotionEvent.ACTION_UP:
              if (focusTap && Math.hypot(e.getX() - touchX, e.getY() - touchY) < dp(14))
                focusAt(e.getX(), e.getY());
              focusTap = false;
              break;
          }
          return false;
        });
    worker.execute(
        () -> {
          try {
            vision = new Vision(getApplicationContext());
            runOnUiThread(
                () -> {
                  if (dead) return;
                  if (checkSelfPermission(Manifest.permission.CAMERA)
                      == PackageManager.PERMISSION_GRANTED) startCamera();
                  else ask.launch(Manifest.permission.CAMERA);
                });
          } catch (Exception | LinkageError e) {
            runOnUiThread(
                () -> {
                  status.setText("Ошибка модели");
                  guide.setText(e.getClass().getSimpleName());
                });
          }
        });
  }

  private void setMode(int index) {
    if (index < 0 || index >= MODES.length) index = 0;
    modeButton.setText(MODES[index] + " ▾");
    modeButton.setContentDescription("Вид камеры. " + MODES[index]);
    overlay.mode(index);
    getPreferences(MODE_PRIVATE).edit().putInt("overlay", index).apply();
  }

  private void chooseMode() {
    new AlertDialog.Builder(this)
        .setTitle("Что показывать в кадре")
        .setSingleChoiceItems(
            new String[] {"Модели и характеристики", "Только рамки", "Без меток"},
            getPreferences(MODE_PRIVATE).getInt("overlay", 0),
            (d, i) -> {
              setMode(i);
              d.dismiss();
            })
        .setNegativeButton("Закрыть", null)
        .show();
  }

  private void more() {
    new AlertDialog.Builder(this)
        .setTitle("АвтоЛинза")
        .setItems(
            new String[] {
              "Все машины в кадре",
              "Открыть фото",
              "Отчёт и CSV",
              "Справка",
              distantFocus ? "Включить автофокус" : "Фокус вдаль",
              "Экспорт сессий и диагностики"
            },
            (d, i) -> {
              switch (i) {
                case 0:
                  List<Result> cars = new ArrayList<>(visible);
                  if (cars.isEmpty()) {
                    toast("В кадре пока нет машин");
                    return;
                  }
                  String[] rows = new String[cars.size()];
                  for (int j = 0; j < cars.size(); j++) {
                    Result r = cars.get(j);
                    rows[j] = modelName(r) + (r.plate.isEmpty() ? "" : " · " + r.plate);
                  }
                  new AlertDialog.Builder(this)
                      .setTitle("Машины в кадре")
                      .setItems(
                          rows,
                          (a, k) -> {
                            int id = cars.get(k).id;
                            for (Result r : visible)
                              if (r.id == id) {
                                selectCar(id);
                                return;
                              }
                            toast("Машина уже вышла из кадра");
                          })
                      .setNegativeButton("Закрыть", null)
                      .show();
                  break;
                case 1:
                  if (sessions.isRecording()) toast("Завершите запись кнопкой «Стоп»");
                  else if (vision != null) pick.launch("image/*");
                  break;
                case 2:
                  showReport();
                  break;
                case 3:
                  help();
                  break;
                case 4:
                  setDistantFocus(!distantFocus);
                  break;
                case 5:
                  if (sessions.isRecording()) {
                    toast("Сначала остановите запись");
                    break;
                  }
                  new AlertDialog.Builder(this)
                      .setTitle("Экспорт сессий")
                      .setMessage(
                          "Архив содержит фотографии автомобилей, номера и диагностику. Отправляйте"
                              + " его только тем, кому доверяете.")
                      .setNegativeButton("Отмена", null)
                      .setPositiveButton(
                          "Сохранить архив", (a, b) -> sessionExport.launch("АвтоЛинза-сессии.zip"))
                      .show();
                  break;
              }
            })
        .setNegativeButton("Закрыть", null)
        .show();
  }

  private void offerRecent() {
    if (recentInference != null) sessions.offer(recentInference, recentRecorded, true);
  }

  private void toggleRecording() {
    if (sessions.isRecording()) {
      if (!still) offerRecent();
      sessions.stop();
      syncRecording();
      toast("Запись завершена. Результат в «Сессиях»");
    } else {
      if (still || camera == null || recent == null) {
        toast("Для записи включите камеру");
        return;
      }
      stateModel.startTime = SystemClock.elapsedRealtime();
      sessions.start();
      offerRecent();
      syncRecording();
      toast("Сохраняются карточки машин с миниатюрами");
    }
  }

  private void syncRecording() {
    uiHandler.removeCallbacks(timer);
    boolean recording = sessions.isRecording();
    record.setText(recording ? "■ Стоп" : "● Запись");
    record.setContentDescription(recording ? "Остановить запись сессии" : "Начать запись сессии");
    ((GradientDrawable) record.getBackground()).setColor(recording ? 0xffff8383 : MINT);
    brand.setTextSize(recording ? 15 : 18);
    brand.setTextColor(recording ? 0xffff9090 : LIGHT);
    if (recording) timer.run();
    else brand.setText("АвтоЛинза");
    updateRecordButton();
  }

  private void updateRecordButton() {
    boolean enable = sessions.isRecording() || (!still && camera != null && recent != null);
    if (record.isEnabled() != enable) record.setEnabled(enable);
    record.setAlpha(enable ? 1f : .5f);
  }

  private View cameraPanel() {
    LinearLayout line = stack(false);
    line.setPadding(dp(14), dp(4), dp(9), dp(4));
    LinearLayout caption = stack(true);
    caption.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    selectedName = text("Поиск автомобилей", 15, LIGHT);
    selectedName.setSingleLine(true);
    selectedName.setEllipsize(android.text.TextUtils.TruncateAt.END);
    selectedName.setTypeface(Typeface.DEFAULT_BOLD);
    guide = text("Наведите камеру на машину", 12, 0xffcfdae9);
    guide.setLines(2);
    guide.setGravity(Gravity.TOP | Gravity.START);
    guide.setEllipsize(android.text.TextUtils.TruncateAt.END);
    caption.addView(selectedName, -1, -2);
    caption.addView(guide, -1, -2);
    line.addView(caption, new LinearLayout.LayoutParams(0, -2, 1));
    details =
        button(
            "Уточнить",
            false,
            () -> {
              if (selected != null) edit(selected);
            });
    details.setEnabled(false);
    details.setAlpha(.5f);
    line.addView(details, new LinearLayout.LayoutParams(dp(86), dp(48)));
    return line;
  }

  private void selectCar(int id) {
    pinned = id;
    if (vision != null && !still) vision.prefer(id);
    updateSelection();
    renderOverlay(!still);
  }

  private String modelName(Result r) {
    return r.spec == null ? "Модель не определена" : (r.confirmed ? "" : "? ") + r.spec.model;
  }

  private void updateSelection() {
    int previous = selected == null ? -1 : selected.id;
    selected = null;
    double best = -1;
    for (Result r : visible) {
      double score =
          (r.id == pinned ? 100 : 0)
              + (r.spec != null ? 10 : 0)
              + (!r.plate.isEmpty() ? 2 : 0)
              + (r.id == previous ? 1 : 0)
              + r.box.area();
      if (score > best) {
        best = score;
        selected = r;
      }
    }
    if (selected == null || selected.id != pinned) pinned = -1;
    String title = selected == null ? "Поиск автомобилей" : modelName(selected);
    String facts = "";
    if (selected != null) {
      Spec s = selected.spec;
      if (s != null && s.power() > 0) facts = s.hp + " л.с.";
      if (s != null && !s.drive.equals("—")) facts += (facts.isEmpty() ? "" : " · ") + s.drive;
      if (!selected.plate.isEmpty()) facts += (facts.isEmpty() ? "" : " · ") + selected.plate;
      if (facts.isEmpty()) facts = "Коснитесь машины для выбора";
    } else facts = "Держите телефон ровно или приблизьте кадр";
    if (!title.contentEquals(selectedName.getText())) selectedName.setText(title);
    if (!facts.contentEquals(guide.getText())) guide.setText(facts);
    int color = Overlay.tint(selected == null || selected.spec == null ? 0 : selected.spec.power());
    if (selectedName.getCurrentTextColor() != color) selectedName.setTextColor(color);
    details.setEnabled(selected != null);
    details.setAlpha(selected != null ? 1f : .5f);
    updateRecordButton();
  }

  private void renderOverlay(boolean animate) {
    overlay.show(
        visible,
        recent == null ? 1 : recent.getWidth(),
        recent == null ? 1 : recent.getHeight(),
        animate,
        selected == null ? -1 : selected.id);
  }

  private void setDistantFocus(boolean enabled) {
    androidx.camera.core.Camera current = camera;
    if (still || current == null) {
      toast("Сначала включите камеру");
      return;
    }
    try {
      var info = androidx.camera.camera2.interop.Camera2CameraInfo.from(current.getCameraInfo());
      Float distance =
          info.getCameraCharacteristic(
              android.hardware.camera2.CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
      int[] modes =
          info.getCameraCharacteristic(
              android.hardware.camera2.CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
      boolean off = false;
      if (modes != null)
        for (int mode : modes)
          if (mode == android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_OFF) off = true;
      if (enabled && (distance == null || distance <= 0 || !off)) {
        toast("Фокус вдаль недоступен на этой камере");
        return;
      }
      var control =
          androidx.camera.camera2.interop.Camera2CameraControl.from(current.getCameraControl());
      ListenableFuture<Void> change;
      if (enabled) {
        current.getCameraControl().cancelFocusAndMetering();
        var options =
            new androidx.camera.camera2.interop.CaptureRequestOptions.Builder()
                .setCaptureRequestOption(
                    android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE,
                    android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(
                    android.hardware.camera2.CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
                .build();
        change = control.setCaptureRequestOptions(options);
      } else change = control.clearCaptureRequestOptions();
      int serial = ++focusEpoch;
      change.addListener(
          () -> {
            if (dead || camera != current || focusEpoch != serial) return;
            try {
              change.get();
              distantFocus = enabled;
              toast(enabled ? "Фокус вдаль включён" : "Автофокус включён");
            } catch (Exception ex) {
              toast("Не удалось изменить фокус");
            }
          },
          getMainExecutor());
    } catch (IllegalArgumentException | IllegalStateException e) {
      toast("Управление фокусом недоступно");
    }
  }

  private void focusAt(float x, float y) {
    androidx.camera.core.Camera current = camera;
    if (still || current == null || preview.getWidth() == 0 || preview.getHeight() == 0) return;
    if (distantFocus) {
      toast("Включён фокус вдаль. Переключите его в меню «Ещё»");
      return;
    }
    try {
      MeteringPoint point = preview.getMeteringPointFactory().createPoint(x, y);
      FocusMeteringAction afOnly =
          new FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF)
              .setAutoCancelDuration(5, TimeUnit.SECONDS)
              .build();
      if (!current.getCameraInfo().isFocusMeteringSupported(afOnly)) {
        toast("Ручной фокус недоступен на этой камере");
        return;
      }
      FocusMeteringAction action =
          new FocusMeteringAction.Builder(
                  point, FocusMeteringAction.FLAG_AF | FocusMeteringAction.FLAG_AE)
              .setAutoCancelDuration(5, TimeUnit.SECONDS)
              .build();
      if (!current.getCameraInfo().isFocusMeteringSupported(action)) {
        action =
            new FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF)
                .setAutoCancelDuration(5, TimeUnit.SECONDS)
                .build();
        if (!current.getCameraInfo().isFocusMeteringSupported(action)) {
          toast("Ручной фокус недоступен на этой камере");
          return;
        }
      }
      ListenableFuture<FocusMeteringResult> result =
          current.getCameraControl().startFocusAndMetering(action);
      int serial = ++focusEpoch;
      overlay.focusAt(x, y);
      result.addListener(
          () -> {
            if (dead || camera != current || focusEpoch != serial) return;
            try {
              if (!result.get().isFocusSuccessful()) toast("Фокус не найден, попробуйте ещё раз");
            } catch (Exception ignored) {
              android.util.Log.d("AutoLens", "Фокусировка отменена");
            }
          },
          getMainExecutor());
    } catch (IllegalArgumentException | IllegalStateException e) {
      toast("Не удалось установить фокус");
    }
  }

  private void acceptOrientation(int degrees) {
    int candidate = ImageOrientation.stableSurface(degrees);
    if (candidate < 0) {
      // Пока положение неоднозначно, не применяем ранее запланированный поворот.
      if (orientationUpdate != null) {
        uiHandler.removeCallbacks(orientationUpdate);
        orientationUpdate = null;
        orientationCandidate = -1;
      }
      return;
    }
    if (candidate == orientationCandidate) return;
    orientationCandidate = candidate;
    if (orientationUpdate != null) uiHandler.removeCallbacks(orientationUpdate);
    orientationUpdate =
        () -> {
          orientationUpdate = null;
          physicalRotation = orientationCandidate;
          updateImageRotation();
        };
    uiHandler.postDelayed(orientationUpdate, 350);
  }

  private void updateImageRotation() {
    android.view.Display display = preview == null ? null : preview.getDisplay();
    if (display == null || physicalRotation < 0) return;
    imageRotation = ImageOrientation.relative(display.getRotation(), physicalRotation);
  }

  // Отвязываем только камеру этого экрана, чтобы не отключить новый экран после поворота.
  private void unbindOwned() {
    if (boundAnalysis != null) boundAnalysis.clearAnalyzer();
    if (provider != null) {
      if (boundPreview != null) provider.unbind(boundPreview);
      if (boundAnalysis != null) provider.unbind(boundAnalysis);
    }
    boundPreview = null;
    boundAnalysis = null;
    camera = null;
  }

  @Override
  public void onConfigurationChanged(android.content.res.Configuration config) {
    super.onConfigurationChanged(config);
    restartForRotation();
  }

  private void restartForRotation() {
    if (dead || still || vision == null) return;
    generation.next();
    if (queuedFrame != null) uiHandler.removeCallbacks(queuedFrame);
    if (rotationRestart != null) uiHandler.removeCallbacks(rotationRestart);
    visible = Collections.emptyList();
    recent = null;
    recentInference = null;
    recentRecorded = Collections.emptyList();
    selected = null;
    pinned = -1;
    focusEpoch++;
    distantFocus = false;
    updateSelection();
    renderOverlay(false);
    status.setText("Поворот камеры…");
    rotationRestart =
        () -> {
          rotationRestart = null;
          if (!dead && !still) startCamera();
        };
    // Ожидаем обновления размеров PreviewView и ViewPort после поворота.
    uiHandler.postDelayed(rotationRestart, 250);
  }

  private void startCamera() {
    if (dead || still || vision == null) return;
    if (rotationRestart != null) {
      uiHandler.removeCallbacks(rotationRestart);
      rotationRestart = null;
    }
    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      ask.launch(Manifest.permission.CAMERA);
      return;
    }
    denied = false;
    int token = generation.next();
    if (preview.getWidth() == 0 || preview.getHeight() == 0) {
      preview.postDelayed(
          () -> {
            if (generation.matches(token)) startCamera();
          },
          100);
      return;
    }
    status.setText("Камера");
    freeze.setText("Пауза");
    guide.setText("Наведите камеру на автомобиль");
    worker.execute(() -> vision.tracker.clear());
    ListenableFuture<ProcessCameraProvider> ready = ProcessCameraProvider.getInstance(this);
    ready.addListener(
        () -> {
          if (dead || still || !generation.matches(token)) return;
          try {
            provider = ready.get();
            if (preview.getDisplay() == null || preview.getViewPort() == null) {
              preview.postDelayed(
                  () -> {
                    if (generation.matches(token)) startCamera();
                  },
                  150);
              return;
            }
            unbindOwned();
            updateImageRotation();
            int rotation = preview.getDisplay().getRotation();
            boolean stable =
                Preview.getPreviewCapabilities(
                        provider.getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA))
                    .isStabilizationSupported();
            Preview show =
                new Preview.Builder()
                    .setTargetRotation(rotation)
                    .setPreviewStabilizationEnabled(stable)
                    .build();
            show.setSurfaceProvider(preview.getSurfaceProvider());
            ImageAnalysis analysis =
                new ImageAnalysis.Builder()
                    .setTargetResolution(
                        preview.getHeight() > preview.getWidth()
                            ? new Size(720, 1280)
                            : new Size(1280, 720))
                    .setTargetRotation(rotation)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build();
            analysis.setAnalyzer(worker, proxy -> analyze(proxy, token));
            ViewPort vp = preview.getViewPort();
            if (vp == null) {
              preview.postDelayed(
                  () -> {
                    if (generation.matches(token)) startCamera();
                  },
                  150);
              return;
            }
            UseCaseGroup group =
                new UseCaseGroup.Builder()
                    .addUseCase(show)
                    .addUseCase(analysis)
                    .setViewPort(vp)
                    .build();
            try {
              boundPreview = show;
              boundAnalysis = analysis;
              camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, group);
              boundRotation = rotation;
            } catch (IllegalArgumentException | IllegalStateException failure) {
              if (!stable) throw failure;
              unbindOwned();
              analysis.setAnalyzer(worker, proxy -> analyze(proxy, token));
              Preview fallback = new Preview.Builder().setTargetRotation(rotation).build();
              fallback.setSurfaceProvider(preview.getSurfaceProvider());
              UseCaseGroup basic =
                  new UseCaseGroup.Builder()
                      .addUseCase(fallback)
                      .addUseCase(analysis)
                      .setViewPort(vp)
                      .build();
              boundPreview = fallback;
              boundAnalysis = analysis;
              camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, basic);
              boundRotation = rotation;
              android.util.Log.w(
                  "AutoLens", "Стабилизация недоступна с текущими настройками камеры", failure);
            }
          } catch (Exception e) {
            unbindOwned();
            status.setText("Камера недоступна");
            guide.setText("Попробуйте фото из галереи");
            freeze.setText("Повтор");
          }
        },
        getMainExecutor());
  }

  // Анализ выполняется на отдельном потоке, чтобы экран камеры оставался плавным.
  private void analyze(ImageProxy proxy, int token) {
    Bitmap frame;
    try {
      long now = SystemClock.elapsedRealtime();
      if (dead || still || !generation.matches(token) || now - lastFrame < 70) return;
      lastFrame = now;
      Rect r = proxy.getCropRect();
      Matrix matrix = new Matrix();
      matrix.postRotate(proxy.getImageInfo().getRotationDegrees());
      Bitmap raw = proxy.toBitmap();
      frame = Bitmap.createBitmap(raw, r.left, r.top, r.width(), r.height(), matrix, true);
    } catch (Exception e) {
      runOnUiThread(
          () -> {
            if (!dead && !still && generation.matches(token)) status.setText("Ошибка кадра");
          });
      return;
    } finally {
      proxy.close();
    }
    int angle = imageRotation;
    Bitmap inference = frame;
    try {
      if (angle != 0) {
        Matrix rotation = new Matrix();
        rotation.postRotate(angle);
        inference =
            Bitmap.createBitmap(frame, 0, 0, frame.getWidth(), frame.getHeight(), rotation, true);
      }
      if (previousImageRotation != angle) {
        vision.tracker.clear();
        previousImageRotation = angle;
      }
      scan(frame, inference, false, token, angle);
    } catch (Exception e) {
      android.util.Log.w("AutoLens", "Ошибка поворота кадра", e);
      runOnUiThread(
          () -> {
            if (!dead && !still && generation.matches(token))
              status.setText("Ошибка поворота кадра");
          });
    }
  }

  private void scan(Bitmap frame, boolean photo, int token) {
    scan(frame, frame, photo, token, 0);
  }

  private void scan(Bitmap frame, Bitmap inference, boolean photo, int token, int angle) {
    try {
      long started = SystemClock.elapsedRealtime();
      List<Result> items = vision.scan(inference, photo);
      long duration = SystemClock.elapsedRealtime() - started;
      ArrayList<Result> list = new ArrayList<>(), recorded = new ArrayList<>();
      for (Result item : items) {
        Spec known = lookup(item.plate);
        Result result =
            known != null && !item.confirmed ? new Result(item, known, item.plate) : item;
        recorded.add(result);
        list.add(
            angle == 0
                ? result
                : new Result(result, ImageOrientation.rotate(result.box, 360 - angle)));
      }
      if (queuedFrame != null) uiHandler.removeCallbacks(queuedFrame);
      boolean ocrFailed = vision.ocrFailed;
      queuedFrame =
          () -> {
            if (dead
                || !generation.matches(token)
                || still != photo
                || (!photo && imageRotation != angle)) return;
            recent = frame;
            recentInference = inference;
            recentRecorded = recorded;
            recentRotation = angle;
            visible = list;
            if (photo) image.setImageBitmap(frame);
            updateSelection();
            if (!photo && foreground && sessions.isRecording())
              sessions.offer(inference, recorded, duration, ocrFailed, angle);
            renderOverlay(!photo);
            String caption =
                (photo ? "Фото · " : angle == 0 ? "" : "↻ ") + list.size() + " в кадре";
            if (!caption.contentEquals(status.getText())) status.setText(caption);
            if (ocrFailed && list.isEmpty()) guide.setText("Не удалось прочитать текст");
          };
      uiHandler.post(queuedFrame);
    } catch (Exception e) {
      runOnUiThread(
          () -> {
            if (generation.matches(token)) {
              status.setText("Ошибка анализа");
              guide.setText(e.getClass().getSimpleName());
            }
          });
    }
  }

  private void hold() {
    if (still) return;
    still = true;
    generation.next();
    if (rotationRestart != null) {
      uiHandler.removeCallbacks(rotationRestart);
      rotationRestart = null;
    }
    if (recent != null) {
      image.setImageBitmap(recent);
      image.setVisibility(View.VISIBLE);
      renderOverlay(false);
    }
    unbindOwned();
    camera = null;
    focusEpoch++;
    distantFocus = false;
    updateRecordButton();
    freeze.setText("Камера");
    status.setText("Стоп-кадр");
  }

  private void toggle() {
    if (denied && !still) {
      startActivity(
          new Intent(
              Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
              Uri.parse("package:" + getPackageName())));
      return;
    }
    if (!still) {
      if (camera != null || rotationRestart != null) hold();
      else startCamera();
      return;
    }
    if (vision == null) return;
    still = false;
    image.setImageDrawable(null);
    image.setVisibility(View.GONE);
    recent = null;
    recentInference = null;
    recentRecorded = Collections.emptyList();
    visible = Collections.emptyList();
    updateSelection();
    renderOverlay(false);
    startCamera();
  }

  private void openImage(Uri uri) {
    hold();
    int token = generation.next();
    recent = null;
    recentInference = null;
    recentRecorded = Collections.emptyList();
    visible = Collections.emptyList();
    updateSelection();
    renderOverlay(false);
    image.setImageDrawable(null);
    image.setVisibility(View.VISIBLE);
    status.setText("Анализ фото…");
    guide.setText("Ищу автомобили");
    worker.execute(
        () -> {
          try {
            Bitmap frame =
                ImageDecoder.decodeBitmap(
                    ImageDecoder.createSource(getContentResolver(), uri),
                    (decoder, info, src) -> {
                      decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                      int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                      double factor = Math.min(1, 1800.0 / Math.max(w, h));
                      decoder.setTargetSize(
                          Math.max(1, (int) (w * factor)), Math.max(1, (int) (h * factor)));
                    });
            scan(frame, true, token);
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  if (generation.matches(token)) {
                    status.setText("Ошибка фото");
                    guide.setText("Выберите другое изображение");
                  }
                });
          }
        });
  }

  private Spec lookup(String plate) {
    if (plate.isEmpty()) return null;
    String record = saved.getString(plate, null);
    if (record == null) return null;
    String[] parts = record.split("\\n");
    return parts.length == 3 ? new Spec(parts[0], parts[1], parts[2]) : null;
  }

  private EditText field(LinearLayout box, String hint, String value) {
    TextView title = text(hint, 13, 0xffadbfd4);
    box.addView(title);
    EditText e = new EditText(this);
    e.setSingleLine(true);
    e.setText(value);
    e.setMinHeight(dp(48));
    box.addView(e, -1, -2);
    return e;
  }

  private void chooseCar(EditText model, EditText power, EditText drive) {
    LinearLayout body = stack(true);
    body.setPadding(dp(16), dp(4), dp(16), 0);
    EditText query = new EditText(this);
    query.setHint("Марка или модель, например Octavia");
    query.setSingleLine(true);
    body.addView(query, -1, dp(54));
    ListView list = new ListView(this);
    body.addView(list, -1, dp(360));
    List<Spec> matches = new ArrayList<>(vision.catalog);
    ArrayAdapter<Spec> adapter =
        new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, matches);
    list.setAdapter(adapter);
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Справочник")
            .setView(body)
            .setNegativeButton("Отмена", null)
            .create();
    list.setOnItemClickListener(
        (v, row, i, id) -> {
          Spec spec = matches.get(i);
          model.setText(spec.model);
          power.setText(spec.power() == 0 ? "" : spec.hp);
          drive.setText(spec.drive.equals("—") ? "" : spec.drive);
          dialog.dismiss();
        });
    query.addTextChangedListener(
        new android.text.TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void afterTextChanged(android.text.Editable e) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            String key = searchKey(s.toString());
            matches.clear();
            for (Spec spec : vision.catalog) if (spec.key.contains(key)) matches.add(spec);
            adapter.notifyDataSetChanged();
            list.setSelection(0);
            dialog.setTitle(
                matches.isEmpty()
                    ? "Введите свою модель в карточке"
                    : "Найдено · " + matches.size());
          }
        });
    dialog.show();
  }

  private void editSession(SessionStore.Saved session, SessionIndex.Entry item, Runnable refresh) {
    if (vision == null) {
      toast("Модель ещё загружается");
      return;
    }
    LinearLayout form = stack(true);
    form.setPadding(dp(20), dp(8), dp(20), dp(8));
    form.addView(
        text(
            "Проверьте фото и укажите правильную модель. Пример сохранится на телефоне.",
            14,
            LIGHT));
    EditText number = field(form, "Госномер · необязательно", item.plate);
    EditText model = field(form, "Модель", item.model);
    EditText power =
        field(form, "Мощность в л.с. или диапазон", item.hp.equals("—") ? "" : item.hp);
    EditText drive = field(form, "Привод", item.drive.equals("—") ? "" : item.drive);
    model.addTextChangedListener(
        new android.text.TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            power.setText("");
            drive.setText("");
          }

          public void afterTextChanged(android.text.Editable e) {}
        });
    form.addView(
        button("Поиск по справочнику", false, () -> chooseCar(model, power, drive)),
        new LinearLayout.LayoutParams(-1, dp(48)));
    ScrollView scroll = new ScrollView(this);
    scroll.addView(form);
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Исправить машину")
            .setView(scroll)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить и обучить", null)
            .create();
    dialog.setOnShowListener(
        x ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      String name = model.getText().toString().trim();
                      String hp = power.getText().toString().trim().replace('-', '–');
                      String axle = drive.getText().toString().trim();
                      String raw = number.getText().toString().trim(), plate = plate(raw);
                      if (name.isEmpty()) {
                        model.setError("Укажите модель");
                        return;
                      }
                      if (!raw.isEmpty() && plate.isEmpty()) {
                        number.setError("Пример — А123ВС 716");
                        return;
                      }
                      if (!hp.isEmpty()
                          && (!hp.matches("[1-9][0-9]{0,3}(–[1-9][0-9]{0,3})?") || !valid(hp))) {
                        power.setError("Например 150 или 150–190");
                        return;
                      }
                      Spec spec =
                          new Spec(name, hp.isEmpty() ? "—" : hp, axle.isEmpty() ? "—" : axle);
                      dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                      sessions.thumbnail(
                          session,
                          item,
                          bitmap -> {
                            if (bitmap == null) {
                              toast("Фото недоступно, обучение не выполнено");
                              dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                              return;
                            }
                            sessions.correct(
                                session,
                                item.id,
                                spec,
                                plate,
                                ok -> {
                                  if (!ok) {
                                    toast("Не удалось сохранить исправление");
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                                    return;
                                  }
                                  if (dead || worker.isShutdown()) return;
                                  try {
                                    worker.execute(
                                        () -> {
                                          try {
                                            vision.learn(bitmap, new Box(0, 0, 1, 1), spec);
                                            runOnUiThread(
                                                () -> {
                                                  if (!dead) {
                                                    toast("Исправление и образец сохранены");
                                                    dialog.dismiss();
                                                    refresh.run();
                                                  }
                                                });
                                          } catch (Exception e) {
                                            runOnUiThread(
                                                () -> {
                                                  if (!dead) {
                                                    toast(
                                                        "Карточка сохранена, но образец не удалось"
                                                            + " добавить");
                                                    dialog.dismiss();
                                                    refresh.run();
                                                  }
                                                });
                                          }
                                        });
                                  } catch (RejectedExecutionException ignored) {
                                    android.util.Log.w(
                                        "AutoLens", "Образец не сохранён после закрытия экрана");
                                  }
                                });
                          });
                    }));
    dialog.show();
  }

  private void edit(Result item) {
    hold();
    AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Машина в кадре");
    LinearLayout form = stack(true);
    form.setPadding(dp(20), dp(8), dp(20), dp(8));
    TextView note =
        text(
            item.confirmed
                ? "Данные введены вручную."
                : "Данные предварительные. Проверьте номер и версию перед сохранением.",
            14,
            0xffdae4f6);
    form.addView(note, -1, -2);
    EditText plateText = field(form, "Госномер · необязательно", item.plate);
    EditText model = field(form, "Модель", item.spec == null ? "" : item.spec.model);
    EditText power =
        field(
            form,
            "Мощность в л.с. или диапазон",
            item.spec == null || item.spec.hp.equals("—") ? "" : item.spec.hp);
    EditText drive =
        field(
            form,
            "Привод",
            item.spec == null || item.spec.drive.equals("—") ? "" : item.spec.drive);
    model.addTextChangedListener(
        new android.text.TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void afterTextChanged(android.text.Editable e) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            power.setText("");
            drive.setText("");
          }
        });
    Button choose = button("Поиск по справочнику", false, () -> chooseCar(model, power, drive));
    form.addView(choose, new LinearLayout.LayoutParams(-1, dp(48)));
    CheckBox remember = new CheckBox(this);
    remember.setText("Запомнить по номеру на телефоне");
    remember.setChecked(lookup(item.plate) != null);
    form.addView(remember, -1, -2);
    CheckBox learn = new CheckBox(this);
    learn.setText("Запомнить внешний вид");
    form.addView(learn, -1, -2);
    form.addView(
        text(
            "Для похожего ракурса. Сохраняются признаки машины без фото и номера.", 13, 0xffadbfd4),
        -1,
        -2);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(form);
    AlertDialog dialog =
        b.setView(scroll)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("В отчёт", null)
            .create();
    dialog.setOnShowListener(
        x ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      String raw = plateText.getText().toString().trim(), number = plate(raw);
                      String name = model.getText().toString().trim(),
                          hp = power.getText().toString().trim().replace('-', '–'),
                          axle = drive.getText().toString().trim();
                      if (!raw.isEmpty() && number.isEmpty()) {
                        plateText.setError("Пример — А123ВС 716");
                        return;
                      }

                      if (!hp.isEmpty()
                          && (!hp.matches("[1-9][0-9]{0,3}(–[1-9][0-9]{0,3})?") || !valid(hp))) {
                        power.setError("Например 150 или 150–190");
                        return;
                      }
                      if (learn.isChecked() && name.isEmpty()) {
                        model.setError("Укажите марку и модель");
                        return;
                      }
                      if (remember.isChecked()
                          && (number.isEmpty()
                              || name.isEmpty()
                              || hp.isEmpty()
                              || axle.isEmpty())) {
                        toast("Для запоминания заполните все поля");
                        return;
                      }
                      if (name.isEmpty() && number.isEmpty() && hp.isEmpty()) {
                        toast("Укажите хотя бы номер, модель или мощность");
                        return;
                      }
                      Spec s =
                          new Spec(
                              name.isEmpty() ? "Автомобиль" : name,
                              hp.isEmpty() ? "—" : hp,
                              axle.isEmpty() ? "Привод неизвестен" : axle);
                      if (remember.isChecked())
                        saved
                            .edit()
                            .putString(number, s.model + "\n" + s.hp + "\n" + s.drive)
                            .apply();
                      else if (!number.isEmpty()) saved.edit().remove(number).apply();
                      report.put(
                          number.isEmpty() ? runId + "#" + item.id : number,
                          new String[] {s.model, s.hp, number, s.drive});
                      List<Result> next = new ArrayList<>();
                      for (Result r : visible)
                        next.add(r.id == item.id ? new Result(r, s, number, true) : r);
                      visible = next;
                      List<Result> corrected = new ArrayList<>();
                      for (Result r : recentRecorded)
                        corrected.add(r.id == item.id ? new Result(r, s, number, true) : r);
                      recentRecorded = corrected;
                      if (sessions.isRecording()) offerRecent();
                      updateSelection();
                      renderOverlay(false);
                      Bitmap example = learn.isChecked() ? recentInference : null;
                      int exampleRotation = recentRotation;
                      worker.execute(
                          () -> {
                            vision.correct(item.id, s, number);
                            if (example != null)
                              vision.learn(
                                  example, ImageOrientation.rotate(item.box, exampleRotation), s);
                          });
                      dialog.dismiss();
                      toast(example == null ? "Добавлено в отчёт" : "В отчёте и личных образцах");
                    }));
    dialog.show();
  }

  private boolean valid(String s) {
    String[] a = s.split("–");
    return a.length == 1 || Integer.parseInt(a[0]) <= Integer.parseInt(a[1]);
  }

  private void showReport() {
    StringBuilder msg =
        new StringBuilder(
            "В отчёт попадают только отмеченные вами машины. Сохраните CSV до закрытия"
                + " приложения.\n");
    for (String[] r : report.values())
      msg.append("\n")
          .append(r[0])
          .append(" · ")
          .append(r[1])
          .append(" л.с. · ")
          .append(r[2])
          .append("\n")
          .append(r[3])
          .append("\n");
    AlertDialog.Builder d =
        new AlertDialog.Builder(this)
            .setTitle("Отчёт · " + report.size())
            .setMessage(msg.toString())
            .setNegativeButton("Закрыть", null);
    if (!report.isEmpty())
      d.setPositiveButton("Сохранить CSV", (a, k) -> save.launch("Автомобили.csv"));
    d.show();
  }

  private String cell(String s) {
    String clean = s.replace('\n', ' ').replace('\r', ' ').trim();
    if (clean.matches("^[=+@-].*")) clean = "'" + clean;
    return "\"" + clean.replace("\"", "\"\"") + "\"";
  }

  private void export(Uri uri) {
    try (Writer w = new OutputStreamWriter(getContentResolver().openOutputStream(uri), "UTF-8")) {
      w.write("\ufeffМашина;Мощность в л.с.;Номер;Привод\r\n");
      for (String[] row : report.values())
        w.write(
            cell(row[0]) + ";" + cell(row[1]) + ";" + cell(row[2]) + ";" + cell(row[3]) + "\r\n");
      w.flush();
      toast("Отчёт сохранён");
    } catch (Exception e) {
      toast("Не удалось сохранить файл");
    }
  }

  private void help() {
    new AlertDialog.Builder(this)
        .setTitle("Как пользоваться")
        .setMessage(
            "Наведите камеру на машину или выберите фото в «Ещё». Кнопка вверху меняет вид. Серые"
                + " уголки без подписи означают, что машина найдена, но модель неизвестна. Для"
                + " увеличения раздвиньте пальцы. Работайте с телефона на стоянке или с"
                + " пассажирского места.\n\n"
                + "Знак ? означает предварительную оценку. Сеть знает 896 вариантов от 76 марок."
                + " Групп автомобилей в российской модели — "
                + (vision == null ? 0 : vision.trainedCount())
                + ". Привод и мощность зависят от версии. Чем зеленее цвет, тем выше середина"
                + " диапазона. Серый — данных нет.\n\n"
                + "Выберите машину и нажмите «Уточнить», чтобы проверить модель и номер или"
                + " добавить строку в отчёт. Кнопка «Камера» возобновит просмотр.\n\n"
                + "«Запись» сохраняет на телефоне сессию с миниатюрами, временем появления, цветом,"
                + " моделью и номером. Полное видео не сохраняется. «Пауза» замораживает кадр,"
                + " «Камера» продолжает наблюдение. «Стоп» или сворачивание завершают сессию."
                + " Просмотр и удаление — в «Сессиях». Без номера возможны повторы, цвет"
                + " приблизительный.\n\n"
                + "Номера обычного российского формата могут читаться с ошибками. Личные образцы"
                + " сохраняются по вашей отметке. Сохранённых машин — "
                + saved.getAll().size()
                + ". Личных образцов — "
                + (vision == null ? 0 : vision.sampleCount)
                + " из 128. Новые заменяют самые старые.\n\n"
                + "AutoVision 5.13.0 · для некоммерческого использования.\n"
                + "Required Notice: Copyright (c) 2026 AutoVision / Bogdan Moldovan\n"
                + "https://polyformproject.org/licenses/noncommercial/1.0.0/")
        .setPositiveButton("Понятно", null)
        .setNegativeButton(
            "Забыть образцы",
            (d, k) -> {
              if (vision != null)
                new AlertDialog.Builder(this)
                    .setMessage("Удалить все ваши образцы внешности? Номера сохранятся.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить", (x, j) -> worker.execute(vision::forgetExamples))
                    .show();
            })
        .setNeutralButton(
            "Забыть номера",
            (d, k) ->
                new AlertDialog.Builder(this)
                    .setMessage("Удалить все сохранённые привязки машин к номерам?")
                    .setNegativeButton("Нет", null)
                    .setPositiveButton("Удалить", (x, j) -> saved.edit().clear().apply())
                    .show())
        .show();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (denied
        && !still
        && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
      startCamera();
  }

  @Override
  protected void onStart() {
    super.onStart();
    foreground = true;
    updateImageRotation();
    boolean usingGravity =
        sensorManager != null
            && gravitySensor != null
            && sensorManager.registerListener(
                gravityListener, gravitySensor, android.hardware.SensorManager.SENSOR_DELAY_UI);
    if (!usingGravity && orientationListener != null && orientationListener.canDetectOrientation())
      orientationListener.enable();
    android.hardware.display.DisplayManager manager =
        (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
    if (manager != null) manager.registerDisplayListener(displayListener, uiHandler);
    android.view.Display display = preview == null ? null : preview.getDisplay();
    if (display != null && boundRotation >= 0 && display.getRotation() != boundRotation)
      restartForRotation();
  }

  @Override
  protected void onStop() {
    foreground = false;
    if (sensorManager != null) sensorManager.unregisterListener(gravityListener);
    if (orientationListener != null) orientationListener.disable();
    if (orientationUpdate != null) {
      uiHandler.removeCallbacks(orientationUpdate);
      orientationUpdate = null;
      orientationCandidate = -1;
    }
    android.hardware.display.DisplayManager manager =
        (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
    if (manager != null) manager.unregisterDisplayListener(displayListener);
    if (!isChangingConfigurations() && sessions.isRecording()) {
      if (!still) offerRecent();
      sessions.stop();
      syncRecording();
    }
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    sessions.clearErrorListener(errorListener);
    uiHandler.removeCallbacksAndMessages(null);
    dead = true;
    generation.next();
    unbindOwned();
    worker.execute(
        () -> {
          if (vision != null) vision.close();
        });
    worker.shutdown();
    super.onDestroy();
  }
}
