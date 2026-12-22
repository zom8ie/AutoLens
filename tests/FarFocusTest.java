package ru.autolens.camera;

public final class FarFocusTest {
  public static void main(String[] args) {
    expect(true, FarFocus.supportsManualInfinity(8f, new int[] {0, 1, 4}, new int[] {1}, 0, 1));
    expect(false, FarFocus.supportsManualInfinity(0f, new int[] {0}, new int[] {1}, 0, 1));
    expect(false, FarFocus.supportsManualInfinity(null, new int[] {0}, new int[] {1}, 0, 1));
    expect(false, FarFocus.supportsManualInfinity(8f, new int[] {1, 4}, new int[] {1}, 0, 1));
    expect(false, FarFocus.supportsManualInfinity(8f, new int[] {0}, new int[] {2}, 0, 1));
    expect(false, FarFocus.supportsManualInfinity(8f, null, null, 0, 1));
    System.out.println("FarFocusTest OK");
  }

  private static void expect(boolean expected, boolean actual) {
    if (expected != actual) throw new AssertionError("Expected " + expected + ", got " + actual);
  }
}
