"""Host regression for issue #690: a place-detail JPEG stored as
landscape pixels with EXIF Orientation=6 (portrait shot) displayed
sideways, because PlacesActivity handed BitmapFactory's raw
decode straight to the ImageView. The shared OrientedBitmap
(#197/#404, avatar and notes import) already applies the tag;
the place photo path never called it.

The decoded bitmap must pass through OrientedBitmap.fromJpeg
with the original bytes before it is shown; no tag / unreadable
tag keeps the decoded image as-is (OrientedBitmap's own rule).
Source-contract check; orientation mapping itself is covered by
ImageOrientationHostTest.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLACES = (ROOT / 'app/src/main/java/com/example/travelguide/places/'
          'PlacesActivity.java').read_text(encoding='utf-8')


class PlacePhotoExifOrientation(unittest.TestCase):
    def test_decoded_photo_is_oriented_before_display(self):
        decode = PLACES.index('Bitmap bitmap = BitmapFactory.decodeByteArray(')
        orient = PLACES.index('OrientedBitmap.fromJpeg(', decode) \
            if 'OrientedBitmap.fromJpeg(' in PLACES[decode:] else -1
        self.assertGreater(orient, decode,
                           'place photo must apply EXIF orientation '
                           'after decode (#690)')
        show = PLACES.index('view.setImageBitmap(oriented)', decode)
        self.assertLess(orient, show,
                        'orientation must be applied before the '
                        'bitmap reaches the ImageView (#690)')
        call = PLACES[orient:PLACES.index(';', orient)]
        self.assertIn('new ByteArrayInputStream(photo)', call,
                      'orientation reads the original JPEG bytes')


if __name__ == '__main__':
    unittest.main()
