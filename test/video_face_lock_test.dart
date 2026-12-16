import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/widgets/video_face_lock.dart';

/// A face centred at (cx, cy) in frame-width units with eye distance 0.1.
List<double> face(double cx, double cy) => [
      cx - 0.05, cy - 0.02, // eye L
      cx + 0.05, cy - 0.02, // eye R
      cx, cy + 0.02, // nose
      cx - 0.03, cy + 0.06, // mouth L
      cx + 0.03, cy + 0.06, // mouth R
    ];

void main() {
  group('nearestFaceIndex', () {
    test('a tap on the left face picks the left face', () {
      final faces = [face(0.25, 0.4), face(0.75, 0.4)];
      expect(nearestFaceIndex(faces, 0.2, 0.4, 16 / 9), 0);
    });

    test('a tap on the right face picks the right face', () {
      final faces = [face(0.25, 0.4), face(0.75, 0.4)];
      expect(nearestFaceIndex(faces, 0.8, 0.45, 16 / 9), 1);
    });

    test('y is compared in display height, not width units', () {
      // Both faces sit at the same height in frame-width units. At aspect 0.5 (tall frame) the
      // one lower in the frame has a larger y in display units, so a tap near the bottom picks it.
      final faces = [face(0.5, 0.2), face(0.5, 0.8)];
      expect(nearestFaceIndex(faces, 0.5, 0.9, 0.5), 1);
      expect(nearestFaceIndex(faces, 0.5, 0.1, 0.5), 0);
    });

    test('no faces gives null', () {
      expect(nearestFaceIndex(const [], 0.5, 0.5, 1), isNull);
    });
  });

  group('faceBoxWidthUnits', () {
    test('the box contains every landmark with room for hair and chin', () {
      final k = face(0.4, 0.3);
      final b = faceBoxWidthUnits(k);
      expect(b[0], lessThan(0.35));
      expect(b[2], greaterThan(0.45));
      expect(b[1], lessThan(0.28));
      expect(b[3], greaterThan(0.36));
      for (var i = 0; i < 5; i++) {
        expect(k[i * 2], inInclusiveRange(b[0], b[2]));
        expect(k[i * 2 + 1], inInclusiveRange(b[1], b[3]));
      }
    });
  });

  group('faceCentreForDisplay', () {
    test('x is unchanged and y is scaled by the aspect', () {
      final c = faceCentreForDisplay(face(0.3, 0.5), 0.5);
      expect(c.x, closeTo(0.3, 1e-9));
      expect(c.y, closeTo(0.26, 1e-9)); // landmark mean sits 0.02 below 0.5 in width units; *0.5 aspect
    });
  });

  group('formatLockTime', () {
    test('formats minutes and seconds', () {
      expect(formatLockTime(0), '0:00');
      expect(formatLockTime(12400), '0:12');
      expect(formatLockTime(65000), '1:05');
    });
  });
}
