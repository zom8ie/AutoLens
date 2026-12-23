package ru.autolens.camera;

import java.nio.*;
import java.nio.file.*;

final class AssetsTest {
  public static void main(String[] args) throws Exception {
    Path assets = Path.of("app/src/main/assets");
    String data = Files.readString(assets.resolve("russia.json"));
    long rows = data.lines().filter(line -> line.trim().equals("[")).count() - 1;
    if (rows < 68
        || !data.contains("Mitsubishi Outlander")
        || !data.contains("Nissan Teana")
        || !data.contains("Volkswagen Tiguan I")) throw new AssertionError("Классы");
    for (String name : new String[] {"russia.bin", "russia_distant.bin"}) {
      byte[] raw = Files.readAllBytes(assets.resolve(name));
      if (raw.length != rows * 1280L * Float.BYTES) throw new AssertionError("Размер " + name);
      ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
      while (b.hasRemaining())
        if (!Float.isFinite(b.getFloat())) throw new AssertionError("Вес " + name);
    }
    System.out.println("Модель: классы и коэффициенты проверены");
  }
}
