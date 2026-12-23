package ru.autolens.camera;

// Преобразования между положением датчика, кадром анализа и экраном.
final class ImageOrientation {
  // Гравитационный вектор не зависит от направления на магнитный север.
  static int gravityDegrees(float x, float y, float z) {
    if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) return -1;
    if (x * x + y * y < 1f || 4f * (x * x + y * y) < z * z) return -1;
    int angle = Math.round((float) Math.toDegrees(Math.atan2(-x, y)));
    return (angle % 360 + 360) % 360;
  }

  static int surface(int degrees) {
    if (degrees < 0 || degrees >= 360) return -1;
    if (degrees >= 45 && degrees < 135) return 3;
    if (degrees >= 135 && degrees < 225) return 2;
    if (degrees >= 225 && degrees < 315) return 1;
    return 0;
  }

  static int stableSurface(int degrees) {
    int candidate = surface(degrees);
    if (candidate < 0) return -1;
    int center = (4 - candidate) % 4 * 90;
    int delta = Math.abs(degrees - center);
    return Math.min(delta, 360 - delta) <= 30 ? candidate : -1;
  }

  static int relative(int display, int physical) {
    if (display < 0 || display > 3 || physical < 0 || physical > 3) return 0;
    return ((display - physical + 4) % 4) * 90;
  }

  static Road.Box rotate(Road.Box b, int degrees) {
    switch ((degrees % 360 + 360) % 360) {
      case 0:
        return new Road.Box(b.l, b.t, b.r, b.b);
      case 90:
        return new Road.Box(1 - b.b, b.l, 1 - b.t, b.r);
      case 180:
        return new Road.Box(1 - b.r, 1 - b.b, 1 - b.l, 1 - b.t);
      case 270:
        return new Road.Box(b.t, 1 - b.r, b.b, 1 - b.l);
      default:
        throw new IllegalArgumentException("Угол должен быть кратен 90°");
    }
  }
}
