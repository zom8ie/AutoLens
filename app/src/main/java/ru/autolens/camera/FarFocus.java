package ru.autolens.camera;

/** Camera capability policy, isolated from Android for regression tests. */
final class FarFocus {
  private FarFocus() {}

  static boolean supportsManualInfinity(Float minimumFocusDistance, int[] afModes,
      int[] capabilities, int afOff, int manualSensor) {
    return minimumFocusDistance != null && minimumFocusDistance > 0.0f
        && contains(afModes, afOff) && contains(capabilities, manualSensor);
  }

  private static boolean contains(int[] values, int expected) {
    if (values != null) for (int value : values) if (value == expected) return true;
    return false;
  }
}
