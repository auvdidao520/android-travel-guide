"""Issue #569: minSdk is 26 (Android 8) but the cold-start chain
(MainActivity -> TravelMapPanel -> NextStopBar.of) calls
List.of/List.copyOf, which the platform only provides from API 30,
and the build had no core-library desugaring. The same class of
post-26 java.* APIs (Set.of/Map.of/copyOf, String.strip/isBlank)
appears across the app, so the whole startup chain -- not just the
one call -- needs desugaring enabled with its runtime library,
while minSdk stays 26."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
GRADLE = (ROOT / 'app/build.gradle').read_text(encoding='utf-8')
NEXT_STOP = (ROOT / 'app/src/main/java/com/example/travelguide/itinerary'
             / 'NextStopBar.java').read_text(encoding='utf-8')


class MinSdkDesugaring(unittest.TestCase):
    def test_min_sdk_stays_26_with_desugaring(self):
        self.assertRegex(GRADLE, r'minSdk\s+26\b')
        self.assertRegex(GRADLE, r'coreLibraryDesugaringEnabled\s+true')
        self.assertRegex(
            GRADLE,
            r"coreLibraryDesugaring\s+'com\.android\.tools:desugar_jdk_libs:[\d.]+'")

    def test_startup_chain_api_is_the_desugared_one(self):
        # The reported call site still exists and is covered by the
        # desugaring above rather than by raising minSdk.
        self.assertIn('List.of()', NEXT_STOP)
        self.assertIn('List.copyOf(', NEXT_STOP)


if __name__ == '__main__':
    unittest.main()
