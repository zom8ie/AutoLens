package ru.autolens.camera;

import static ru.autolens.camera.Road.*;

public final class OcrAssociationTest {
  public static void main(String[] args) {
    Box original = new Box(.1f, .2f, .3f, .5f);
    if (!ocrSameObservation(original, new Box(.105f, .2f, .305f, .5f), 0))
      throw new AssertionError("Небольшое движение должно сохранять результат");
    if (ocrSameObservation(original, new Box(.2f, .2f, .4f, .5f), 0))
      throw new AssertionError("Результат не должен перейти соседней машине");
    if (ocrSameObservation(original, original, 1))
      throw new AssertionError("Пропавший объект не должен получать номер");
    System.out.println("OK: OCR association");
  }
}
