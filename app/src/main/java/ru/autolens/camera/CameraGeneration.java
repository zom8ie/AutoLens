package ru.autolens.camera;

// Номер обработки меняется при переподключении камеры. Старые кадры отбрасываются.
final class CameraGeneration {
  private volatile int current;

  int next() {
    return ++current;
  }

  boolean matches(int candidate) {
    return current == candidate;
  }
}
