package ru.autolens.camera;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

// История хранится на устройстве. Миниатюры читаются в фоне.
final class SessionHistory {
  private final Activity activity;
  private AlertDialog current;
  private final SessionStore store;

  interface Editor {
    void edit(SessionStore.Saved session, SessionIndex.Entry entry, Runnable refresh);
  }

  private final Editor editor;
  private final LruCache<String, Bitmap> images =
      new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
          return value.getByteCount();
        }
      };

  private SessionHistory(Activity activity, SessionStore store, Editor editor) {
    this.activity = activity;
    this.store = store;
    this.editor = editor;
  }

  static void show(Activity activity, SessionStore store, Editor editor) {
    new SessionHistory(activity, store, editor).sessions();
  }

  private boolean available() {
    return !activity.isFinishing() && !activity.isDestroyed();
  }

  private int dp(int value) {
    return Math.round(value * activity.getResources().getDisplayMetrics().density);
  }

  private String date(long time) {
    return new SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(new Date(time));
  }

  private String name(SessionIndex.Entry entry) {
    if (entry.model.isEmpty()) return "Модель не определена";
    return (entry.confirmed ? "" : "≈ ") + entry.model;
  }

  private void sessions() {
    store.list(
        list -> {
          if (!available()) return;
          if (list.isEmpty()) {
            new AlertDialog.Builder(activity)
                .setTitle("Сессии")
                .setMessage(
                    store.isRecording()
                        ? "Запись идёт. Чтобы открыть её, нажмите «Стоп»."
                        : "Сохранённых сессий пока нет. Нажмите «Запись» на экране камеры.")
                .setPositiveButton("Закрыть", null)
                .show();
            return;
          }
          String[] labels = new String[list.size()];
          for (int i = 0; i < list.size(); i++) {
            SessionStore.Saved s = list.get(i);
            labels[i] = date(s.started) + " · " + s.entries.size() + " авто";
          }
          new AlertDialog.Builder(activity)
              .setTitle("Сессии")
              .setItems(labels, (dialog, index) -> cars(list.get(index)))
              .setNegativeButton("Закрыть", null)
              .show();
        });
  }

  private void cars(SessionStore.Saved session) {
    List<SessionIndex.Entry> entries = session.entries;
    if (entries.isEmpty()) {
      new AlertDialog.Builder(activity)
          .setTitle(date(session.started))
          .setMessage("Автомобили не сохранены.")
          .setNeutralButton("Удалить", (d, w) -> confirmDelete(session))
          .setNegativeButton("Назад", (d, w) -> sessions())
          .show();
      return;
    }
    ListView list = rows(session, entries);
    list.setOnItemClickListener(
        (parent, view, position, id) -> detail(session, entries.get(position)));
    current =
        new AlertDialog.Builder(activity)
            .setTitle(date(session.started))
            .setView(list)
            .setNeutralButton("Удалить", (d, w) -> confirmDelete(session))
            .setNegativeButton("Назад", (d, w) -> sessions())
            .show();
  }

  private ListView rows(SessionStore.Saved session, List<SessionIndex.Entry> entries) {
    ListView list = new ListView(activity);
    list.setAdapter(
        new BaseAdapter() {
          public int getCount() {
            return entries.size();
          }

          public Object getItem(int position) {
            return entries.get(position);
          }

          public long getItemId(int position) {
            return entries.get(position).id;
          }

          public View getView(int position, View convert, ViewGroup parent) {
            SessionIndex.Entry entry = entries.get(position);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(6), dp(8), dp(6));
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            row.addView(image, dp(88), dp(64));
            load(session, entry, image);
            TextView label = new TextView(activity);
            label.setPadding(dp(12), 0, 0, 0);
            label.setTextSize(15);
            label.setText(
                name(entry)
                    + "\n"
                    + (entry.plate.isEmpty() ? "Номер не прочитан" : entry.plate)
                    + " · "
                    + SessionStore.colorName(entry.color)
                    + "\n"
                    + new SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                        .format(new Date(entry.first)));
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            return row;
          }
        });
    return list;
  }

  private void duplicates(
      SessionStore.Saved session, SessionIndex.Entry chosen, List<SessionIndex.Entry> options) {
    ListView list = rows(session, options);
    AlertDialog picker =
        new AlertDialog.Builder(activity)
            .setTitle("Какая карточка повторяется?")
            .setView(list)
            .setNegativeButton("Назад", (d, w) -> cars(session))
            .setOnCancelListener(d -> cars(session))
            .create();
    list.setOnItemClickListener(
        (parent, view, i, id) -> {
          SessionIndex.Entry other = options.get(i);
          LinearLayout photos = new LinearLayout(activity);
          for (SessionIndex.Entry e : new SessionIndex.Entry[] {chosen, other}) {
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            photos.addView(image, new LinearLayout.LayoutParams(0, dp(106), 1));
            load(session, e, image);
          }
          new AlertDialog.Builder(activity)
              .setTitle("Это одна машина?")
              .setMessage(
                  "Останутся фото слева, известный номер и наиболее раннее время. Отменить"
                      + " объединение нельзя.")
              .setView(photos)
              .setNegativeButton("Отмена", null)
              .setPositiveButton(
                  "Объединить",
                  (d, w) -> {
                    picker.dismiss();
                    store.combine(
                        session,
                        chosen.id,
                        other.id,
                        updated -> {
                          if (available()) cars(updated);
                        });
                  })
              .show();
        });
    picker.show();
  }

  private void detail(SessionStore.Saved session, SessionIndex.Entry entry) {
    LinearLayout body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(dp(18), dp(10), dp(18), dp(8));
    ImageView image = new ImageView(activity);
    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
    body.addView(image, -1, dp(180));
    load(session, entry, image);
    TextView facts = new TextView(activity);
    facts.setTextSize(16);
    facts.setPadding(0, dp(12), 0, 0);
    facts.setText(
        name(entry)
            + "\nМощность · "
            + (entry.hp.isEmpty() || entry.hp.equals("—") ? "неизвестна" : entry.hp + " л.с.")
            + "\nПривод · "
            + (entry.drive.isEmpty() ? "неизвестен" : entry.drive)
            + "\nЦвет (оценка) · "
            + SessionStore.colorName(entry.color)
            + "\nНомер · "
            + (entry.plate.isEmpty() ? "не прочитан" : entry.plate)
            + "\nПервое появление · "
            + date(entry.first));
    body.addView(facts);
    ScrollView scroll = new ScrollView(activity);
    scroll.addView(body);
    AlertDialog.Builder dialog =
        new AlertDialog.Builder(activity)
            .setTitle("Автомобиль")
            .setView(scroll)
            .setPositiveButton("Назад", (d, w) -> d.dismiss())
            .setNegativeButton(
                "Исправить и обучить",
                (d, w) ->
                    editor.edit(
                        session,
                        entry,
                        () -> {
                          if (current != null) current.dismiss();
                          sessions();
                        }));
    List<SessionIndex.Entry> options = new java.util.ArrayList<>();
    for (SessionIndex.Entry other : session.entries)
      if (other != entry
          && (entry.plate.isEmpty() || other.plate.isEmpty() || entry.plate.equals(other.plate)))
        options.add(other);
    if (!options.isEmpty())
      dialog.setNeutralButton(
          "Объединить дубль",
          (d, w) -> {
            if (current != null) current.dismiss();
            duplicates(session, entry, options);
          });
    dialog.show();
  }

  private void load(SessionStore.Saved session, SessionIndex.Entry entry, ImageView image) {
    String key = session.id + "/" + entry.id;
    image.setTag(key);
    Bitmap cached = images.get(key);
    if (cached != null) {
      image.setImageBitmap(cached);
      return;
    }
    store.thumbnail(
        session,
        entry,
        bitmap -> {
          if (bitmap == null) return;
          images.put(key, bitmap);
          if (key.equals(image.getTag())) image.setImageBitmap(bitmap);
        });
  }

  private void confirmDelete(SessionStore.Saved session) {
    if (!available()) return;
    new AlertDialog.Builder(activity)
        .setTitle("Удалить сессию?")
        .setMessage(date(session.started) + "\nФотографии и данные будут удалены с устройства.")
        .setNegativeButton("Отмена", (d, w) -> sessions())
        .setPositiveButton(
            "Удалить",
            (d, w) ->
                store.delete(
                    session,
                    () -> {
                      if (available()) sessions();
                    }))
        .show();
  }
}
