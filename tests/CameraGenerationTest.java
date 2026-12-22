package ru.autolens.camera;

final class CameraGenerationTest {
  public static void main(String[] args) {
    CameraGeneration gate = new CameraGeneration();
    int portrait = gate.next();
    if (!gate.matches(portrait)) throw new AssertionError("Текущий кадр");
    int rotated = gate.next();
    if (gate.matches(portrait) || !gate.matches(rotated))
      throw new AssertionError("Кадр после поворота");
    int restarted = gate.next();
    if (gate.matches(rotated) || !gate.matches(restarted))
      throw new AssertionError("Кадр после переподключения");
    gate.next();
    if (gate.matches(restarted)) throw new AssertionError("Кадр после паузы");
    System.out.println("CameraGeneration: 4 проверки");
  }
}
