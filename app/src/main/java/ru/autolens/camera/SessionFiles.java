package ru.autolens.camera;

import java.io.*;
import java.nio.file.*;
import java.util.*;

// Новая миниатюра не перезаписывает файл, на который ссылается прежний индекс.
final class SessionFiles {
  static boolean validImage(String name) {
    return name != null && name.matches("[0-9]+(?:_[0-9a-f]{32})?\\.jpg");
  }

  static String choose(int id, String name) {
    String result = (name == null || name.isEmpty()) ? id + ".jpg" : name;
    if (id <= 0 || !validImage(result)) throw new IllegalArgumentException("Имя изображения");
    return result;
  }

  static void replace(File tmp, File dest) throws IOException {
    try {
      Files.move(
          tmp.toPath(),
          dest.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } catch (AtomicMoveNotSupportedException e) {
      Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
  }

  static String writeNew(File dir, int id, byte[] content) throws IOException {
    String name = id + "_" + UUID.randomUUID().toString().replace("-", "") + ".jpg";
    File tmp = new File(dir, name + ".tmp"), dest = new File(dir, name);
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(content);
      out.getFD().sync();
    }
    replace(tmp, dest);
    return name;
  }

  static void writeIndex(File dir, byte[] content) throws IOException {
    File tmp = new File(dir, "index.tmp");
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(content);
      out.getFD().sync();
    }
    replace(tmp, new File(dir, "index.json"));
  }

  // Старые файлы остаются до явного удаления всей сессии.
}
