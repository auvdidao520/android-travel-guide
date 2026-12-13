"""Host regression for issue #62: the chat send key was a text button
and the category chips were text-only, crowding the light Liquid Glass
pages. The send key must be icon-only with its meaning kept as the
accessible name and long-press tooltip; category chips gain a leading
icon while keeping their (ambiguous alone) text label. Source-level
checks, matching tests/test_saved_place_links.py; the emulator preview
in CI exercises the real views.
"""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'app/src/main/java/com/example/travelguide'
DRAWABLE = ROOT / 'app/src/main/res/drawable'


def read(*parts):
    return JAVA.joinpath(*parts).read_text(encoding='utf-8')


class ActionIcons(unittest.TestCase):
    def test_icon_drawables_exist_and_parse(self):
        for name in ('ico_send', 'ico_back', 'ico_chevron_down', 'ico_chevron_end', 'ico_sight', 'ico_food', 'ico_hotel'):
            path = DRAWABLE / f'{name}.xml'
            self.assertTrue(path.exists(), f'missing drawable {name}')
            root = ET.parse(path).getroot()
            self.assertEqual(root.tag, 'vector', name)
            self.assertTrue(root.findall('path'), f'{name} has no path')

    def test_send_key_is_icon_only_with_accessible_name(self):
        chat = read('itinerary', 'ItineraryActivity.java')
        self.assertNotIn('button("发送"', chat,
                         'send key must not be a text button')
        self.assertIn('TravelUi.centerIcon(send, R.drawable.ico_send, WHITE)', chat)
        self.assertNotIn('send.setCompoundDrawables', chat,
                         'a leading compound drawable does not center in an icon-only button')
        self.assertIn('setContentDescription("发送")', chat)
        self.assertIn('setTooltipText("发送")', chat)

    def test_secondary_arrows_use_the_same_centered_drawable(self):
        ui = read('ui', 'TravelUi.java')
        self.assertIn('control.setForegroundGravity(Gravity.CENTER)', ui)
        self.assertIn('centerIcon(button, R.drawable.ico_back', ui)

    def test_map_category_chips_carry_icons_and_labels(self):
        main = read('MainActivity.java')
        for icon in ('ico_sight', 'ico_food', 'ico_hotel'):
            self.assertIn(icon, main, f'map chip missing {icon}')
        # Labels stay: an icon alone is ambiguous for these categories.
        for label in ('景点', '美食', '住宿'):
            self.assertIn(f'"{label}"', main)

    def test_places_category_chips_carry_icons(self):
        places = read('places', 'PlacesActivity.java')
        for icon in ('ico_sight', 'ico_food', 'ico_hotel'):
            self.assertIn(icon, places, f'places chip missing {icon}')
        # Selected state re-tints the icon with the label.
        self.assertIn('setCompoundDrawableTintList', places)


if __name__ == '__main__':
    unittest.main()
