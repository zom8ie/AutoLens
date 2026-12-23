package ru.autolens.camera;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class SessionFilesTest {
  static void check(boolean value) {
    if (!value) throw new AssertionError();
  }

  public static void main(String[] args) throws Exception {
    Path dir = Files.createTempDirectory("autolens-session-test-");
    try {
      check(SessionFiles.choose(3, "").equals("3.jpg"));
      check(!SessionFiles.validImage("../3.jpg") && !SessionFiles.validImage("index.json"));
      Files.writeString(dir.resolve("3.jpg"), "old photo");
      SessionFiles.writeIndex(dir.toFile(), "old index".getBytes(StandardCharsets.UTF_8));
      String fresh =
          SessionFiles.writeNew(dir.toFile(), 3, "new photo".getBytes(StandardCharsets.UTF_8));
      check(Files.readString(dir.resolve("3.jpg")).equals("old photo"));
      check(Files.readString(dir.resolve("index.json")).equals("old index"));
      check(
          SessionFiles.validImage(fresh)
              && Files.readString(dir.resolve(fresh)).equals("new photo"));
      // После замены индекса старый снимок остаётся доступен для восстановления.
      SessionFiles.writeIndex(dir.toFile(), fresh.getBytes(StandardCharsets.UTF_8));
      check(Files.exists(dir.resolve("3.jpg")) && Files.exists(dir.resolve(fresh)));
      check(Files.readString(dir.resolve("index.json")).equals(fresh));
      System.out.println("SessionFiles: 7 проверок");
    } finally {
      try (var files = Files.list(dir)) {
        for (Path p : files.toList()) Files.deleteIfExists(p);
      }
      Files.delete(dir);
    }
  }
}
