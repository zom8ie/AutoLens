package ru.autolens.camera;

final class ImageOrientationTest {
  static void check(boolean b) {
    if (!b) throw new AssertionError();
  }

  static boolean near(float a, float b) {
    return Math.abs(a - b) < .00001f;
  }

  static boolean same(Road.Box a, Road.Box b) {
    return near(a.l, b.l) && near(a.t, b.t) && near(a.r, b.r) && near(a.b, b.b);
  }

  public static void main(String[] args) {
    check(ImageOrientation.gravityDegrees(0, 9.8f, 0) == 0);
    check(ImageOrientation.gravityDegrees(-9.8f, 0, 0) == 90);
    check(ImageOrientation.gravityDegrees(0, -9.8f, 0) == 180);
    check(ImageOrientation.gravityDegrees(9.8f, 0, 0) == 270);
    check(ImageOrientation.gravityDegrees(0, 0, 9.8f) == -1);
    check(ImageOrientation.gravityDegrees(Float.NaN, 9, 0) == -1);
    check(ImageOrientation.surface(-1) == -1);
    check(ImageOrientation.stableSurface(44) == -1 && ImageOrientation.stableSurface(46) == -1);
    check(ImageOrientation.stableSurface(90) == 3 && ImageOrientation.stableSurface(350) == 0);
    check(ImageOrientation.surface(0) == 0 && ImageOrientation.surface(90) == 3);
    check(ImageOrientation.surface(180) == 2 && ImageOrientation.surface(270) == 1);
    check(ImageOrientation.relative(0, 3) == 90 && ImageOrientation.relative(0, 1) == 270);
    check(ImageOrientation.relative(1, 1) == 0 && ImageOrientation.relative(2, 0) == 180);
    Road.Box b = new Road.Box(.1f, .2f, .4f, .7f);
    check(same(ImageOrientation.rotate(b, 90), new Road.Box(.3f, .1f, .8f, .4f)));
    check(same(ImageOrientation.rotate(b, 180), new Road.Box(.6f, .3f, .9f, .8f)));
    check(same(ImageOrientation.rotate(b, 270), new Road.Box(.2f, .6f, .7f, .9f)));
    for (int angle : new int[] {0, 90, 180, 270})
      check(same(b, ImageOrientation.rotate(ImageOrientation.rotate(b, angle), 360 - angle)));
    System.out.println("ImageOrientation: 20 проверок");
  }
}
